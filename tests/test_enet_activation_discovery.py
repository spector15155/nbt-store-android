"""ENET identification and activation/search boundaries. Android stubs never open sockets."""
from pathlib import Path
import subprocess
import tempfile
import unittest

ROOT=Path(__file__).resolve().parents[1]
JAVA=ROOT/"app/src/main/java/dev/nbt/workbench"
DRIVER=r'''
package dev.nbt.workbench;
import java.nio.charset.StandardCharsets;
import java.util.*;
import android.net.*;

public final class ActivationDiscoveryDriver {
    static final String BODY="BMWVIN=WBA12345678901234\0BMWMAC=001122334455\0DIAGADR=10\0";
    static void require(boolean value){if(!value)throw new AssertionError();}
    static byte[] frame(int control,String body){
        byte[] payload=body.getBytes(StandardCharsets.ISO_8859_1),out=new byte[6+payload.length];int length=payload.length;
        out[0]=(byte)(length>>>24);out[1]=(byte)(length>>>16);out[2]=(byte)(length>>>8);out[3]=(byte)length;
        out[4]=(byte)(control>>>8);out[5]=(byte)control;System.arraycopy(payload,0,out,6,length);return out;
    }
    static VehicleDiscovery.Vehicle parse(byte[] bytes){return VehicleDiscovery.parseReply("169.254.199.99",bytes,0,bytes.length);}
    static void rejected(byte[] bytes){try{parse(bytes);throw new AssertionError("Invalid identity accepted");}catch(IllegalArgumentException expected){}}
    public static void main(String[] args)throws Exception{
        switch(args[0]){
            case "controls" -> {
                for(int control:new int[]{0x11,0x12}){
                    var vehicle=parse(frame(control,BODY));
                    require(vehicle.vin().equals("WBA12345678901234") && vehicle.mac().equals("001122334455") && vehicle.diag().equals("10"));
                }
                rejected(frame(1,BODY));rejected(frame(0x40,BODY));
            }
            case "boundaries" -> {
                byte[] truncated=frame(0x11,BODY);truncated[3]++;rejected(truncated);
                rejected(frame(0x11,"BMWVIN=short\0BMWMAC=001122334455\0DIAGADR=10\0"));
                rejected(frame(0x11,BODY+"BMWVIN=WBA00000000000000\0"));
                rejected(frame(0x11,"BMWVIN=WBA1\u00ff2345678901234\0BMWMAC=001122334455\0DIAGADR=10\0"));
                require(parse(frame(0x11,"\u00ff\u0080\0"+BODY+"\u00fe")).diag().equals("10"));
            }
            case "discovery_targets" -> {
                LinkProperties links=new LinkProperties(List.of(new LinkAddress("169.254.20.5",16)),List.of(new RouteInfo("169.254.20.1"),new RouteInfo("169.254.20.5"),new RouteInfo("8.8.8.8")));
                require(AutoDiscovery.gatewayCandidates(links).equals(List.of("169.254.199.99","169.254.199.119","169.254.20.1")));
                var broadcasts=AutoDiscovery.broadcasts(links);
                require(broadcasts.stream().anyMatch(a->a.getHostAddress().equals("255.255.255.255")));
                require(broadcasts.stream().anyMatch(a->a.getHostAddress().equals("169.254.255.255")));
            }
            case "known_ssh_priority" -> {
                var candidates=AutoDiscovery.sshCandidates(List.of(new AutoDiscovery.Ipv4Prefix("169.254.20.5",16)));
                require(candidates.get(0).equals("169.254.199.99") && candidates.get(1).equals("169.254.199.119"));
                require(candidates.size()<=256 && !candidates.contains("169.254.20.5"));
                var unrelated=AutoDiscovery.sshCandidates(List.of(new AutoDiscovery.Ipv4Prefix("192.168.20.5",24)));
                require(!unrelated.contains("169.254.199.99") && !unrelated.contains("169.254.199.119"));
            }
            case "no_ssh_before_success" -> {
                try{AutoDiscovery.sshAfterActivation(null,null,"169.254.199.99",false,message->{});throw new AssertionError("Unconfirmed activation allowed a search");}
                catch(java.io.IOException expected){require(expected.getMessage().contains("provider success"));}
            }
            case "probe_failure_detail" -> {
                Network network=new Network();network.rejectBind=true;List<String> messages=new ArrayList<>();
                require(!AutoDiscovery.hasSshBanner(network,"172.16.224.1",System.nanoTime()+1_000_000_000L,messages::add));
                require(messages.size()==1 && messages.get(0).contains("stage=bind_network") && messages.get(0).contains("synthetic bind rejection"));
            }
            default -> throw new AssertionError();
        }
        System.out.println("PASS");
    }
}
'''
STUBS={
"Network":r'''package android.net;
public class Network {
 public boolean rejectBind;
 public void bindSocket(java.net.Socket socket)throws java.io.IOException{if(rejectBind)throw new java.io.IOException("synthetic bind rejection");throw new AssertionError("No network access in tests");}
 public void bindSocket(java.net.DatagramSocket socket)throws java.io.IOException{throw new AssertionError("No network access in tests");}
 public javax.net.SocketFactory getSocketFactory(){throw new AssertionError("No network access in tests");}
}''',
"LinkAddress":r'''package android.net;
public record LinkAddress(java.net.InetAddress address,int prefix) {
 public LinkAddress(String value,int prefix)throws Exception{this(java.net.InetAddress.getByName(value),prefix);}
 public java.net.InetAddress getAddress(){return address;}
 public int getPrefixLength(){return prefix;}
}''',
"RouteInfo":r'''package android.net;
public record RouteInfo(java.net.InetAddress address) {
 public RouteInfo(String value)throws Exception{this(java.net.InetAddress.getByName(value));}
 public java.net.InetAddress getGateway(){return address;}
}''',
"LinkProperties":r'''package android.net;
public record LinkProperties(java.util.List<LinkAddress> links,java.util.List<RouteInfo> routes) {
 public java.util.List<LinkAddress> getLinkAddresses(){return links;}
 public java.util.List<RouteInfo> getRoutes(){return routes;}
}'''
}


class ActivationDiscoveryTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.temp=tempfile.TemporaryDirectory();cls.addClassCleanup(cls.temp.cleanup)
        directory=Path(cls.temp.name);sources=[]
        for name,source in {**STUBS,"ActivationDiscoveryDriver":DRIVER}.items():
            path=directory/(name+".java");path.write_text(source,encoding="utf-8");sources.append(path)
        subprocess.run(["javac","-encoding","UTF-8","-d",str(directory),*map(str,sources),
                        *map(str,(JAVA/(name+".java") for name in ("Commands","VehicleDiscovery","AutoDiscovery")))],check=True,capture_output=True,text=True)

    def invoke(self,scenario):
        result=subprocess.run(["java","-cp",self.temp.name,"dev.nbt.workbench.ActivationDiscoveryDriver",scenario],check=True,capture_output=True,text=True,timeout=10)
        self.assertEqual(result.stdout.strip(),"PASS")

    def test_both_identification_reply_controls(self):self.invoke("controls")
    def test_identity_fields_and_frame_lengths_stay_strict(self):self.invoke("boundaries")
    def test_discovery_has_broadcast_and_direct_enet_candidates(self):self.invoke("discovery_targets")
    def test_post_enable_search_prioritizes_documented_addresses(self):self.invoke("known_ssh_priority")
    def test_provider_success_is_required_before_post_activation_scan(self):self.invoke("no_ssh_before_success")
    def test_probe_logs_distinguish_binding_failure_from_remote_timeout(self):self.invoke("probe_failure_detail")


if __name__=="__main__":unittest.main()
