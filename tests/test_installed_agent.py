"""Real Bluetooth framing/client plus installed-agent ENET reply and command handling."""
from pathlib import Path
import subprocess, tempfile, unittest
ROOT=Path(__file__).resolve().parents[1]
JAVA=ROOT/'app/src/main/java/dev/nbt/workbench'
DRIVER=r'''
package dev.nbt.workbench;
import java.io.*;
public class InstalledAgentDriver {
 static int checks;
 static void ok(boolean value){if(!value)throw new AssertionError("check "+checks);checks++;}
 static byte[] reply(int type,int id,CompanionProtocol.Fields fields)throws Exception{
  ByteArrayOutputStream out=new ByteArrayOutputStream();CompanionProtocol.write(out,new CompanionProtocol.Frame(type,1,id,fields.data()));return out.toByteArray();
 }
 static CompanionProtocol.Fields fields()throws Exception{return new CompanionProtocol.Fields().number(0).text("OK");}
 static String state(boolean installed,boolean auto){return "NBTPM-BT-MANAGE-1\ninstalled="+(installed?1:0)+"\nautostart="+(auto?1:0)+"\nEND-NBTPM-BT-MANAGE\n";}
 public static void main(String[] args)throws Exception{
  ByteArrayOutputStream replies=new ByteArrayOutputStream();
  replies.write(reply(11,1,fields().bytes("stock SSH started\nno relay".getBytes())));
  replies.write(reply(12,2,fields().number(1).number(1).text("enabled")));
  replies.write(reply(12,3,fields().number(1).number(0).text("disabled")));
  replies.write(reply(12,4,fields().number(0).number(0).text("removed")));
  ByteArrayOutputStream sent=new ByteArrayOutputStream();boolean[] closed={false};
  CompanionClient client=new CompanionClient(new ByteArrayInputStream(replies.toByteArray()),sent,()->closed[0]=true,"a".repeat(32));
  ok(client.startSsh().contains("no relay"));ok(client.manageAgent("enable").autostart());ok(!client.manageAgent("disable").autostart());ok(!client.manageAgent("remove").installed());
  ByteArrayInputStream wire=new ByteArrayInputStream(sent.toByteArray());CompanionProtocol.Frame ssh=CompanionProtocol.read(wire);ok(ssh.type()==11&&ssh.data().length==0);
  for(String action:new String[]{"enable","disable","remove"}){CompanionProtocol.Frame f=CompanionProtocol.read(wire);ok(f.type()==12);CompanionProtocol.Reader r=new CompanionProtocol.Reader(f.data());ok(r.text(8).equals(action));r.end();}
  int before=sent.size();try{client.manageAgent("shell");throw new AssertionError("unknown command sent");}catch(IllegalArgumentException expected){checks++;}ok(sent.size()==before&&!closed[0]);
  ok(InstalledAgentControl.parse(state(true,true),"enable").autostart());ok(!InstalledAgentControl.parse(state(false,false),"remove").installed());
  for(String invalid:new String[]{state(false,true),state(true,false),state(true,true)+"extra\n"}){try{InstalledAgentControl.parse(invalid,"enable");throw new AssertionError("bad result accepted");}catch(IOException expected){checks++;}}
  SshClient enet=new SshClient();enet.reply=state(true,true);ok(InstalledAgentControl.execute(enet,"enable").autostart());ok(enet.sent.contains("control enable")&&!enet.sent.contains("http"));
  enet=new SshClient();enet.reply=state(false,false);enet.changed=true;try{InstalledAgentControl.execute(enet,"remove");throw new AssertionError("changed ENET accepted");}catch(IOException expected){checks++;}
  String command=CompanionRamTarget.installedControl(true,"remove");ok(command.startsWith("on -f /net/hu-omap"));ok(command.contains("/fs/sda1/opt/nbtpm-bt/agent"));
  try{CompanionRamTarget.installedControl(false,"remove; injected");throw new AssertionError("arbitrary shell accepted");}catch(IllegalArgumentException expected){checks++;}
  System.out.println(checks+" installed agent / SSH protocol checks passed");
 }
}
class SshClient {
 interface CompanionTransfer {String upload();String readback();}
 record Result(int exitCode,String output,String stderr){}
 String reply,sent;long generation;boolean changed;
 void requireWiredInstall(){}long generation(){return generation;}boolean isEthernetConnection(){return true;}
 Result execute(String command,Object input,int timeout){if(command.equals("NODE"))return new Result(0,"QNX\nhu-omap\n","");sent=command;if(changed)generation++;return new Result(0,reply,"");}
}
class BootstrapPreflight {static final String ROOT_CHECK="",NODE_PROBE="NODE";static String omapCommand(String output){return "direct";}}
class QnxReadCommands {static boolean throughOmap(String route){return false;}}
class CompanionAgentAsset {static final int MAX_SIZE=8*1024*1024;}
'''
class InstalledAgentTests(unittest.TestCase):
 def test_bluetooth_commands_and_native_lifecycle_results(self):
    with tempfile.TemporaryDirectory() as temp:
        folder=Path(temp);source=folder/'InstalledAgentDriver.java';source.write_text(DRIVER)
        subprocess.run(['javac','--release','17','-d',temp,str(source),*[str(JAVA/(name+'.java')) for name in ('CompanionClient','CompanionProtocol','CompanionRamTarget','InstalledAgentControl')]],check=True,timeout=30)
        subprocess.run(['java','-cp',temp,'dev.nbt.workbench.InstalledAgentDriver'],check=True,timeout=10)
if __name__=='__main__':unittest.main()
