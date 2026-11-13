"""Offline survey boundaries, private evidence persistence and exact HU network reads."""
import subprocess
from pathlib import Path
import tempfile
import unittest

ROOT = Path(__file__).resolve().parents[1]
JAVA = ROOT / "app/src/main/java/dev/nbt/workbench"
SSH = r'''
package dev.nbt.workbench;
final class SshClient {
 record Result(int exitCode,String output,String stderr){}
 long generation=1;int reads;boolean loseSession;
 long generation(){return generation;}
 boolean isConnected(){return true;}
 String verifiedEndpoint(){return "10.89.71.164:22";}
 String verifiedFingerprint(){return "SHA256:public-test-key";}
 Result execute(String command,byte[] input,int timeout){
  if(input!=null)throw new AssertionError("No script upload allowed");
  if(BootstrapPreflight.NODE_PROBE.equals(command))return new Result(0,"QNX\nhu-jacinto\n","");
  if(!QnxReadCommands.allowed(command,false) || QnxReadCommands.allowed(command,true))throw new AssertionError("Non-diagnostic request");
  if(timeout<1 || timeout>4000)throw new AssertionError("Unbounded command");
  reads++;if(loseSession && reads==2)generation++;
  if(command.contains("pfctl -sr"))return new Result(127,"","pfctl: unavailable");
  return new Result(0,"synthetic read-only network data","");
 }
}
'''
DRIVER = r'''
package dev.nbt.workbench;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

public final class WirelessDriver {
 static void require(boolean value){if(!value)throw new AssertionError();}
 static String text(WirelessEvidence evidence){return new String(evidence.bytes(),StandardCharsets.UTF_8);}
 public static void main(String[] args)throws Exception{
  switch(args[0]){
   case "scope" -> {
    var links=List.of(new WifiHostPolicy.Link("172.16.224.121",24));
    var values=WifiHostPolicy.surveyCandidates(links,List.of("172.16.224.2","8.8.8.8","172.16.223.1"));
    require(values.size()==253 && values.get(0).equals("172.16.224.1") && values.contains("172.16.224.164"));
    for(String value:values)require(WifiHostPolicy.allowed(value,links));
    require(!values.contains("172.16.224.0") && !values.contains("172.16.224.255") && !values.contains("172.16.224.121"));
    var wide=List.of(new WifiHostPolicy.Link("10.1.2.3",8),new WifiHostPolicy.Link("192.168.1.5",24));
    require(WifiHostPolicy.surveyCandidates(wide,List.of()).size()<=256);
    require(!WifiHostPolicy.surveyCandidates(wide,List.of()).contains("10.2.1.1"));
    require(WifiHostPolicy.surveyCandidates(List.of(new WifiHostPolicy.Link("8.8.8.8",24)),List.of()).isEmpty());
    require(WifiHostPolicy.surveyCandidates(List.of(new WifiHostPolicy.Link("10.1.2.3",0)),List.of()).isEmpty());
   }
   case "persistence" -> {
    File directory=new File(args[1]);WirelessEvidence evidence=new WirelessEvidence(directory,"test");
    require(!evidence.ready());evidence.add("hu.entry","KEEP HU NODE");
    for(int i=0;i<4;i++)evidence.add("phone.0","phone capture "+i);
    String result=text(new WirelessEvidence(directory,"reopened"));
    require(result.contains("KEEP HU NODE") && result.contains("phone capture 3") && result.contains("phone capture 1") && !result.contains("phone capture 0"));
    evidence.add("hu.omap","x".repeat(WirelessEvidence.MAX_SECTION+100));
    require(text(evidence).contains("[output truncated]") && evidence.bytes().length<WirelessEvidence.MAX_EXPORT);
    try{evidence.add("arbitrary", "bad");throw new AssertionError();}catch(IllegalArgumentException expected){}
   }
   case "privacy" -> {
    File directory=new File(args[1]);SessionLog log=new SessionLog();log.hideSecret("my-private-password");
    String input="inet 172.16.224.1\nssid car-secret\nnwkey hidden-key\nMAC=001122334455\nVIN=WBA12345678901234\npassword=my-private-password\n";
    String cleaned=log.redact(input);WirelessEvidence evidence=new WirelessEvidence(directory,"test");evidence.add("phone.0",cleaned);
    String result=text(new WirelessEvidence(directory,"test"));
    for(String secret:List.of("car-secret","hidden-key","001122334455","WBA12345678901234","my-private-password"))require(!result.contains(secret));
    require(result.contains("172.16.224.1"));
   }
   case "corrupt" -> {
    File directory=new File(args[1]);Files.writeString(new File(directory,"wireless-evidence.properties").toPath(),"phone.0=\\uZZZZ");
    WirelessEvidence evidence=new WirelessEvidence(directory,"test");require(!evidence.ready() && text(evidence).contains("previous snapshots unavailable"));
   }
   case "hu_reads" -> {
    SshClient ssh=new SshClient();Map<String,String> snapshots=new LinkedHashMap<>();
    HuNetworkCollector.collect(ssh,"test",()->true,message->{},snapshots::put);
    require(ssh.reads==18 && snapshots.size()==2 && snapshots.get("hu.entry").contains("Exit: 127") && snapshots.get("hu.omap").contains("hu-omap via hu-jacinto"));
    require(snapshots.get("hu.entry").contains("pfctl: unavailable"));
   }
   case "session_loss" -> {
    SshClient ssh=new SshClient();ssh.loseSession=true;Map<String,String> snapshots=new LinkedHashMap<>();
    HuNetworkCollector.collect(ssh,"test",()->true,message->{},snapshots::put);
    require(ssh.reads==2 && snapshots.get("hu.entry").contains("Collection incomplete") && snapshots.get("hu.omap").contains("Not collected"));
   }
   case "allowlist" -> {
    for(boolean remote:new boolean[]{false,true})for(int i=0;i<QnxReadCommands.NETWORK_NAMES.length;i++){
     String command=QnxReadCommands.command(remote,QnxReadCommands.Kind.NETWORK,i);
     require(QnxReadCommands.allowed(command,false));ReadOnlySshPolicy.check(command,null);
     String entry=QnxReadCommands.entryNetworkCommand(i);ReadOnlySshPolicy.check(entry,null);
     for(String modified:List.of(command+"; reboot",entry.replace("pfctl -sr","pfctl -d")+" ")){
      try{ReadOnlySshPolicy.check(modified,null);throw new AssertionError("Modified read allowed");}catch(IOException expected){}
     }
     try{ReadOnlySshPolicy.check(entry,new byte[]{1});throw new AssertionError("Input allowed");}catch(IOException expected){}
    }
    for(String command:List.of("pfctl -d","pfctl -e","ifconfig wlan0 down","sysctl net.inet.ip.forwarding=1"))require(!QnxReadCommands.allowed(command,false));
   }
   default -> throw new AssertionError();
  }
  System.out.println("PASS");
 }
}
'''


class WirelessDiagnosticsTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.classes = tempfile.TemporaryDirectory(); cls.addClassCleanup(cls.classes.cleanup)
        directory = Path(cls.classes.name)
        sources = []
        for name, body in (("SshClient", SSH), ("WirelessDriver", DRIVER)):
            path = directory / (name + ".java"); path.write_text(body, encoding="utf-8"); sources.append(path)
        subprocess.run(["javac", "-encoding", "UTF-8", "-d", str(directory), *map(str, sources),
                        *map(str, (JAVA / (name + ".java") for name in ("WifiHostPolicy", "WirelessEvidence", "HuNetworkCollector", "QnxReadCommands", "BootstrapPreflight", "SessionLog", "ReadOnlySshPolicy", "Commands")))],
                       check=True, capture_output=True, text=True)

    def invoke(self, scenario):
        with tempfile.TemporaryDirectory() as directory:
            result = subprocess.run(["java", "-cp", self.classes.name, "dev.nbt.workbench.WirelessDriver", scenario, directory],
                                    check=True, capture_output=True, text=True, timeout=10)
            self.assertEqual(result.stdout.strip(), "PASS")

    def test_survey_scope_excludes_phone_offlink_public_and_broadcast(self): self.invoke("scope")
    def test_snapshots_survive_restart_rotate_and_remain_bounded(self): self.invoke("persistence")
    def test_export_and_persistence_omit_recognized_secrets(self): self.invoke("privacy")
    def test_corrupt_private_file_is_reported_without_crashing(self): self.invoke("corrupt")
    def test_both_nodes_collected_and_missing_tools_are_preserved(self): self.invoke("hu_reads")
    def test_session_change_stops_further_remote_queries(self): self.invoke("session_loss")
    def test_network_reads_are_exact_and_mutations_are_refused(self): self.invoke("allowlist")


if __name__ == "__main__": unittest.main()
