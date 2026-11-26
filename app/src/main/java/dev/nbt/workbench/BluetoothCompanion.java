package dev.nbt.workbench;

import android.bluetooth.*;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Build;
import dev.nbt.workbench.bluetooth.BluetoothTlsStream;
import java.util.UUID;
import java.io.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import javax.net.ssl.SSLContext;

/** Secure RFCOMM link the car opens to this phone. The phone does not dial and does not choose a device. */
final class BluetoothCompanion implements AutoCloseable {
    static final UUID SERVICE=UUID.fromString("f861b20a-c7b1-4cf3-8908-59b049a1b8d0");
    static final String SERVICE_NAME="NbtStoreDebug";
    private static final AtomicReference<BluetoothServerSocket> LISTENING=new AtomicReference<>();
    record Lease(String session,String serverCertificateSha256,long expiresUtcMillis){
        Lease{if(!session.matches("[0-9a-f]{32}") || !serverCertificateSha256.matches("[0-9a-f]{64}"))throw new IllegalArgumentException("Invalid enrollment");}
        boolean persistent(){return expiresUtcMillis==0;}
        boolean expired(){return !persistent()&&System.currentTimeMillis()>=expiresUtcMillis;}
    }
    private final ScheduledExecutorService timer=Executors.newSingleThreadScheduledExecutor(r->{Thread t=new Thread(r,"companion-deadline");t.setDaemon(true);return t;});
    private final AtomicBoolean closed=new AtomicBoolean();
    private final BluetoothSocket socket;
    private CompanionClient client;
    private volatile long deadline;
    private ScheduledFuture<?> watcher;
    private BluetoothCompanion(BluetoothSocket socket){this.socket=socket;}
    static boolean permitted(Context context){return Build.VERSION.SDK_INT<31 || context.checkSelfPermission("android.permission.BLUETOOTH_CONNECT")==PackageManager.PERMISSION_GRANTED;}
    static synchronized void stopListening(){BluetoothServerSocket server=LISTENING.getAndSet(null);if(server!=null)try{server.close();}catch(IOException ignored){}}
    /** Publish SDP before starting the HU agent, and keep it published between connections. */
    @android.annotation.SuppressLint("MissingPermission")
    static synchronized BluetoothServerSocket prepareListening(Context context)throws IOException{
        BluetoothAdapter radio=adapter(context);
        BluetoothServerSocket server=LISTENING.get();
        if(server==null){server=radio.listenUsingRfcommWithServiceRecord(SERVICE_NAME,SERVICE);LISTENING.set(server);}
        return server;
    }
    private static BluetoothAdapter adapter(Context context)throws IOException{
        if(!permitted(context))throw new IOException("Allow Nearby devices before Bluetooth connection");
        BluetoothManager manager=(BluetoothManager)context.getSystemService(Context.BLUETOOTH_SERVICE);
        BluetoothAdapter adapter=manager==null?null:manager.getAdapter();if(adapter==null || !adapter.isEnabled())throw new IOException("Turn on Bluetooth and pair the HU in Android settings");return adapter;
    }
    /** Wait on the continuously advertised service until the car dials or the enrollment expires. */
    @android.annotation.SuppressLint("MissingPermission") // adapter() rejects absent CONNECT; no fallback path.
    static BluetoothCompanion acceptFromCar(Context context,Lease lease,Consumer<String> note)throws Exception{
        if(lease==null || lease.expired())throw new IOException("Bluetooth agent enrollment expired; start it over ENET again");
        CompanionCredentials.Identity identity=CompanionCredentials.get(context);if(identity==null)throw new IOException("Enroll this phone over ENET first");
        BluetoothServerSocket server=prepareListening(context);
        if(note!=null)note.accept("listening for the car on "+SERVICE_NAME);
        long waitMs=lease.persistent()?Long.MAX_VALUE:lease.expiresUtcMillis()-System.currentTimeMillis();
        if(waitMs<1000){if(LISTENING.compareAndSet(server,null))try{server.close();}catch(IOException ignored){} throw new IOException("Bluetooth agent enrollment expired; start it over ENET again");}
        ScheduledExecutorService clock=Executors.newSingleThreadScheduledExecutor(r->{Thread t=new Thread(r,"companion-listen-deadline");t.setDaemon(true);return t;});
        if(!lease.persistent())clock.schedule(()->{if(LISTENING.compareAndSet(server,null))try{server.close();}catch(IOException ignored){}},waitMs,TimeUnit.MILLISECONDS);
        BluetoothSocket accepted;
        try{accepted=server.accept();}
        catch(IOException failure){if(LISTENING.compareAndSet(server,null))try{server.close();}catch(IOException ignored){}throw new IOException("The car has not opened the link yet",failure);}
        finally{clock.shutdown();}
        if(note!=null)note.accept("car opened the serial link");
        BluetoothCompanion connection=new BluetoothCompanion(accepted);
        connection.watcher=connection.timer.scheduleWithFixedDelay(()->{
            long until=connection.deadline;
            if(lease.expired()||until!=0&&System.nanoTime()>=until)connection.close();
        },100,100,TimeUnit.MILLISECONDS);
        try{return handshake(connection,identity,lease);}
        catch(Exception failure){connection.close();throw failure;}
    }
    private static BluetoothCompanion handshake(BluetoothCompanion connection,CompanionCredentials.Identity identity,Lease lease)throws Exception{
        connection.deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(20);
        try{
        SSLContext tlsContext=BluetoothTlsStream.pinnedClientContext(new javax.net.ssl.KeyManager[]{CompanionCredentials.keyManagers(identity)},hex(lease.serverCertificateSha256()));
        BluetoothTlsStream tls=new BluetoothTlsStream(tlsContext,connection.socket.getInputStream(),connection.socket.getOutputStream(),20000);tls.startHandshake();
        connection.client=new CompanionClient(tls.getInputStream(),tls.getOutputStream(),connection,lease.session());
        connection.client.status();return connection;
        }finally{connection.deadline=0;}
    }
    @android.annotation.SuppressLint("MissingPermission")
    String peerAddress(){
        try{BluetoothDevice device=socket.getRemoteDevice();String address=device==null?null:device.getAddress();return address==null?"":address;}
        catch(RuntimeException ignored){return "";}
    }
    <T> T call(Callable<T> operation,long timeoutMs)throws Exception{
        if(closed.get() || client==null)throw new IOException("Bluetooth disconnected");
        if(timeoutMs<1 || timeoutMs>180000)throw new IllegalArgumentException("Operation deadline");
        deadline=System.nanoTime()+TimeUnit.MILLISECONDS.toNanos(timeoutMs);
        try{return operation.call();}catch(Exception failure){close();throw failure;}finally{deadline=0;}
    }
    CompanionClient client(){return client;}
    boolean isConnected(){return !closed.get() && socket.isConnected();}
    private static byte[] hex(String value){byte[] bytes=new byte[32];for(int i=0;i<bytes.length;i++)bytes[i]=(byte)Integer.parseInt(value.substring(i*2,i*2+2),16);return bytes;}
    @Override public void close(){
        if(!closed.compareAndSet(false,true))return;
        // Closing the underlying Bluetooth socket unblocks read/connect even if
        // an SSLEngine method holds its monitor. Never wait for that monitor here.
        try{socket.close();}catch(IOException ignored){}
        if(watcher!=null)watcher.cancel(false);timer.shutdown();
    }
}
