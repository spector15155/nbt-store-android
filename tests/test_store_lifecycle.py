"""Real command/response handling and the single mutable manifest field."""
from pathlib import Path
import subprocess
import tempfile
import unittest

ROOT = Path(__file__).resolve().parents[1]
JAVA = ROOT/'app/src/main/java/dev/nbt/workbench'
DRIVER = r'''
package dev.nbt.workbench;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
public class LifecycleDriver {
 static final String OP="1".repeat(32),KIT="2".repeat(64);
 static int cases;
 static void ok(boolean condition){if(!condition)throw new AssertionError("case "+cases);cases++;}
 static String frame(String action,String status,String kit){return "NBTPM-STORE-LIFECYCLE-1\noperation="+OP+"\naction="+StoreLifecycle.command(action)+"\nkit="+kit+"\nstatus="+status+"\nfiles_removed="+(action.equals("remove")?9:0)+"\nautostart="+(action.equals("enable")?"on":"off")+"\nEND-NBTPM-STORE-LIFECYCLE\n";}
 static void rejected(String reply,String action){try{StoreLifecycle.parse(reply,action,OP,KIT);throw new AssertionError("invalid reply accepted");}catch(IOException expected){cases++;}}
 public static void main(String[] args)throws Exception{
  ok(StoreLifecycle.parse(frame("enable","complete",KIT),"enable",OP,KIT).summary().contains("enabled"));
  ok(StoreLifecycle.parse(frame("disable","already_disabled",KIT),"disable",OP,KIT).summary().contains("disabled"));
  ok(StoreLifecycle.parse(frame("remove","complete",StoreBaseline.HASHES.get("bootstrap.npm")),"remove",OP,KIT).summary().contains("removed"));
  for(var previous:java.util.List.of(StoreBaseline.RELEASE_0125,StoreBaseline.RELEASE_0126)){
   String installed=previous.get("bootstrap.npm");
   ok(StoreLifecycle.parse(frame("remove","complete",installed),"remove",OP,KIT).kit().equals(installed));
   rejected(frame("enable","complete",installed),"enable");
  }
  String valid=frame("remove","complete",KIT);
  String partial=frame("remove","removed_partial_kit",KIT).replace("files_removed=9","files_removed=7");
  ok(StoreLifecycle.parse(partial,"remove",OP,KIT).kit().equals(KIT));
  rejected(partial.replace("files_removed=7","files_removed=0"),"remove");
  rejected(partial.replace("files_removed=7","files_removed=9"),"remove");
  for(String bad:new String[]{valid.replace(OP,"3".repeat(32)),valid.replace(KIT,"4".repeat(64)),valid.replace("files_removed=9","files_removed=8"),valid.replace("autostart=off","autostart=on"),valid.replace("status=complete","status=already_enabled"),valid.replace("remove-store","enable-store-autostart"),valid+"trailing\n"})rejected(bad,"remove");
  rejected(frame("enable","complete",StoreBaseline.HASHES.get("bootstrap.npm")),"enable");
  for(String action:new String[]{"remove","disable"})ok(StoreLifecycle.parse(frame(action,"complete",StoreBaseline.RECENT.get("bootstrap.npm")),action,OP,KIT).status().equals("complete"));
  rejected(frame("enable","complete",StoreBaseline.RECENT.get("bootstrap.npm")),"enable");
  byte[] off="<plugin><autoStart>no</autoStart></plugin>".getBytes(StandardCharsets.UTF_8);
  byte[] on="<plugin><autoStart>yes</autoStart></plugin>".getBytes(StandardCharsets.UTF_8);
  ok(java.util.Arrays.equals(StoreManifest.canonical(on),off));ok(java.util.Arrays.equals(StoreManifest.canonical(off),off));
  for(String bad:new String[]{"<autoStart>true</autoStart>","<autoStart>yes</autoStart><autoStart>no</autoStart>","<plugin/>"}){
   try{StoreManifest.canonical(bad.getBytes(StandardCharsets.UTF_8));throw new AssertionError("invalid manifest accepted");}catch(IOException expected){cases++;}
  }
  SshClient ssh=new SshClient();ssh.reply=valid;
  TransportProbeBinary.Verified binary=new TransportProbeBinary.Verified(new byte[52],"5".repeat(64));
  ok(StoreLifecycle.execute(ssh,binary,"remove",OP,KIT,s->{},s->{}).status().equals("complete"));
  ok(ssh.uploaded==1&&ssh.executed==1&&ssh.cleaned==1);
  ssh=new SshClient();ssh.reply=valid;ssh.failure=true;
  try{StoreLifecycle.execute(ssh,binary,"remove",OP,KIT,s->{},s->{});throw new AssertionError("native error accepted");}catch(IOException expected){cases++;}
  ok(ssh.executed==1&&ssh.cleaned==1);
  ssh=new SshClient();ssh.reply=valid;ssh.changed=true;
  try{StoreLifecycle.execute(ssh,binary,"remove",OP,KIT,s->{},s->{});throw new AssertionError("changed SSH accepted");}catch(IOException expected){cases++;}
  ok(ssh.executed==1&&ssh.cleaned==0);
  ssh=new SshClient();ssh.reply="NBTPM-STORE-ARTIFACTS-1\noperation="+OP+"\nkit="+KIT+"\ntx=absent\nhistory=absent\nEND-NBTPM-STORE-ARTIFACTS\n";
  StoreOperationState receipt=new StoreOperationState(StoreOperationState.Phase.MAY_HAVE_RUN,OP,KIT,"hu|key");
  ok(StoreLifecycle.reviewArtifacts(ssh,binary,receipt,s->{}).output().contains("history=absent"));
  ok(ssh.uploaded==1&&ssh.executed==1&&ssh.cleaned==1);
  TransportRamTarget target=new TransportRamTarget(OP,false,"5".repeat(64),52);
  ok(target.runStoreLifecycle("remove-store",123).contains("remove-store "+OP+" 123"));
  try{target.runStoreLifecycle("remove-store; injected",123);throw new AssertionError("command injection");}catch(IllegalArgumentException expected){cases++;}
  System.out.println(cases+" lifecycle protocol/manifest cases passed");
 }
}
class SshClient {
 record Result(int exitCode,String output,String stderr){}
 String reply;boolean failure,changed;long generation;int uploaded,executed,cleaned;
 void requireWiredInstall(){}long generation(){return generation;}boolean isEthernetConnection(){return true;}
 void uploadTransportProbe(byte[] data,TransportRamTarget target){uploaded++;}
 Result execute(String command,Object input,int timeout){
  if(command.equals("NODE"))return new Result(0,"QNX\nhu-omap\n","");
  if(command.equals("HMI"))return new Result(0,"123 HmiMain3D\n","");
  if(command.contains("ram_phase=claim"))return new Result(0,"NBTPM-RAM-CLAIMED-1\n","");
  if(command.contains("ram_phase=cleanup")){cleaned++;return new Result(0,"NBTPM-RAM-CLEANED-1\n","");}
  if(command.contains("ram_phase=execute")){executed++;if(changed)generation++;return new Result(failure?36:0,reply,failure?"PM036: refusal":"");}
  throw new AssertionError(command);
 }
}
class BootstrapPreflight {static final String NODE_PROBE="NODE",ROOT_CHECK="";static String omapCommand(String node){return "/bin/sh -s";}}
class QnxReadCommands {enum Kind{HMI_PROCESS}static boolean throughOmap(String route){return false;}static String command(boolean remote,Kind kind,int index){return "HMI";}}
class StoreInstaller {static int pid(String text){return 123;}static String nativeFailure(String error,String fallback){return error.isEmpty()?fallback:error;}}
class TransportProbeBinary {record Verified(byte[] bytes,String sha256){}}
class ManagerSetup {static String newOperation(){return "6".repeat(32);}}
'''


class StoreLifecycleTests(unittest.TestCase):
    def test_bounded_execution_reply_identity_and_manifest_field(self):
        with tempfile.TemporaryDirectory(prefix='nbt-lifecycle-') as directory:
            source = Path(directory)/'LifecycleDriver.java'
            source.write_text(DRIVER, encoding='utf-8')
            names = ('StoreLifecycle', 'StoreManifest', 'StoreBaseline', 'TransportRamTarget', 'StoreOperationState')
            subprocess.run(['javac', '--release', '17', '-d', directory, str(source),
                            *[str(JAVA/(name+'.java')) for name in names]], check=True, timeout=30)
            subprocess.run(['java', '-cp', directory, 'dev.nbt.workbench.LifecycleDriver'], check=True, timeout=10)


if __name__ == '__main__':
    unittest.main()
