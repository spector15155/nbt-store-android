package dev.nbt.workbench;

import android.bluetooth.*;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Build;
import dev.nbt.workbench.bluetooth.BluetoothTlsStream;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.net.ssl.SSLContext;

/** Secure RFCOMM connection to the explicitly enrolled temporary agent. No discovery or startup writes. */
final class BluetoothCompanion implements AutoCloseable {
    static final UUID SERVICE=UUID.fromString("f861b20a-c7b1-4cf3-8908-59b049a1b8d0");
    record Lease(String session,String serverCertificateSha256,long expiresUtcMillis){
        Lease{if(!session.matches("[0-9a-f]{32}") || !serverCertificateSha256.matches("[0-9a-f]{64}"))throw new IllegalArgumentException("Invalid enrollment");}
        boolean expired(){return System.currentTimeMillis()>=expiresUtcMillis;}
    }
    record Device(String address,String name){}
    private final ScheduledExecutorService timer=Executors.newSingleThreadScheduledExecutor(r->{Thread t=new Thread(r,"companion-deadline");t.setDaemon(true);return t;});
    private final AtomicBoolean closed=new AtomicBoolean();
    private final BluetoothSocket socket;
    private CompanionClient client;
    private volatile long deadline;
    private ScheduledFuture<?> watcher;
    private BluetoothCompanion(BluetoothSocket socket){this.socket=socket;}
    static boolean permitted(Context context){return Build.VERSION.SDK_INT<31 || context.checkSelfPermission("android.permission.BLUETOOTH_CONNECT")==PackageManager.PERMISSION_GRANTED;}
    private static BluetoothAdapter adapter(Context context)throws IOException{
        if(!permitted(context))throw new IOException("Allow Nearby devices before Bluetooth connection");
        BluetoothManager manager=(BluetoothManager)context.getSystemService(Context.BLUETOOTH_SERVICE);
        BluetoothAdapter adapter=manager==null?null:manager.getAdapter();if(adapter==null || !adapter.isEnabled())throw new IOException("Turn on Bluetooth and pair the HU in Android settings");return adapter;
    }
    @android.annotation.SuppressLint("MissingPermission") // adapter() checks CONNECT before every platform call.
    static List<Device> devices(Context context)throws IOException{
        List<Device> result=new ArrayList<>();for(BluetoothDevice d:adapter(context).getBondedDevices())result.add(new Device(d.getAddress(),d.getName()==null?"Paired device":d.getName()));
        result.sort(Comparator.comparing(Device::name).thenComparing(Device::address));return result;
    }
    @android.annotation.SuppressLint("MissingPermission") // adapter() rejects absent CONNECT; no fallback path.
    static BluetoothCompanion connect(Context context,String address,Lease lease)throws Exception{
        if(lease==null || lease.expired())throw new IOException("Temporary agent enrollment expired; start it over ENET again");
        if(address==null || !BluetoothAdapter.checkBluetoothAddress(address))throw new IOException("Select a paired HU");
        CompanionCredentials.Identity identity=CompanionCredentials.get(context);if(identity==null)throw new IOException("Enroll this phone over ENET first");
        BluetoothSocket socket=adapter(context).getRemoteDevice(address).createRfcommSocketToServiceRecord(SERVICE);
        BluetoothCompanion connection=new BluetoothCompanion(socket);connection.deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(30);
        connection.watcher=connection.timer.scheduleWithFixedDelay(()->{
            if(lease.expired() || connection.deadline!=0 && System.nanoTime()>=connection.deadline)connection.close();
        },100,100,TimeUnit.MILLISECONDS);
        try{
            socket.connect();
            SSLContext tlsContext=BluetoothTlsStream.pinnedClientContext(new javax.net.ssl.KeyManager[]{CompanionCredentials.keyManagers(identity)},hex(lease.serverCertificateSha256()));
            BluetoothTlsStream tls=new BluetoothTlsStream(tlsContext,socket.getInputStream(),socket.getOutputStream(),20000);tls.startHandshake();
            connection.client=new CompanionClient(tls.getInputStream(),tls.getOutputStream(),connection,lease.session());
            connection.client.status();connection.deadline=0;return connection;
        }catch(Exception failure){connection.close();throw failure;}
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
