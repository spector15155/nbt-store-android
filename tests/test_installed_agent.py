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
  String request="a".repeat(32);
  ok(CompanionRamTarget.pluginCommand(true,request,"inventory","",0,"").contains("phone-inventory "+request));
  ok(CompanionRamTarget.pluginCommand(false,request,"start","NpmVehicleMonitor",0,"0.2.0").contains("phone-plugin start"));
  for(String id:java.util.List.of("NpmManager","NpmBad/Path","NpmBad;echo")){
    try{CompanionRamTarget.pluginCommand(false,request,"start",id,0,"0.1.2");throw new AssertionError();}
    catch(IllegalArgumentException expected){}
  }
  String command=CompanionRamTarget.installedControl(true,"remove");ok(command.startsWith("on -f /net/hu-omap"));ok(command.contains("/fs/sda1/opt/nbtpm-bt/agent"));
  for(boolean remote:new boolean[]{false,true}){
    String removal=CompanionRamTarget.installedControl(remote,"remove");
    ok(!removal.contains("printf") && removal.contains("echo NBTPM-BT-MANAGE-1; echo installed=0; echo autostart=0; echo END-NBTPM-BT-MANAGE; exit 0"));
    ok(!CompanionRamTarget.installedControl(remote,"enable").contains("echo installed=0"));
  }
  try{CompanionRamTarget.installedControl(false,"remove; injected");throw new AssertionError("arbitrary shell accepted");}catch(IllegalArgumentException expected){checks++;}
  SshClient launch=new SshClient();
  String session="a".repeat(32);
  launch.reply="NBTPM-BT-START-1\n"+session+"\n123\n0\nEND-NBTPM-BT-START\n";
  launch.lease="NBTPM-BT-LEASE-1\n"+session+"\n123\n0\nwaiting\nReady\n";
  InstalledAgentControl.start(launch,session);
  ok(launch.starts==1 && launch.sent.contains("-status"));
  try{InstalledAgentControl.start(launch,"b".repeat(32));throw new AssertionError("Wrong enrollment");}
  catch(IOException expected){checks++;}
  launch.lease=launch.lease.replace("waiting","failed");
  try{InstalledAgentControl.start(launch,session);throw new AssertionError("Failed process");}
  catch(IOException expected){checks++;}
  ok(HuOverview.compare("0.2.15-dev","0.2.9-dev")==HuOverview.Version.NEWER);
  ok(HuOverview.compare("0.2.15","0.2.15-dev")==HuOverview.Version.NEWER);
  ok(HuOverview.compare("0.2.9-dev","0.2.15-dev")==HuOverview.Version.OLDER);
  ok(HuOverview.compare("Unreported","0.2.15-dev")==HuOverview.Version.UNKNOWN);
  ok(HuOverview.compare("Absent","0.2.15-dev")==HuOverview.Version.ABSENT);
  ok(HuOverview.compare("0.2.15-dev","0.2.15-dev")==HuOverview.Version.CURRENT);
  System.out.println(checks+" installed agent / SSH protocol checks passed");
 }
}
class SshClient {
 interface CompanionTransfer {String upload();String readback();}
 record Result(int exitCode,String output,String stderr){}
 String reply,sent,lease;int starts;long generation;boolean changed;
 void requireWiredInstall(){}long generation(){return generation;}boolean isEthernetConnection(){return true;}
 Result execute(String command,Object input,int timeout){if(command.equals("NODE"))return new Result(0,"QNX\nhu-omap\n","");sent=command;if(command.contains("start-installed"))starts++;if(command.contains("-status"))return new Result(0,lease,"");if(changed)generation++;return new Result(0,reply,"");}
}
class BootstrapPreflight {static final String ROOT_CHECK="",NODE_PROBE="NODE";static String omapCommand(String output){return "direct";}}
class QnxReadCommands {static boolean throughOmap(String route){return false;}}
class CompanionAgentAsset {static final int MAX_SIZE=8*1024*1024;}
'''
class InstalledAgentTests(unittest.TestCase):
 def test_bluetooth_commands_and_native_lifecycle_results(self):
    with tempfile.TemporaryDirectory() as temp:
        folder=Path(temp);source=folder/'InstalledAgentDriver.java';source.write_text(DRIVER)
        subprocess.run(['javac','--release','17','-d',temp,str(source),*[str(JAVA/(name+'.java')) for name in ('CompanionClient','CompanionProtocol','CompanionRamTarget','InstalledAgentControl','HuOverview','StoreBaseline')]],check=True,timeout=30)
        subprocess.run(['java','-cp',temp,'dev.nbt.workbench.InstalledAgentDriver'],check=True,timeout=10)
if __name__=='__main__':unittest.main()
