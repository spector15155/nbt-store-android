"""Wi-Fi address boundaries and the real SSH client's read-only enforcement. No sockets."""
import os
from pathlib import Path
import subprocess
import tempfile
import unittest

ROOT = Path(__file__).resolve().parents[1]
JAVA = ROOT / "app/src/main/java/dev/nbt/workbench"

DRIVER = r'''
package dev.nbt.workbench;
import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.util.List;
import com.jcraft.jsch.ReportTestSession;

public final class WifiAccessDriver {
    static final List<WifiHostPolicy.Link> CAR=List.of(new WifiHostPolicy.Link("172.16.224.100",24));
    static void require(boolean ok){if(!ok)throw new AssertionError();}
    interface Checked {void run()throws Exception;}
    static void denied(Checked operation)throws Exception{
        try{operation.run();throw new AssertionError("Request unexpectedly allowed");}catch(IOException expected){}
    }
    static byte[] bytes(String value){return value.getBytes(StandardCharsets.US_ASCII);}
    public static void main(String[] args)throws Exception{
        switch(args[0]){
            case "carplay" -> {
                require(WifiHostPolicy.candidates(CAR,List.of("172.16.224.1","172.16.224.1")).equals(List.of("172.16.224.1")));
                require(WifiHostPolicy.allowed("172.16.224.2",CAR));
                require(!WifiHostPolicy.allowed("169.254.199.99",CAR));
            }
            case "other_subnet" -> {
                var links=List.of(new WifiHostPolicy.Link("192.168.55.20",24));
                require(WifiHostPolicy.candidates(links,List.of("8.8.8.8","192.168.55.1")).equals(List.of("192.168.55.1")));
                require(!WifiHostPolicy.allowed("172.16.224.1",links));
                require(WifiHostPolicy.candidates(links,List.of()).isEmpty());
            }
            case "address_bounds" -> {
                for(String host:List.of("172.16.224.100","172.16.224.0","172.16.224.255","172.16.223.1","172.016.224.1","localhost","127.0.0.1","8.8.8.8","224.0.0.1","::1","172.16.224.1;reboot"))require(!WifiHostPolicy.allowed(host,CAR));
                require(!WifiHostPolicy.allowed("172.16.224.1",List.of(new WifiHostPolicy.Link("172.16.224.2",0))));
                require(!WifiHostPolicy.allowed("172.16.224.1",List.of(new WifiHostPolicy.Link("172.16.224.2",33))));
                require(!WifiHostPolicy.allowed("8.8.8.1",List.of(new WifiHostPolicy.Link("8.8.8.2",24))));
                require(WifiHostPolicy.allowed("10.1.0.0",List.of(new WifiHostPolicy.Link("10.1.0.1",31))));
                require(!WifiHostPolicy.allowed("10.1.0.2",List.of(new WifiHostPolicy.Link("10.1.0.1",32))));
            }
            case "candidate_limit" -> {
                require(WifiHostPolicy.candidates(CAR,List.of("172.16.224.100","172.16.224.0","172.16.224.255")).equals(List.of("172.16.224.1")));
                require(WifiHostPolicy.candidates(CAR,List.of("172.16.224.2","172.16.224.3","172.16.224.4","172.16.224.5")).equals(List.of("172.16.224.1","172.16.224.2","172.16.224.3","172.16.224.4")));
            }
            case "diagnostics" -> {
                for(String command:List.of(Commands.INVENTORY,Commands.LOGS,Commands.STATUS,BootstrapPreflight.NODE_PROBE))ReadOnlySshPolicy.check(command,null);
                for(String command:List.of("/bin/sh -s","on -f /net/hu-omap/ /bin/sh -s")){
                    ReadOnlySshPolicy.check(command,bytes("uname -s\nuname -r\nuname -m\n"));
                    ReadOnlySshPolicy.check(command,BootstrapPreflight.scriptBytes());
                }
            }
            case "scripts_denied" -> {
                for(String command:List.of("mount -o remount rw /fs/sda0","reboot",Commands.STATUS+"; reboot","/opt/nbtpm/nbtpm apply install x token"))denied(()->ReadOnlySshPolicy.check(command,null));
                for(String input:List.of("mkdir /dev/shmem/nbtpm-setup-x\n","uname -s\nuname -r\nuname -m\nreboot\n",BootstrapPreflight.SCRIPT+"\n"))denied(()->ReadOnlySshPolicy.check("/bin/sh -s",bytes(input)));
                denied(()->ReadOnlySshPolicy.check(Commands.STATUS,bytes("unused input")));
                denied(()->ReadOnlySshPolicy.check("/bin/sh -c uname",null));
            }
            case "ssh_enforcement" -> {
                SshClient ssh=new SshClient();ReportTestSession session=new ReportTestSession();
                Field current=SshClient.class.getDeclaredField("session");current.setAccessible(true);current.set(ssh,session);
                require(ssh.isReadOnlyConnection());
                denied(ssh::requireWiredInstall);
                denied(()->ssh.execute("mount -o remount rw /fs/sda0",null,1000));
                denied(()->ssh.execute("/bin/sh -s",bytes("mkdir /dev/shmem/x\n"),1000));
                denied(()->ssh.uploadRam(null,null,null,1));
                require(session.channels==0);
                denied(()->ssh.execute(QnxReadCommands.command(false,QnxReadCommands.Kind.FILE,0),null,1000));
                require(session.channels==0);
                try{ssh.execute(Commands.STATUS,null,1000);}catch(com.jcraft.jsch.JSchException expected){require(expected.getMessage().equals("fixture_channel_reached"));}
                require(session.channels==1);
                Field mode=SshClient.class.getDeclaredField("readOnlyConnection");mode.setAccessible(true);mode.setBoolean(ssh,false);
                ssh.requireWiredInstall();
                try{ssh.execute("mount -o remount rw /fs/sda0",null,1000);}catch(com.jcraft.jsch.JSchException expected){require(expected.getMessage().equals("fixture_channel_reached"));}
                require(session.channels==2);
                long generation=ssh.generation();ssh.close();
                require(ssh.isReadOnlyConnection() && !ssh.isConnected() && ssh.generation()>generation && session.disconnects==1);
                denied(ssh::requireWiredInstall);
            }
            default -> throw new AssertionError("Unknown scenario");
        }
        System.out.println("PASS");
    }
}
'''

