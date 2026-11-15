"""ENET-only transport, bounded HU reachability and private report checks. No car traffic."""
import os
from pathlib import Path
import subprocess
import tempfile
import unittest
from test_enet_activation_discovery import STUBS as DISCOVERY_STUBS

ROOT = Path(__file__).resolve().parents[1]
JAVA = ROOT / "app/src/main/java/dev/nbt/workbench"
STUBS = {**DISCOVERY_STUBS,
"NetworkCapabilities": r'''package android.net;
public class NetworkCapabilities {
 public static final int TRANSPORT_ETHERNET=3,TRANSPORT_VPN=4,TRANSPORT_WIFI=1;
 public final java.util.Set<Integer> transports=new java.util.HashSet<>();
 public NetworkCapabilities(int... items){for(int item:items)transports.add(item);}
 public boolean hasTransport(int item){return transports.contains(item);}
}''',
"LinkProperties": r'''package android.net;
public record LinkProperties(java.util.List<LinkAddress> links,java.util.List<RouteInfo> routes){
 public java.util.List<LinkAddress> getLinkAddresses(){return links;}
 public java.util.List<RouteInfo> getRoutes(){return routes;}
 public String getInterfaceName(){return "eth0";}
}''',
"ConnectivityManager": r'''package android.net;
public class ConnectivityManager {
 public Network[] networks=new Network[0];
 public final java.util.Map<Network,NetworkCapabilities> caps=new java.util.HashMap<>();
 public final java.util.Map<Network,LinkProperties> links=new java.util.HashMap<>();
 public Network[] getAllNetworks(){return networks;}
 public NetworkCapabilities getNetworkCapabilities(Network network){return caps.get(network);}
 public LinkProperties getLinkProperties(Network network){return links.get(network);}
}''',
"ReportTestSession": r'''package com.jcraft.jsch;
public final class ReportTestSession extends Session {
 public ReportTestSession()throws JSchException{super(new JSch(),"root","fixture",22);}
 @Override public boolean isConnected(){return true;}
 @Override public Channel openChannel(String kind){throw new AssertionError("No channel may be opened in these tests");}
 @Override public void disconnect(){}
}'''}
DRIVER = r'''
package dev.nbt.workbench;
import android.net.*;
import java.io.*;
import java.util.*;
import java.lang.reflect.*;
import java.nio.charset.StandardCharsets;
import com.jcraft.jsch.ReportTestSession;

public final class EnetStatusDriver {
 static void require(boolean value){if(!value)throw new AssertionError();}
 interface Checked {void run()throws Exception;}
 static void denied(Checked action)throws Exception{try{action.run();throw new AssertionError("Expected rejection");}catch(IOException expected){}}
 static void field(Object object,String name,Object value)throws Exception{Field member=object.getClass().getDeclaredField(name);member.setAccessible(true);member.set(object,value);}
 static ConnectivityManager manager(Network network,int... transports)throws Exception{
  ConnectivityManager cm=new ConnectivityManager();cm.networks=new Network[]{network};cm.caps.put(network,new NetworkCapabilities(transports));
  cm.links.put(network,new LinkProperties(List.of(new LinkAddress("10.89.71.121",24)),List.of()));return cm;
 }
 static byte[] frame(int control,int... body)throws Exception{
  ByteArrayOutputStream bytes=new ByteArrayOutputStream();DataOutputStream out=new DataOutputStream(bytes);out.writeInt(body.length);out.writeShort(control);
  for(int value:body)out.writeByte(value);return bytes.toByteArray();
 }
 static byte[] join(byte[] a,byte[] b){byte[] out=Arrays.copyOf(a,a.length+b.length);System.arraycopy(b,0,out,a.length,b.length);return out;}
 static byte[] positive()throws Exception{
  int[] body=new int[22];body[0]=0x63;body[1]=0xf4;body[2]=0x62;body[3]=0xf1;body[4]=0x90;
  byte[] vin="WBA12345678901234".getBytes(StandardCharsets.US_ASCII);for(int i=0;i<vin.length;i++)body[5+i]=vin[i];return frame(1,body);
 }
 static HuReachability.Reply reply(byte[] bytes)throws Exception{return HuReachability.read(new ByteArrayInputStream(bytes),System.nanoTime()+1_000_000_000L);}
 public static void main(String[] args)throws Exception{
  switch(args[0]){
   case "selection" -> {
    Network network=new Network();ConnectivityManager cm=manager(network,3);require(EthernetAccess.select(cm)==network);EthernetAccess.require(cm,network);
    cm.caps.put(network,new NetworkCapabilities(1));denied(()->EthernetAccess.select(cm));
    cm.caps.put(network,new NetworkCapabilities(3,4));denied(()->EthernetAccess.select(cm));
    cm.caps.put(network,new NetworkCapabilities(3));cm.links.put(network,new LinkProperties(List.of(),List.of()));denied(()->EthernetAccess.require(cm,network));
    cm.links.put(network,new LinkProperties(List.of(new LinkAddress("10.89.71.121",24)),List.of()));
    Network extra=new Network();cm.networks=new Network[]{network,extra};cm.caps.put(extra,new NetworkCapabilities(3));denied(()->EthernetAccess.select(cm));
   }
   case "ssh_transport" -> {
    Network network=new Network();ConnectivityManager cm=manager(network,1);SshClient ssh=new SshClient();
    denied(()->ssh.connect(cm,network,"10.89.71.164",22,"root","not-a-real-password",SshHostTrust.from("10.89.71.164:22","",Map.of()),true));
    denied(ssh::requireWiredInstall);field(ssh,"session",new ReportTestSession());
    denied(()->ssh.execute(Commands.INVENTORY,null,100));
    cm.caps.put(network,new NetworkCapabilities(3));field(ssh,"ethernetConnection",true);field(ssh,"ethernetManager",cm);field(ssh,"ethernetNetwork",network);
    ssh.requireWiredInstall();cm.caps.put(network,new NetworkCapabilities(1));
    denied(()->ssh.execute(Commands.INVENTORY,null,100));denied(()->ssh.uploadRam(null,"", "",1));
    ssh.close();require(!ssh.isEthernetConnection());
   }
   case "positive" -> {
    require(new HsfzGuard().accept(HuReachability.REQUEST).size()==1);
    require(Arrays.equals(HuReachability.REQUEST,new byte[]{0,0,0,5,0,1,(byte)0xf4,0x63,0x22,(byte)0xf1,(byte)0x90}));
    var result=reply(join(frame(2,0xf4,0x63,0x22,0xf1,0x90),positive()));
    require(result.visible() && !result.detail().contains("WBA"));
   }
   case "negative" -> {
    require(reply(join(frame(1,0x63,0xf4,0x7f,0x22,0x78),positive())).visible());
    var refused=reply(frame(1,0x63,0xf4,0x7f,0x22,0x31));require(refused.visible() && refused.detail().contains("0x31"));
    require(!reply(frame(0x43)).visible());require(!reply(frame(0x45)).visible());
   }
   case "unrelated" -> {
    byte[] wrong=new byte[0];for(int i=0;i<32;i++)wrong=join(wrong,frame(1,0x62,0xf4,0x62,0xf1,0x90));
    require(!reply(wrong).visible());
    denied(()->reply(new byte[]{0,1,0,1,0,1}));denied(()->reply(frame(1,0x63,0xf4,0x62,0xf1,0x90)));
    denied(()->HuReachability.read(new InputStream(){public int read(){throw new AssertionError("Expired read attempted");}},System.nanoTime()-1));
   }
   case "cancelled_probe" -> {
    EthernetProbe probe=new EthernetProbe();Network network=new Network();ConnectivityManager cm=manager(network,1);
    denied(()->probe.check(cm));cm.caps.put(network,new NetworkCapabilities(3));probe.close();denied(()->probe.check(cm));
   }
   case "evidence" -> {
    File directory=new File(args[1]);EnetEvidence evidence=new EnetEvidence(directory,"test");SessionLog log=new SessionLog();
    evidence.add("ethernet",log.redact("Ethernet 10.89.71.121\nVIN=WBA12345678901234\npassword=test-secret\nMAC=001122334455\n"));
    evidence.add("hu.entry","keep node data");evidence.add("hu.omap","x".repeat(EnetEvidence.MAX_SECTION+100));
    String result=new String(new EnetEvidence(directory,"reopened").bytes(),StandardCharsets.UTF_8);
    require(result.contains("NBTPM-ENET-REPORT-1") && result.contains("10.89.71.121") && result.contains("keep node data") && result.contains("[output truncated]"));
    for(String secret:List.of("WBA12345678901234","test-secret","001122334455"))require(!result.contains(secret));
    require(evidence.bytes().length<EnetEvidence.MAX_EXPORT);
    try{evidence.add("phone.0","removed transport");throw new AssertionError();}catch(IllegalArgumentException expected){}
   }
   default -> throw new AssertionError();
  }
  System.out.println("PASS");
 }
}
'''


class EnetStatusTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        jars=list((ROOT/".gradle-user/caches/modules-2/files-2.1/com.github.mwiede/jsch/0.2.26").rglob("jsch-0.2.26.jar"))
        if not jars: raise unittest.SkipTest("cached SSH dependency unavailable")
        cls.temp=tempfile.TemporaryDirectory();cls.addClassCleanup(cls.temp.cleanup);directory=Path(cls.temp.name)
        cls.classpath=os.pathsep.join((str(directory),str(jars[0])))
        sources=[]
        for name,source in {**STUBS,"EnetStatusDriver":DRIVER}.items():
            path=directory/(name+".java");path.write_text(source,encoding="utf-8");sources.append(path)
        subprocess.run(["javac","-encoding","UTF-8","-cp",cls.classpath,"-d",str(directory),*map(str,sources),
                        *map(str,(JAVA/(name+".java") for name in ("EthernetAccess","EthernetProbe","HuReachability","AutoDiscovery","VehicleDiscovery","Commands","HsfzGuard","EnetEvidence","SessionLog","StagingTarget","RecoveryRamTarget","TransportRamTarget","SshClient","SshHostTrust","SshTrustRepository","BootstrapPreflight","QnxReadCommands")))],check=True,capture_output=True,text=True)

    def invoke(self,scenario):
        with tempfile.TemporaryDirectory() as directory:
            result=subprocess.run(["java","-cp",self.classpath,"dev.nbt.workbench.EnetStatusDriver",scenario,directory],check=True,capture_output=True,text=True,timeout=10)
            self.assertEqual(result.stdout.strip(),"PASS")

    def test_only_one_non_vpn_ethernet_with_ipv4_is_usable(self):self.invoke("selection")
    def test_real_ssh_client_refuses_other_transports_before_authentication_or_transfer(self):self.invoke("ssh_transport")
    def test_hu_check_sends_only_the_fixed_read_and_does_not_export_vin(self):self.invoke("positive")
    def test_pending_and_refused_reads_are_distinguished_from_unreachable_hu(self):self.invoke("negative")
    def test_other_ecus_bad_frames_and_expired_checks_cannot_confirm_hu(self):self.invoke("unrelated")
    def test_cancelled_or_non_ethernet_probe_cannot_send_requests(self):self.invoke("cancelled_probe")
    def test_enet_evidence_persists_with_limits_and_redaction(self):self.invoke("evidence")


if __name__=="__main__":unittest.main()
