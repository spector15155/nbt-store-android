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
    private static final UUID SPP=UUID.fromString("00001101-0000-1000-8000-00805f9b34fb");
    private static final UUID DUN=UUID.fromString("00001103-0000-1000-8000-00805f9b34fb");
    static final String SERVICE_NAME="NbtStoreDebug";

    private static final byte[] KNOCK="NBTS-KNOCK-1\n".getBytes(java.nio.charset.StandardCharsets.US_ASCII);
    record HeadUnit(String name,String address){}
    enum Stage {
        LISTENING("Listening for the paired HU"), SIGNALING("Signaling the paired HU"),
        WAITING("Readiness sent. Waiting for the HU to connect"),
        CERTIFICATE("HU connected. Checking its certificate"),
        NO_REPLY("No reply from the HU. Check that it is awake, then retry"),
        CONNECTED("Authenticated Bluetooth connection");
        final String label;
        Stage(String label){this.label=label;}
    }
    private static final AtomicReference<BluetoothSocket> NEGOTIATING=new AtomicReference<>();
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
    private CompanionClient.Status initialStatus;
    CompanionClient.Status initialStatus(){return initialStatus;}
    private volatile long deadline;
    private Lease negotiated;
    private boolean ownerBackup;
    boolean supportsOwnerBackup(){return ownerBackup;}
    Lease negotiatedLease(){return negotiated;}
    boolean storeOnly(){return client!=null && client.storeOnly();}
    private ScheduledFuture<?> watcher;
    private BluetoothCompanion(BluetoothSocket socket){this.socket=socket;}
    static boolean permitted(Context context){return Build.VERSION.SDK_INT<31 || context.checkSelfPermission("android.permission.BLUETOOTH_CONNECT")==PackageManager.PERMISSION_GRANTED;}
    static synchronized void stopListening(){closeSocket(NEGOTIATING.getAndSet(null));BluetoothServerSocket server=LISTENING.getAndSet(null);if(server!=null)try{server.close();}catch(IOException ignored){}}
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
    @android.annotation.SuppressLint("MissingPermission")
    static java.util.List<HeadUnit> pairedHeadUnits(Context context)throws IOException{
        java.util.List<HeadUnit> devices=new java.util.ArrayList<>();
        for(BluetoothDevice device:adapter(context).getBondedDevices()){
            String name=device.getName();
            devices.add(new HeadUnit(name==null||name.isBlank()?"Bluetooth device":name,device.getAddress()));
        }
        devices.sort(java.util.Comparator.comparing(HeadUnit::name).thenComparing(HeadUnit::address));
        return devices;
    }
    /** Wait on the continuously advertised service until the car dials or the enrollment expires. */
    @android.annotation.SuppressLint("MissingPermission") // adapter() rejects absent CONNECT; no fallback path.
    static BluetoothCompanion acceptFromCar(Context context,Lease lease,Consumer<String> note)throws Exception{
        return acceptFromCar(context,lease,"",note);
    }
    @android.annotation.SuppressLint("MissingPermission")
    static BluetoothCompanion acceptFromCar(Context context,Lease lease,String target,Consumer<String> note)throws Exception{
        return acceptFromCar(context,lease,target,note,stage->{});
    }
    @android.annotation.SuppressLint("MissingPermission")
    static BluetoothCompanion acceptFromCar(Context context,Lease lease,String target,Consumer<String> note,Consumer<Stage> progress)throws Exception{
        return acceptFromCar(context,lease,target,note,progress,false);
    }
    @android.annotation.SuppressLint("MissingPermission")
    static BluetoothCompanion acceptFromCar(Context context,Lease lease,String target,Consumer<String> note,Consumer<Stage> progress,boolean manual)throws Exception{
        if(lease!=null && lease.expired())throw new IOException("Bluetooth agent enrollment expired");
        if(lease==null && target.isEmpty())throw new IOException("Select the paired HU first");
        BluetoothDevice remote=null;
        if(!target.isEmpty()){
            remote=adapter(context).getRemoteDevice(target);
            if(remote.getBondState()!=BluetoothDevice.BOND_BONDED)throw new IOException("Pair the selected HU in Android Bluetooth settings");
        }
        CompanionCredentials.Identity identity=CompanionCredentials.create(context);
        BluetoothServerSocket server=prepareListening(context);
        progress.accept(Stage.LISTENING);
        if(note!=null)note.accept("listening for the car on "+SERVICE_NAME);
        long waitMs=lease==null||lease.persistent()?Long.MAX_VALUE:lease.expiresUtcMillis()-System.currentTimeMillis();
        if(waitMs<1000){if(LISTENING.compareAndSet(server,null))try{server.close();}catch(IOException ignored){} throw new IOException("Bluetooth agent enrollment expired; start it over ENET again");}
        ScheduledExecutorService clock=Executors.newScheduledThreadPool(2,r->{Thread t=new Thread(r,"companion-listen");t.setDaemon(true);return t;});
        if(lease!=null&&!lease.persistent())clock.schedule(()->{if(LISTENING.compareAndSet(server,null))try{server.close();}catch(IOException ignored){}},waitMs,TimeUnit.MILLISECONDS);
        AtomicBoolean accepting=new AtomicBoolean(true);
        AtomicReference<BluetoothSocket> outgoing=new AtomicReference<>();
        BluetoothDevice paired=remote;
        // Leave enough time for the HU to initiate its reverse connection.
        if(paired!=null)clock.schedule(()->{
            if(accepting.get() && LISTENING.compareAndSet(server,null)){
                progress.accept(Stage.NO_REPLY);
                if(note!=null)note.accept("No return link after readiness signals");
                try{server.close();}catch(IOException ignored){}
            }
        },manual?40:22,TimeUnit.SECONDS);
        Future<?> signals=paired==null?null:clock.submit(()->signalReady(paired,clock,accepting,outgoing,note,progress,manual));
        BluetoothSocket accepted;
        try{
            for(;;){
                accepted=server.accept();
                BluetoothDevice peer=accepted.getRemoteDevice();
                if(peer!=null && peer.getBondState()==BluetoothDevice.BOND_BONDED && (paired==null || target.equalsIgnoreCase(peer.getAddress())))break;
                closeSocket(accepted);
                if(note!=null)note.accept("ignored a link from a different paired device");
            }
        }catch(IOException failure){
            boolean unexpected=LISTENING.compareAndSet(server,null);
            if(unexpected)try{server.close();}catch(IOException ignored){}
            if(unexpected && note!=null)note.accept("Listener ended: "+failure.getClass().getSimpleName()+" ("+failure.getMessage()+")");
            throw new IOException("The car has not opened the link yet",failure);
        }finally{
            accepting.set(false);
            if(signals!=null)signals.cancel(true);
            closeSocket(outgoing.getAndSet(null));
            clock.shutdownNow();
        }
        synchronized(BluetoothCompanion.class){
            if(LISTENING.get()!=server || !NEGOTIATING.compareAndSet(null,accepted)){
                closeSocket(accepted);throw new IOException("Bluetooth listener was replaced");
            }
        }
        if(note!=null)note.accept("car opened the serial link");
        progress.accept(Stage.CERTIFICATE);
        BluetoothCompanion connection=new BluetoothCompanion(accepted);
        connection.watcher=connection.timer.scheduleWithFixedDelay(()->{
            long until=connection.deadline;
            if(lease!=null&&lease.expired()||until!=0&&System.nanoTime()>=until)connection.close();
        },100,100,TimeUnit.MILLISECONDS);
        try{
            BluetoothCompanion authenticated=handshake(connection,identity,lease,note);
            progress.accept(Stage.CONNECTED);return authenticated;
        }
        catch(Exception failure){connection.close();throw failure;}
        finally{NEGOTIATING.compareAndSet(accepted,null);}
    }
    @android.annotation.SuppressLint("MissingPermission")
    private static void signalReady(BluetoothDevice car,ScheduledExecutorService clock,AtomicBoolean accepting,
                                    AtomicReference<BluetoothSocket> outgoing,Consumer<String> note,Consumer<Stage> progress,boolean manual){
        progress.accept(Stage.SIGNALING);
        // Keep a single SDP record while the HU resolves the service. Rebinding
        // between attempts can invalidate a callback already queued by the car.
        int attempts=manual?3:2;
        for(int attempt=0;attempt<attempts && accepting.get();attempt++){
            BluetoothSocket candidate=null;
            ScheduledFuture<?> timeout=null;
            try{
                candidate=car.createRfcommSocketToServiceRecord(SERVICE);
                outgoing.set(candidate);
                if(!accepting.get())return;
                BluetoothSocket pending=candidate;
                timeout=clock.schedule(()->closeSocket(pending),2200,TimeUnit.MILLISECONDS);
                candidate.connect();
                if(accepting.get()){
                    candidate.getOutputStream().write(KNOCK);
                    candidate.getOutputStream().flush();
                    if(note!=null)note.accept("sent readiness signal over RFCOMM");
                    if(accepting.get())progress.accept(Stage.WAITING);
                    Thread.sleep(1300);
                    // A successful write can arrive while the HU is releasing the previous
                    // session. Keep this SDP registration and retry once if no callback came.
                    if(!accepting.get())return;
                }
            }catch(InterruptedException ended){
                Thread.currentThread().interrupt();return;
            }catch(IOException|RuntimeException unavailable){
                if(accepting.get() && note!=null)note.accept("Store RFCOMM attempt "+(attempt+1)+" failed: "+
                        unavailable.getClass().getSimpleName()+" ("+unavailable.getMessage()+")");
                if(attempt==0 && accepting.get()){
                    // The HU often refuses the outbound socket just before it
                    // calls back. Skip the extra SDP exchange on that path.
                    clock.schedule(()->{
                        if(accepting.get())try{car.fetchUuidsWithSdp();}catch(RuntimeException ignored){}
                    },2500,TimeUnit.MILLISECONDS);
                }
            }finally{
                if(timeout!=null)timeout.cancel(false);
                if(outgoing.compareAndSet(candidate,null))closeSocket(candidate);
            }
            // A successful write means the phone queued bytes. It does not
            // prove GAP delivered a request or the HU returned the link.
            if(attempt==1 && accepting.get())
                wakePairedCar(car,clock,accepting,outgoing,note);
            if(attempt+1<attempts && accepting.get())try{Thread.sleep(attempt==0?4500:9000);}
            catch(InterruptedException stopped){Thread.currentThread().interrupt();return;}
        }
    }
    // A GAP request can reach the HU even if its custom Store UUID is missing
    // from SDP. Never write Store data to DUN or request a network connection.
    @android.annotation.SuppressLint("MissingPermission")
    private static void wakePairedCar(BluetoothDevice car,ScheduledExecutorService clock,AtomicBoolean accepting,
                                      AtomicReference<BluetoothSocket> outgoing,Consumer<String> note){
        BluetoothSocket wake=null;
        ScheduledFuture<?> timeout=null;
        try{
            android.os.ParcelUuid[] services=car.getUuids();
            boolean dun=false,spp=false;
            if(services!=null)for(android.os.ParcelUuid service:services){
                if(service==null)continue;
                dun|=DUN.equals(service.getUuid());
                spp|=SPP.equals(service.getUuid());
            }
            if(!dun && !spp){
                if(note!=null)note.accept("Neither DUN nor SPP advertised by the paired HU");
                return;
            }
            if(!accepting.get() || car.getBondState()!=BluetoothDevice.BOND_BONDED)return;
            wake=car.createRfcommSocketToServiceRecord(dun?DUN:SPP);
            outgoing.set(wake);
            if(!accepting.get())return;
            BluetoothSocket pending=wake;
            timeout=clock.schedule(()->closeSocket(pending),1500,TimeUnit.MILLISECONDS);
            if(note!=null)note.accept("Requesting one "+(dun?"DUN":"SPP")+" wake event; waiting for the Store callback");
            wake.connect();
        }catch(IOException|RuntimeException unavailable){
            // A refusal is expected on HUs that report the request to GAP.
            if(accepting.get() && note!=null)note.accept("Wake socket ended: "+unavailable.getClass().getSimpleName());
        }finally{
            if(timeout!=null)timeout.cancel(false);
            if(outgoing.compareAndSet(wake,null))closeSocket(wake);
        }
    }

    private static void closeSocket(BluetoothSocket socket){
        if(socket!=null)try{socket.close();}catch(IOException ignored){}
    }
    // The secure RFCOMM socket has already been checked against the selected bond.
    // Exchange public certificates only. The client key never leaves AndroidKeyStore.
    static final class MissingGreeting extends IOException{
        MissingGreeting(IOException cause){super("Store callback closed before the agent greeting",cause);}
    }
    static Lease negotiate(InputStream input,OutputStream output,CompanionCredentials.Identity identity,Lease saved)throws Exception{
        // A persistent agent always sends NBTS3 first. available() may report
        // zero on a Bluetooth stream until the first blocking read.
        if(saved!=null && !saved.persistent())return saved;
        DataInputStream in=new DataInputStream(input);
        byte[] header=new byte[37];
        try{in.readFully(header);}catch(IOException lost){throw new MissingGreeting(lost);}
        String hello=new String(header,java.nio.charset.StandardCharsets.US_ASCII);
        if(!hello.matches("NBTS3[0-9a-f]{32}"))throw new IOException("Unexpected Bluetooth service");
        int length=in.readUnsignedShort();
        if(length<1 || length>8192)throw new IOException("Invalid HU certificate size");
        byte[] pem=new byte[length];in.readFully(pem);
        var cert=(java.security.cert.X509Certificate)java.security.cert.CertificateFactory.getInstance("X.509").generateCertificate(new ByteArrayInputStream(pem));
        cert.verify(cert.getPublicKey());
        byte[] digest=java.security.MessageDigest.getInstance("SHA-256").digest(cert.getEncoded());
        StringBuilder pin=new StringBuilder();
        for(byte b:digest)pin.append(String.format(java.util.Locale.ROOT,"%02x",b&255));
        Lease offered=new Lease(hello.substring(5),pin.toString(),0);
        if(saved!=null && (!saved.session().equals(offered.session()) || !saved.serverCertificateSha256().equals(offered.serverCertificateSha256())))
            throw new IOException("HU certificate changed. Check the selected car.");
        byte[] client=identity.certificatePem.getBytes(java.nio.charset.StandardCharsets.US_ASCII);
        if(client.length==0 || client.length>8192)throw new IOException("Invalid phone certificate size");
        DataOutputStream out=new DataOutputStream(output);
        out.writeBytes(identity.certificateSha256);out.writeShort(client.length);out.write(client);out.flush();
        return offered;
    }

    private static BluetoothCompanion handshake(BluetoothCompanion connection,CompanionCredentials.Identity identity,Lease lease,Consumer<String> note)throws Exception{
        connection.deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(8);
        try{
        if(note!=null)note.accept("Waiting for agent identity");
        Lease previous=lease;
        lease=negotiate(connection.socket.getInputStream(),connection.socket.getOutputStream(),identity,previous);
        connection.deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(15);
        if(note!=null)note.accept("Agent identity received; starting pinned TLS");
        connection.ownerBackup=lease!=previous;
        connection.negotiated=lease;
        SSLContext tlsContext=BluetoothTlsStream.pinnedClientContext(new javax.net.ssl.KeyManager[]{CompanionCredentials.keyManagers(identity)},hex(lease.serverCertificateSha256()));
        BluetoothTlsStream tls=new BluetoothTlsStream(tlsContext,connection.socket.getInputStream(),connection.socket.getOutputStream(),20000);tls.startHandshake();
        connection.client=new CompanionClient(tls.getInputStream(),tls.getOutputStream(),connection,lease.session());
        if(note!=null)note.accept("TLS established; reading initial HU status");
        connection.initialStatus=connection.client.status();return connection;
        }finally{connection.deadline=0;}
    }
    @android.annotation.SuppressLint("MissingPermission")
    String peerAddress(){
        try{BluetoothDevice device=socket.getRemoteDevice();String address=device==null?null:device.getAddress();return address==null?"":address;}
        catch(RuntimeException ignored){return "";}
    }
    synchronized <T> T call(Callable<T> operation,long timeoutMs)throws Exception{
        if(closed.get() || client==null)throw new IOException("Bluetooth disconnected");
        if(timeoutMs<1 || timeoutMs>180000)throw new IllegalArgumentException("Operation deadline");
        deadline=System.nanoTime()+TimeUnit.MILLISECONDS.toNanos(timeoutMs);
        try{return operation.call();}
        catch(CompanionClient.ReplyException reply){throw reply;}
        catch(Exception failure){close();throw failure;}
        finally{deadline=0;}
    }
    CompanionClient client(){return client;}
    boolean isConnected(){return !closed.get() && socket.isConnected();}
    private static byte[] hex(String value){byte[] bytes=new byte[32];for(int i=0;i<bytes.length;i++)bytes[i]=(byte)Integer.parseInt(value.substring(i*2,i*2+2),16);return bytes;}
    void disconnect(){
        if(closed.get() || client==null){close();return;}
        try{
            timer.schedule(this::close,1500,TimeUnit.MILLISECONDS);
            Thread end=new Thread(()->{
                try{call(()->{client.endSession();return null;},1200);}
                catch(Exception ignored){/* Older agents only accept empty pings. */}
                finally{close();}
            },"companion-disconnect");
            end.setDaemon(true);
            end.start();
        }catch(RejectedExecutionException closedTimer){close();}
    }
    @Override public void close(){
        if(!closed.compareAndSet(false,true))return;
        // Closing the underlying Bluetooth socket unblocks read/connect even if
        // an SSLEngine method holds its monitor. Never wait for that monitor here.
        try{socket.close();}catch(IOException ignored){}
        if(watcher!=null)watcher.cancel(false);timer.shutdown();
    }
}
