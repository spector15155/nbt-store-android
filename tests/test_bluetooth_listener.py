"""Exercise the real listener lifecycle and socket deadlines with an in-memory radio."""
from pathlib import Path
import subprocess
import tempfile
import unittest

ROOT = Path(__file__).resolve().parents[1]
JAVA = ROOT / "app/src/main/java/dev/nbt/workbench"
STUBS = {
    "android/annotation/SuppressLint.java": '''package android.annotation;
public @interface SuppressLint { String[] value(); }''',
    "android/os/Build.java": '''package android.os;
public class Build { public static class VERSION { public static int SDK_INT=31; } }''',
    "android/content/pm/PackageManager.java": '''package android.content.pm;
public class PackageManager { public static final int PERMISSION_GRANTED=0; }''',
    "android/content/Context.java": '''package android.content;
public class Context {
 public static final String BLUETOOTH_SERVICE="bluetooth"; public boolean allowed=true;
 public int checkSelfPermission(String permission){return allowed?0:-1;}
 public Object getSystemService(String name){return new android.bluetooth.BluetoothManager();}
}''',
    "android/bluetooth/BluetoothManager.java": '''package android.bluetooth;
public class BluetoothManager { public BluetoothAdapter getAdapter(){return BluetoothAdapter.radio;} }''',
    "android/bluetooth/BluetoothAdapter.java": '''package android.bluetooth;
public class BluetoothAdapter {
 public static final BluetoothAdapter radio=new BluetoothAdapter();
 public boolean enabled=true; public int registrations; public BluetoothServerSocket server;
 public boolean isEnabled(){return enabled;}
 public BluetoothDevice getRemoteDevice(String address){return new BluetoothDevice(address);}
 public java.util.Set<BluetoothDevice> getBondedDevices(){return java.util.Set.of(new BluetoothDevice());}
 public BluetoothServerSocket listenUsingRfcommWithServiceRecord(String name,java.util.UUID uuid){
  registrations++;server=new BluetoothServerSocket();return server;
 }
}''',
    "android/bluetooth/BluetoothServerSocket.java": '''package android.bluetooth;
public class BluetoothServerSocket {
 public volatile boolean closed; public volatile int waiting; private BluetoothSocket pending;
 public synchronized void offer(BluetoothSocket socket){pending=socket;notifyAll();}
 public synchronized BluetoothSocket accept()throws java.io.IOException{
  waiting++;try{while(pending==null&&!closed)wait();}
  catch(InterruptedException e){throw new java.io.IOException(e);}finally{waiting--;}
  if(closed)throw new java.io.IOException("listener closed");
  BluetoothSocket socket=pending;pending=null;return socket;
 }
 public synchronized void close()throws java.io.IOException{closed=true;notifyAll();}
}''',
    "android/os/ParcelUuid.java": "package android.os; public record ParcelUuid(java.util.UUID uuid){ public java.util.UUID getUuid(){return uuid;} }",
    "android/bluetooth/BluetoothDevice.java": '''package android.bluetooth;
public class BluetoothDevice {
 public static final int BOND_BONDED=12;
 public static final java.util.concurrent.BlockingQueue<String> written=new java.util.concurrent.LinkedBlockingQueue<>();
 private final String address;
 public BluetoothDevice(){this("00:11:22:33:44:55");}
 public BluetoothDevice(String address){this.address=address;}
 public String getAddress(){return address;}
 public String getName(){return "BMW";}
 public int getBondState(){return BOND_BONDED;}
 public static boolean noDun;
 public android.os.ParcelUuid[] getUuids(){return new android.os.ParcelUuid[]{new android.os.ParcelUuid(java.util.UUID.fromString((noDun?"00001101":"00001103")+"-0000-1000-8000-00805f9b34fb"))};}
 public boolean fetchUuidsWithSdp(){BluetoothSocket.sdp.countDown();return true;}
 public BluetoothSocket createRfcommSocketToServiceRecord(java.util.UUID uuid){
  if(BluetoothAdapter.radio.server==null||BluetoothAdapter.radio.server.closed)throw new AssertionError("signal before SDP publication");
  return new BluetoothSocket(address,uuid);
 }
}''',
    "android/bluetooth/BluetoothSocket.java": '''package android.bluetooth;
public class BluetoothSocket {
 private boolean closed;
 private final String address;
 private final java.util.UUID outgoing;
 public BluetoothSocket(){this("00:11:22:33:44:55",null);}
 public BluetoothSocket(String address,java.util.UUID outgoing){this.address=address;this.outgoing=outgoing;}
 public static volatile boolean refuseSerial;
 public static final java.util.concurrent.CountDownLatch missedCallback=new java.util.concurrent.CountDownLatch(1);
 public static final java.util.concurrent.CountDownLatch serialWake=new java.util.concurrent.CountDownLatch(1);
 public static final java.util.concurrent.CountDownLatch wake=new java.util.concurrent.CountDownLatch(1);
 public static final java.util.concurrent.CountDownLatch sdp=new java.util.concurrent.CountDownLatch(1);
 public void connect()throws java.io.IOException{
  if(outgoing.toString().startsWith("00001101")){serialWake.countDown();return;}
  if(outgoing.toString().startsWith("00001103")){
   if(!refuseSerial){missedCallback.countDown();return;}
   wake.countDown();return;
  }
  else if(refuseSerial)throw new java.io.IOException("serial unavailable");
 }
 private final java.io.InputStream input=new java.io.InputStream(){
  public int read()throws java.io.IOException{
   synchronized(BluetoothSocket.this){try{while(!closed)BluetoothSocket.this.wait();}
   catch(InterruptedException e){throw new java.io.IOException(e);}}
   throw new java.io.IOException("peer closed");
  }
 };
 public static byte[] greeting;
 public java.io.InputStream getInputStream(){
  if(greeting==null)return input;
  return new java.io.SequenceInputStream(new java.io.ByteArrayInputStream(greeting),input){
   public int available(){return 0;}
  };
 }
 public java.io.OutputStream getOutputStream(){
  if(outgoing==null)return new java.io.ByteArrayOutputStream();
  if(outgoing.toString().startsWith("0000110"))throw new AssertionError("data on wake channel");
  return new java.io.OutputStream(){
   public void write(int b){throw new AssertionError("expected complete knock");}
   public void write(byte[] data,int offset,int length){
    BluetoothDevice.written.add(outgoing+" "+new String(data,offset,length,java.nio.charset.StandardCharsets.US_ASCII));
   }
  };
 }
 public BluetoothDevice getRemoteDevice(){return new BluetoothDevice(address);}
 public synchronized boolean isConnected(){return !closed;}
 public synchronized void close()throws java.io.IOException{closed=true;notifyAll();}
}''',
    "dev/nbt/workbench/bluetooth/BluetoothTlsStream.java": '''package dev.nbt.workbench.bluetooth;
public class BluetoothTlsStream {
 private final java.io.InputStream in;private final java.io.OutputStream out;
 public static javax.net.ssl.SSLContext pinnedClientContext(javax.net.ssl.KeyManager[] keys,byte[] pin){return null;}
 public BluetoothTlsStream(javax.net.ssl.SSLContext context,java.io.InputStream in,java.io.OutputStream out,int timeout){this.in=in;this.out=out;}
 public void startHandshake(){}
 public java.io.InputStream getInputStream(){return in;}
 public java.io.OutputStream getOutputStream(){return out;}
}''',
    "dev/nbt/workbench/CompanionCredentials.java": '''package dev.nbt.workbench;
class CompanionCredentials {
 static class Identity {String certificatePem="test",certificateSha256="test";}
 static Identity create(android.content.Context context){return new Identity();}
 static Identity get(android.content.Context context){return new Identity();}
 static javax.net.ssl.KeyManager keyManagers(Identity identity){return null;}
}''',
    "dev/nbt/workbench/CompanionClient.java": '''package dev.nbt.workbench;
class CompanionClient {
 boolean storeOnly(){return false;}
   static class ReplyException extends java.io.IOException {}
 CompanionClient(java.io.InputStream in,java.io.OutputStream out,AutoCloseable socket,String session){}
 static class Status {} 
 void endSession(){}
 Status status(){return new Status();}
}''',
}
DRIVER = r'''
package dev.nbt.workbench;
import android.bluetooth.*;
import android.content.Context;
import java.io.IOException;
import java.util.concurrent.*;
public class ListenerDriver {
 static void ok(boolean value,String why){if(!value)throw new AssertionError(why);}
 static void waiting(BluetoothServerSocket server)throws Exception{
  long end=System.nanoTime()+TimeUnit.SECONDS.toNanos(2);
  while(server.waiting==0&&System.nanoTime()<end)Thread.sleep(5);
  ok(server.waiting==1,"listener did not start");
 }
 public static void main(String[] args)throws Exception{
  Context context=new Context();BluetoothAdapter radio=BluetoothAdapter.radio;
  context.allowed=false;
  try{BluetoothCompanion.prepareListening(context);throw new AssertionError("permission bypass");}catch(IOException expected){}
  context.allowed=true;radio.enabled=false;
  try{BluetoothCompanion.prepareListening(context);throw new AssertionError("disabled radio accepted");}catch(IOException expected){}
  radio.enabled=true;ok(radio.registrations==0,"failed preflight advertised a service");
  BluetoothServerSocket advertised=BluetoothCompanion.prepareListening(context);
  ok(radio.registrations==1,"service not advertised before enrollment");
  BluetoothCompanion.Lease lease=new BluetoothCompanion.Lease("1".repeat(32),"2".repeat(64),System.currentTimeMillis()+10000);
  ExecutorService executor=Executors.newSingleThreadExecutor();
  try{
   Future<BluetoothCompanion> first=executor.submit(()->BluetoothCompanion.acceptFromCar(context,lease,null));
   waiting(advertised);ok(radio.registrations==1&&!advertised.closed,"accept replaced the published SDP service");
   BluetoothSocket peer=new BluetoothSocket();advertised.offer(peer);
   BluetoothCompanion connection=first.get(2,TimeUnit.SECONDS);
   ok(!advertised.closed,"accepted connection removed the SDP service");
   long start=System.nanoTime();
   try{connection.call(()->{throw new CompanionClient.ReplyException();},1000);throw new AssertionError();}
   catch(CompanionClient.ReplyException expected){}
   if(!connection.isConnected())throw new AssertionError("Command error disconnected Bluetooth");
   try{connection.call(()->peer.getInputStream().read(),100);throw new AssertionError("blocked peer call returned");}catch(IOException expected){}
   ok(System.nanoTime()-start<TimeUnit.SECONDS.toNanos(2),"socket deadline did not unblock a read");
   ok(!connection.isConnected(),"timed out peer is still connected");
   Future<BluetoothCompanion> second=executor.submit(()->BluetoothCompanion.acceptFromCar(context,lease,null));
   waiting(advertised);ok(radio.registrations==1&&!advertised.closed,"reconnect lost the original SDP registration");
   advertised.offer(new BluetoothSocket());second.get(2,TimeUnit.SECONDS).close();
   BluetoothCompanion.stopListening();ok(advertised.closed,"stop did not close the listener");
   BluetoothServerSocket expiring=BluetoothCompanion.prepareListening(context);
   BluetoothCompanion.Lease shortLease=new BluetoothCompanion.Lease("3".repeat(32),"4".repeat(64),System.currentTimeMillis()+1800);
   Future<BluetoothCompanion> expires=executor.submit(()->BluetoothCompanion.acceptFromCar(context,shortLease,null));
   waiting(expiring);
   try{expires.get(3,TimeUnit.SECONDS);throw new AssertionError("expired enrollment accepted");}catch(ExecutionException expected){}
   ok(expiring.closed,"lease expiry left the service registered");
   byte[] cert=java.nio.file.Files.readAllBytes(java.nio.file.Path.of(args[0]));
   String pin=java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(cert));
   BluetoothCompanion.Lease installed=new BluetoothCompanion.Lease("5".repeat(32),pin,0);
   var frame=new java.io.ByteArrayOutputStream();var out=new java.io.DataOutputStream(frame);
   out.writeBytes("NBTS3"+installed.session());out.writeShort(cert.length);out.write(cert);
   BluetoothSocket.greeting=frame.toByteArray();
   ok(installed.persistent()&&!installed.expired(),"installed enrollment expired at epoch zero");
   BluetoothServerSocket persistent=BluetoothCompanion.prepareListening(context);
   Future<BluetoothCompanion> durable=executor.submit(()->BluetoothCompanion.acceptFromCar(context,installed,null));waiting(persistent);
   ok(!durable.isDone()&&!persistent.closed,"installed listener was closed by a lease deadline");
   persistent.offer(new BluetoothSocket());durable.get(5,TimeUnit.SECONDS).close();
   ok(!persistent.closed,"installed SDP service disappeared after connection");
   Future<BluetoothCompanion> returning=executor.submit(()->BluetoothCompanion.acceptFromCar(context,installed,"00:11:22:33:44:55",null));
   String knock=BluetoothDevice.written.poll(2,TimeUnit.SECONDS);
   ok((BluetoothCompanion.SERVICE+" NBTS-KNOCK-1\n").equals(knock),"readiness signal missing or sent to wrong service");
   BluetoothSocket wrong=new BluetoothSocket("10:11:22:33:44:55",null);
   persistent.offer(wrong);
   long ignoredBy=System.nanoTime()+TimeUnit.SECONDS.toNanos(2);
   while(wrong.isConnected() && System.nanoTime()<ignoredBy)Thread.sleep(5);
   ok(!wrong.isConnected()&&!returning.isDone(),"unselected peer was accepted");
   persistent.offer(new BluetoothSocket());returning.get(5,TimeUnit.SECONDS).close();
   BluetoothCompanion.stopListening();
   ok(persistent.closed,"manual disconnect left old listener open");
   BluetoothServerSocket reopened=BluetoothCompanion.prepareListening(context);
   ok(reopened!=persistent,"manual reconnect reused a closed listener");
   Future<BluetoothCompanion> reconnectAttempt=executor.submit(()->BluetoothCompanion.acceptFromCar(context,installed,"00:11:22:33:44:55",null));
   ok(knock.equals(BluetoothDevice.written.poll(2,TimeUnit.SECONDS)),"manual reconnect did not signal");
   // HU is still releasing the old link and ignores the first successful write.
   ok(knock.equals(BluetoothDevice.written.poll(8,TimeUnit.SECONDS)),"missing bounded second readiness signal");
   ok(BluetoothSocket.missedCallback.await(4,TimeUnit.SECONDS),"No fallback after two unacknowledged writes");
   reopened.offer(new BluetoothSocket());
   try(BluetoothCompanion link=reconnectAttempt.get(5,TimeUnit.SECONDS)){ok(link.isConnected(),"second connection failed");}
   BluetoothSocket.refuseSerial=true;
   Future<BluetoothCompanion> fallback=executor.submit(()->BluetoothCompanion.acceptFromCar(context,installed,"00:11:22:33:44:55",null));
   ok(!BluetoothSocket.sdp.await(1,TimeUnit.SECONDS),"SDP refresh raced the return link");
   ok(BluetoothSocket.sdp.await(3,TimeUnit.SECONDS),"Missing delayed SDP refresh after serial refusal");
   ok(BluetoothSocket.wake.await(4,TimeUnit.SECONDS),"No wake after two refusals");
   reopened.offer(new BluetoothSocket());
   try(BluetoothCompanion link=fallback.get(5,TimeUnit.SECONDS)){ok(link.initialStatus()!=null,"initial status missing");}
   BluetoothDevice.noDun=true;
   Future<BluetoothCompanion> serial=executor.submit(()->BluetoothCompanion.acceptFromCar(context,installed,"00:11:22:33:44:55",null));
   ok(BluetoothSocket.serialWake.await(7,TimeUnit.SECONDS),"No SPP wake without DUN");
   reopened.offer(new BluetoothSocket());
   serial.get(2,TimeUnit.SECONDS).close();
   BluetoothSocket.greeting=null;
   var accepted=new CountDownLatch(1);
   Future<BluetoothCompanion> stalled=executor.submit(()->BluetoothCompanion.acceptFromCar(context,installed,"",null,
       stage->{if(stage==BluetoothCompanion.Stage.CERTIFICATE)accepted.countDown();}));
   waiting(reopened);reopened.offer(new BluetoothSocket());
   ok(accepted.await(2,TimeUnit.SECONDS),"no accepted socket to cancel");
   BluetoothCompanion.stopListening();
   try{stalled.get(1,TimeUnit.SECONDS);throw new AssertionError("cancel accepted");}catch(ExecutionException expected){}
   System.out.println("Bluetooth publication, readiness and selected peer, reconnect, blocked-read deadline and expiry passed");
  }finally{BluetoothCompanion.stopListening();executor.shutdownNow();}
 }
}
'''


