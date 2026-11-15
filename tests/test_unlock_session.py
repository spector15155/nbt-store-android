"""Exercise the production WebSocket listener with memory-only vehicle/relay doubles."""
import os
from pathlib import Path
import subprocess
import tempfile
import unittest

ROOT = Path(__file__).resolve().parents[1]
JAVA = ROOT / "app/src/main/java/dev/nbt/workbench"
NETWORK = r'''
package android.net;
public class Network {
 public javax.net.SocketFactory getSocketFactory(){throw new AssertionError("No live network in tests");}
 public java.net.InetAddress[] getAllByName(String host){throw new AssertionError("No live DNS in tests");}
}
'''
DRIVER = r'''
package dev.nbt.workbench;
import java.io.*;
import java.net.Socket;
import java.lang.reflect.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Consumer;
import okhttp3.*;
import okio.ByteString;

public final class UnlockListenerDriver {
 static void require(boolean condition){if(!condition)throw new AssertionError();}
 static final class Car extends Socket {
  final ByteArrayOutputStream bytes=new ByteArrayOutputStream();
  @Override public OutputStream getOutputStream(){return bytes;}
 }
 static final class Relay implements WebSocket {
  boolean cancelled,closed;
  public Request request(){throw new AssertionError("No requests in listener tests");}
  public long queueSize(){return 0;}
  public boolean send(String text){throw new AssertionError("No text sends");}
  public boolean send(ByteString bytes){throw new AssertionError("No sends in these callbacks");}
  public boolean close(int code,String reason){closed=true;return true;}
  public void cancel(){cancelled=true;}
 }
 static final class Fixture {
  final UnlockSession session=new UnlockSession();final Car car=new Car();final Relay relay=new Relay();
  final CompletableFuture<String> done=new CompletableFuture<>();final List<String> progress=new ArrayList<>();
  final WebSocketListener listener;
  Fixture()throws Exception{
   Field guard=UnlockSession.class.getDeclaredField("guard");guard.setAccessible(true);guard.set(session,new HsfzGuard());
   Class<?> type=Class.forName("dev.nbt.workbench.UnlockSession$RelayListener");
   Constructor<?> constructor=type.getDeclaredConstructors()[0];constructor.setAccessible(true);
   listener=(WebSocketListener)constructor.newInstance(session,car,new ArrayBlockingQueue<byte[]>(32),new CountDownLatch(1),done,(Consumer<String>)progress::add,new byte[0]);
  }
  void message(byte[] bytes){listener.onMessage(relay,ByteString.of(bytes));}
 }
 static byte[] log(int kind,String text)throws Exception{
  ByteArrayOutputStream buffer=new ByteArrayOutputStream();DataOutputStream output=new DataOutputStream(buffer);
  byte[] bytes=text.getBytes(java.nio.charset.StandardCharsets.UTF_8);
  output.writeByte(0x82);output.writeByte(kind);output.writeInt(bytes.length);output.write(bytes);return buffer.toByteArray();
 }
 static byte[] join(byte[] a,byte[] b){byte[] out=Arrays.copyOf(a,a.length+b.length);System.arraycopy(b,0,out,a.length,b.length);return out;}
 public static void main(String[] args)throws Exception{
  switch(args[0]){
   case "proxy_routing" -> {
    boolean[] used={false,false};
    android.net.Network network=new android.net.Network(){
     @Override public javax.net.SocketFactory getSocketFactory(){used[0]=true;return javax.net.SocketFactory.getDefault();}
     @Override public java.net.InetAddress[] getAllByName(String host){used[1]=true;try{return new java.net.InetAddress[]{java.net.InetAddress.getByAddress(new byte[]{10,1,2,3})};}catch(Exception e){throw new AssertionError(e);}}
    };
    for(String host:new String[]{"localhost","LOCALHOST","127.0.0.1"}){
     used[0]=used[1]=false;
     var proxy=new java.net.Proxy(java.net.Proxy.Type.HTTP,java.net.InetSocketAddress.createUnresolved(host,2080));
     var client=UnlockSession.relayClient(network,proxy);
     require(!used[0] && !used[1] && client.proxy().equals(proxy));
     require(client.dns().lookup(host).get(0).isLoopbackAddress() && !used[1]);
     try{client.dns().lookup("remote.example");throw new AssertionError();}catch(java.net.UnknownHostException expected){}
     require(!client.retryOnConnectionFailure() && !client.followRedirects() && !client.followSslRedirects());
    }
    for(var proxy:new java.net.Proxy[]{java.net.Proxy.NO_PROXY,new java.net.Proxy(java.net.Proxy.Type.HTTP,java.net.InetSocketAddress.createUnresolved("proxy.example",8080))}){
     used[0]=used[1]=false;var client=UnlockSession.relayClient(network,proxy);require(used[0] && !used[1]);
     client.dns().lookup("remote.example");require(used[1]);
    }
   }
   case "log_kinds" -> {
    Fixture f=new Fixture();
    for(int kind=0;kind<=255;kind++)f.message(log(kind,"still working; VIN WBA12345678901234"));
    require(!f.done.isDone() && !f.relay.cancelled && f.car.bytes.size()==0 && f.progress.size()==256);
    require(f.progress.get(0).contains("0x00") && f.progress.get(255).contains("0xFF"));
    for(String line:f.progress)require(!line.contains("WBA") && !line.contains("still working"));
   }
   case "log_then_diagnostic" -> {
    Fixture f=new Fixture();byte[] frame={0,0,0,5,0,1,(byte)0xf4,0x63,0x22,(byte)0xf1,(byte)0x90};
    f.message(join(log(0,"informational"),RelayCodec.tagged(3,new byte[0])));
    require(!f.done.isDone() && !f.relay.cancelled && f.car.bytes.size()==0);
    f=new Fixture();byte[] data=join(new byte[]{(byte)0x81,0,0,0,(byte)frame.length},frame);
    f.message(join(log(1,"informational"),data));
    require(!f.done.isDone() && Arrays.equals(frame,f.car.bytes.toByteArray()));
   }
   case "explicit_completion" -> {
    for(int status:new int[]{0,2,255}){
     Fixture f=new Fixture();f.message(new byte[]{(byte)0x83,(byte)status});
     require(f.done.isCompletedExceptionally() && f.relay.cancelled && f.car.bytes.size()==0);
    }
    Fixture f=new Fixture();f.message(log(4,"SSH has been enabled"));
    require(f.done.get().contains("log reports SSH enable") && f.relay.closed && !f.relay.cancelled);
    f=new Fixture();f.message(new byte[]{(byte)0x83,1});
    require(f.done.get().contains("confirmed") && f.relay.closed && !f.relay.cancelled);
   }
   case "malformed_log" -> {
    for(byte[] bytes:new byte[][]{{(byte)0x82,0,0,0,0,2,'a'},{(byte)0x82,0,0,1,0,1},{(byte)0x99}}){
     Fixture f=new Fixture();f.message(bytes);require(!f.done.isDone() && !f.relay.cancelled && f.car.bytes.size()==0);
    }
   }
   case "destructive_command" -> {
    Fixture f=new Fixture();byte[] frame={0,0,0,7,0,1,(byte)0xf4,0x63,0x31,1,(byte)0xfd,(byte)0xee,0x38};
    f.message(join(log(0,"continue"),join(new byte[]{(byte)0x81,0,0,0,(byte)frame.length},frame)));
    require(f.done.isCompletedExceptionally() && f.relay.cancelled && f.car.bytes.size()==0);
   }
   default -> throw new AssertionError();
  }
  System.out.println("PASS");
 }
}
'''


class UnlockSessionTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cache = ROOT / ".gradle-user/caches/modules-2/files-2.1"
        jars = []
        for pattern in ("com.squareup.okhttp3/okhttp/3.14.9/**/okhttp-3.14.9.jar", "com.squareup.okio/okio/1.17.2/**/okio-1.17.2.jar"):
            found = list(cache.glob(pattern))
            if not found:
                raise unittest.SkipTest("cached relay dependencies unavailable")
            jars.append(str(found[0]))
        cls.temp = tempfile.TemporaryDirectory(); cls.addClassCleanup(cls.temp.cleanup)
        directory = Path(cls.temp.name)
        cls.classpath = os.pathsep.join([str(directory), *jars])
        sources = []
        for name, body in (("Network", NETWORK), ("UnlockListenerDriver", DRIVER)):
            path = directory / (name + ".java"); path.write_text(body, encoding="utf-8"); sources.append(path)
        subprocess.run(["javac", "-encoding", "UTF-8", "-cp", cls.classpath, "-d", str(directory), *map(str, sources),
                        *map(str, (JAVA / (name + ".java") for name in ("Commands", "HsfzGuard", "RelayCodec", "UnlockSession")))],
                       check=True, capture_output=True, text=True)

    def invoke(self, scenario):
        result = subprocess.run(["java", "-cp", self.classpath, "dev.nbt.workbench.UnlockListenerDriver", scenario],
                                check=True, capture_output=True, text=True, timeout=10)
        self.assertEqual(result.stdout.strip(), "PASS")

    def test_all_log_kinds_are_informational_and_text_is_omitted(self): self.invoke("log_kinds")
    def test_only_diagnostic_events_reach_vehicle(self): self.invoke("log_then_diagnostic")
    def test_success_requires_explicit_status_one(self): self.invoke("explicit_completion")
    def test_malformed_logs_and_unknown_tags_still_stop_session(self): self.invoke("malformed_log")
    def test_destructive_commands_remain_blocked(self): self.invoke("destructive_command")
    def test_loopback_proxy_avoids_network_binding_and_other_routes_stay_bound(self): self.invoke("proxy_routing")


if __name__ == "__main__": unittest.main()