SESSION = r'''
package com.jcraft.jsch;
public final class ReportTestSession extends Session {
    public int channels,disconnects;
    public ReportTestSession()throws JSchException{super(new JSch(),"fixture","fixture.invalid",22);}
    @Override public boolean isConnected(){return disconnects==0;}
    @Override public Channel openChannel(String kind)throws JSchException{channels++;throw new JSchException("fixture_channel_reached");}
    @Override public void disconnect(){disconnects++;}
}
'''

NETWORK = r'''
package android.net;
public class Network {
    public javax.net.SocketFactory getSocketFactory(){throw new AssertionError("Test must not open sockets");}
}
'''


class WifiAccessTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cache = ROOT / ".gradle-user/caches/modules-2/files-2.1/com.github.mwiede/jsch/0.2.26"
        jars = list(cache.rglob("jsch-0.2.26.jar"))
        if not jars:
            raise unittest.SkipTest("cached JSch 0.2.26 jar is unavailable")
        cls.temp = tempfile.TemporaryDirectory()
        directory = Path(cls.temp.name)
        cls.addClassCleanup(cls.temp.cleanup)
        files = []
        for name, source in (("WifiAccessDriver", DRIVER), ("ReportTestSession", SESSION), ("Network", NETWORK)):
            path = directory / (name + ".java")
            path.write_text(source, encoding="utf-8")
            files.append(path)
        cls.classpath = os.pathsep.join((str(directory), str(jars[0])))
        subprocess.run(["javac", "-encoding", "UTF-8", "-cp", str(jars[0]), "-d", str(directory),
                        *map(str, files), *map(str, (JAVA / (name + ".java") for name in
                         ("WifiHostPolicy", "QnxReadCommands", "ReadOnlySshPolicy", "BootstrapPreflight", "Commands", "SshHostTrust", "SshTrustRepository", "SshClient")))],
                       capture_output=True, text=True, check=True)

    def invoke(self, scenario):
        result = subprocess.run(["java", "-cp", self.classpath, "dev.nbt.workbench.WifiAccessDriver", scenario],
                                capture_output=True, text=True, timeout=10, check=True)
        self.assertEqual(result.stdout.strip(), "PASS")

    def test_carplay_candidates_and_manual_local_host(self): self.invoke("carplay")
    def test_different_subnet_has_no_offlink_carplay_probe(self): self.invoke("other_subnet")
    def test_self_broadcast_public_invalid_and_offlink_targets_are_refused(self): self.invoke("address_bounds")
    def test_probes_are_deduplicated_and_bounded(self): self.invoke("candidate_limit")
    def test_exact_builtin_diagnostics_are_allowed(self): self.invoke("diagnostics")
    def test_installer_and_modified_diagnostic_scripts_are_refused(self): self.invoke("scripts_denied")
    def test_real_ssh_client_blocks_writes_before_opening_channels(self): self.invoke("ssh_enforcement")


if __name__ == "__main__": unittest.main()