class BluetoothListenerTests(unittest.TestCase):
    def test_continuous_publication_and_bounded_calls(self):
        with tempfile.TemporaryDirectory(prefix="nbt-listener-") as directory:
            folder = Path(directory)
            sources = []
            for name, source in {**STUBS, "dev/nbt/workbench/ListenerDriver.java": DRIVER}.items():
                path = folder / name
                path.parent.mkdir(parents=True, exist_ok=True)
                path.write_text(source, encoding="utf-8")
                sources.append(str(path))
            subprocess.run(["javac", "--release", "17", "-d", directory,
                            str(JAVA / "BluetoothCompanion.java"), *sources], check=True, timeout=30)
            store=str(folder/"fixture.p12")
            cert=str(folder/"fixture.der")
            subprocess.run(["keytool","-genkeypair","-alias","test","-keystore",store,"-storepass","testpass",
                            "-keyalg","EC","-dname","CN=Fixture","-validity","2"],check=True)
            subprocess.run(["keytool","-exportcert","-keystore",store,"-alias","test","-storepass","testpass","-file",cert],check=True)
            subprocess.run(["java", "-cp", directory, "dev.nbt.workbench.ListenerDriver",cert],
                           check=True, timeout=40)


if __name__ == "__main__":
    unittest.main()
