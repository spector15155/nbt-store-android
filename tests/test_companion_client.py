"""Exercise the production phone wire client: resume, multiline outcomes and lost commit replies."""
from pathlib import Path
import subprocess,tempfile,unittest
ROOT=Path(__file__).resolve().parents[1];JAVA=ROOT/'app/src/main/java/dev/nbt/workbench'
DRIVER=r'''
package dev.nbt.workbench;
import java.io.*;import java.nio.file.*;import java.util.*;
public class CompanionClientHostTest {
 static final String SESSION="b".repeat(32),DIGEST="f".repeat(64);
 static class Transport implements AutoCloseable {boolean closed;public void close(){closed=true;}}
 static byte[] response(int type,int id,long code,String message,byte[] data)throws Exception{
  var fields=new ByteArrayOutputStream();var out=new DataOutputStream(fields);out.writeInt((int)code);text(out,message);out.write(data);
  var wire=new ByteArrayOutputStream();CompanionProtocol.write(wire,new CompanionProtocol.Frame(type,code==0?1:3,id,fields.toByteArray()));return wire.toByteArray();
 }
 static void text(DataOutputStream out,String value)throws Exception{byte[] b=value.getBytes("US-ASCII");out.writeInt(b.length);out.write(b);}
 static byte[] result(String value)throws Exception{var bytes=new ByteArrayOutputStream();text(new DataOutputStream(bytes),value);return bytes.toByteArray();}
 static void check(boolean ok){if(!ok)throw new AssertionError();}
 interface Checked {void run()throws Exception;}
 static void refuses(Checked action)throws Exception{try{action.run();throw new AssertionError("Accepted");}catch(IOException expected){}}
 public static void main(String[] args)throws Exception{
  for(boolean core:List.of(false,true)){
   var replies=new ByteArrayOutputStream();
   var state=new CompanionProtocol.Fields().text(SESSION).text(DIGEST).number(30).text("").number(1).number(2).number(0);
   replies.write(response(1,1,0,"OK PING",state.data()));
   replies.write(response(CompanionProtocol.PING,2,core?0:1,core?"OK":"unsupported",core?result("core/1 plugin-control/1"):new byte[0]));
   replies.write(response(CompanionProtocol.APPLY,3,0,"OK",result("stopped")));
   var sent=new ByteArrayOutputStream();
   var client=new CompanionClient(new ByteArrayInputStream(replies.toByteArray()),sent,new Transport(),SESSION);
   client.status();
   check(client.applyAction(DIGEST,"stop",new CompanionClient.Plugin("NpmDemo","1",1,0,0,0)).equals("stopped"));
   var frames=new ByteArrayInputStream(sent.toByteArray());
   CompanionProtocol.read(frames);CompanionProtocol.read(frames);
   var fields=new CompanionProtocol.Reader(CompanionProtocol.read(frames).data());
   fields.text(32);check(fields.text(64).equals(core?"":DIGEST) && frames.available()==0);
  }
  var offer=new CompanionClient.Offer("a".repeat(32),DIGEST,6,"store","NpmManager","0.1.4-dev");
  for(boolean modern:List.of(false,true)){
   var status=new CompanionProtocol.Fields().text(SESSION).text(DIGEST).number(30).text("").number(1).number(0).number(1);
   var stream=new ByteArrayOutputStream();
   stream.write(response(1,1,0,modern?"OK PING":"OK",status.data()));
   if(modern)stream.write(response(13,2,0,"OK",new byte[0]));
   var writes=new ByteArrayOutputStream();
   var link=new CompanionClient(new ByteArrayInputStream(stream.toByteArray()),writes,new Transport(),SESSION);
   link.status();link.ping();
   var frames=new ByteArrayInputStream(writes.toByteArray());
   check(CompanionProtocol.read(frames).type()==1);
   if(modern){var ping=CompanionProtocol.read(frames);check(ping.type()==13 && ping.data().length==0);}
   check(frames.available()==0);
  }
  // The HU has accepted the first half of the file. Only the remaining bytes are sent.
  var replies=new ByteArrayOutputStream();replies.write(response(3,1,0,"OK",new byte[]{0,0,0,3}));replies.write(response(4,2,0,"OK",new byte[]{0,0,0,6}));replies.write(response(5,3,0,"OK",new byte[0]));replies.write(response(6,4,0,"OK",result("complete\nAcknowledged\n")));
  var sent=new ByteArrayOutputStream();var transport=new Transport();var client=new CompanionClient(new ByteArrayInputStream(replies.toByteArray()),sent,transport,SESSION);
  Path file=Files.createTempFile("companion", ".zip");try{Files.writeString(file,"abcdef");List<Integer> progress=new ArrayList<>();client.transfer(offer,file.toFile(),progress::add);check(progress.equals(List.of(3,6)));check(client.commit(offer).equals("complete\nAcknowledged\n"));}finally{Files.delete(file);}
  var requests=new ByteArrayInputStream(sent.toByteArray());check(CompanionProtocol.read(requests).type()==3);var chunk=CompanionProtocol.read(requests);check(chunk.type()==4);var fields=new CompanionProtocol.Reader(chunk.data());fields.text(32);fields.text(64);fields.number();fields.text(8);fields.text(40);fields.text(40);check(fields.number()==3 && Arrays.equals(fields.bytes(32768),"def".getBytes()));fields.end();check(CompanionProtocol.read(requests).type()==5 && CompanionProtocol.read(requests).type()==6 && requests.available()==0);
  // A missing commit reply closes transport and never emits another commit.
  sent=new ByteArrayOutputStream();transport=new Transport();client=new CompanionClient(new ByteArrayInputStream(new byte[0]),sent,transport,SESSION);final var disconnected=client;refuses(()->disconnected.commit(offer));check(transport.closed);int bytes=sent.size();refuses(()->disconnected.commit(offer));check(sent.size()==bytes);
  // Querying an unknown outcome is a separate operation; newline is valid only in result text.
  client=new CompanionClient(new ByteArrayInputStream(response(7,1,0,"OK",result("unknown\nCommit intent exists\n"))),new ByteArrayOutputStream(),new Transport(),SESSION);check(client.operation(offer).startsWith("unknown\n"));
  byte[] wrong=response(1,2,0,"OK",new byte[0]);transport=new Transport();client=new CompanionClient(new ByteArrayInputStream(wrong),new ByteArrayOutputStream(),transport,SESSION);final var uncorrelated=client;refuses(()->uncorrelated.status());check(transport.closed);
  var data=new ByteArrayOutputStream();text(new DataOutputStream(data),"identity\nwrong");final byte[] invalid=data.toByteArray();refuses(()->new CompanionProtocol.Reader(invalid).text(100));
  byte[] oversized="NBTPMB01\0\1\0\1\0\0\0\1\177\0\0\0".getBytes("ISO-8859-1");refuses(()->CompanionProtocol.read(new ByteArrayInputStream(oversized)));
  String op="c".repeat(32);
  String inventory="NBTPM-UI-CATALOG-2\n1 "+op+" 1 1\n0 NpmVehicleMonitor 1 0 5 0.2.0\nEND-NBTPM-UI-CATALOG\n";
  var wired=CompanionClient.wiredInventory(inventory,op);
  check(wired.omitted()==1 && wired.plugins().get(0).kind()==4 && wired.plugins().get(0).enabled()==1);
  refuses(()->CompanionClient.wiredInventory(inventory,"d".repeat(32)));
  refuses(()->CompanionClient.wiredInventory(inventory.replace("NpmVehicleMonitor","NpmManager"),op));
  check(CompanionReceiptState.serialConflict("unknown\nInstaller error: BT011: serialServices conflict: AndroidAuto\n"));
  check(CompanionReceiptState.serialConflict("HU: BT011: serialServices conflict: AndroidAuto (owner: com.example.other) (1)"));
  check(!CompanionReceiptState.serialConflict("unknown\nCommit intent exists; never resend automatically\n"));
  check(!CompanionReceiptState.serialConflict("unknown\nInstaller error: BT011: Cannot publish member\n"));
  check(CompanionReceiptState.storeDidNotStart("unknown\nInstaller error: PM003: Unsafe path component\n"));
  check(CompanionReceiptState.storeDidNotStart("not_started\nBT009: Cannot reserve private installer RAM\n"));
  check(!CompanionReceiptState.storeDidNotStart("unknown\nInstaller error: PM003: Symlink rejected\n"));
  check(!CompanionReceiptState.storeDidNotStart("unknown\nCommit intent exists; never resend automatically\n"));
  for(String phase:List.of("COMMIT_SENT","UNKNOWN","CORRUPT"))for(String state:List.of("verified\n","receiving\n","unknown\n","failed\n","complete forged\n"))check(CompanionReceiptState.afterQuery(phase,state).equals("COMMIT_SENT"));
  check(CompanionReceiptState.afterQuery("COMMIT_SENT","complete\nAcknowledged\n").equals("COMPLETE"));
  check(CompanionReceiptState.afterQuery("TRANSFER_INTENT","verified\n").equals("TRANSFERRED"));
  check(CompanionReceiptState.afterQuery("QUERY_FAILED","receiving\n").equals("RECEIVING"));
  check(CompanionReceiptState.afterQuery("TRANSFERRED","failed\n").equals("COMMIT_SENT"));
  System.out.println("Phone companion protocol tests passed");
 }
}
'''
class CompanionClientTests(unittest.TestCase):
 def test_transfer_resume_reply_validation_and_no_commit_replay(self):
  with tempfile.TemporaryDirectory() as temp:
   folder=Path(temp);driver=folder/'CompanionClientHostTest.java';driver.write_text(DRIVER,encoding='utf-8')
   subprocess.run(['javac','--release','17','-d',str(folder),str(JAVA/'CompanionProtocol.java'),str(JAVA/'CompanionClient.java'),str(JAVA/'CompanionReceiptState.java'),str(driver)],check=True)
   subprocess.run(['java','-cp',str(folder),'dev.nbt.workbench.CompanionClientHostTest'],check=True,timeout=15)
if __name__=='__main__':unittest.main()
