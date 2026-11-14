"""Host trust and automatic credentials; no server, network or actual credentials from a user."""
import os
from pathlib import Path
import subprocess
import tempfile
import unittest

ROOT = Path(__file__).resolve().parents[1]
JAVA = ROOT / "app/src/main/java/dev/nbt/workbench"

DRIVER = r'''
package dev.nbt.workbench;
import com.jcraft.jsch.HostKeyRepository;
import java.io.IOException;
import java.util.*;

public final class SshOnboardingDriver {
    static final byte[] KEY={1,2,3,4},OTHER={5,6,7,8};
    static void require(boolean ok){if(!ok)throw new AssertionError();}
    public static void main(String[] args)throws Exception{
        String key=SshTrustRepository.fingerprint(KEY),other=SshTrustRepository.fingerprint(OTHER);
        switch(args[0]){
            case "defaults" -> {
                var standard=ConnectionDefaults.credentials(false,"ignored-user","ignored-password");
                require(standard.username().equals("root") && standard.password().equals("ts&SK412"));
                require(!standard.toString().contains(standard.password()));
            }
            case "custom" -> {
                var custom=ConnectionDefaults.credentials(true,"service_user","private-fixture-password");
                require(custom.username().equals("service_user") && custom.password().equals("private-fixture-password"));
                require(!custom.toString().contains("private-fixture-password"));
                require(ConnectionDefaults.credentials(true,"root","").password().isEmpty());
                try{ConnectionDefaults.credentials(true,"root;reboot","x");throw new AssertionError();}catch(IllegalArgumentException expected){}
            }
            case "new_key" -> {
                var repository=new SshTrustRepository(SshHostTrust.from("172.16.224.1:22","",Map.of()));
                require(repository.check("target",KEY)==HostKeyRepository.NOT_INCLUDED);
                require(repository.rejected().equals(key) && repository.accepted()==null);
                repository.add(null,null);
                require(repository.check("target",KEY)==HostKeyRepository.NOT_INCLUDED);
                require(repository.getHostKey().length==0);
            }
            case "remembered" -> {
                var repository=new SshTrustRepository(SshHostTrust.from("172.16.224.1:22","",Map.of("172.16.224.1:22",key)));
                require(repository.check("target",KEY)==HostKeyRepository.OK && key.equals(repository.accepted()));
            }
            case "changed" -> {
                var trust=SshHostTrust.from("172.16.224.1:22","",Map.of("172.16.224.1:22",key,"169.254.199.99:22",other));
                var repository=new SshTrustRepository(trust);
                require(repository.check("target",OTHER)==HostKeyRepository.CHANGED);
                require(other.equals(repository.rejected()) && repository.accepted()==null);
            }
            case "transport_alias" -> {
                var repository=new SshTrustRepository(SshHostTrust.from("172.16.224.1:22","",Map.of("169.254.199.99:22",key)));
                require(repository.check("target",KEY)==HostKeyRepository.OK);
                var unknown=new SshTrustRepository(SshHostTrust.from("172.16.224.1:22","",Map.of("169.254.199.99:22",other)));
                require(unknown.check("target",KEY)==HostKeyRepository.NOT_INCLUDED);
            }
            case "manual_pin" -> {
                var repository=new SshTrustRepository(SshHostTrust.from("target:22",key,Map.of()));
                require(repository.check("target",KEY)==HostKeyRepository.OK);
                require(repository.check("target",OTHER)==HostKeyRepository.CHANGED);
                try{SshHostTrust.from("target:22",other,Map.of("target:22",key));throw new AssertionError();}catch(IOException expected){}
            }
            case "snapshot" -> {
                Map<String,String> saved=new HashMap<>();saved.put("enet:22",key);
                var trust=SshHostTrust.from("second-enet:22","",saved);saved.clear();
                require(trust.accepts(key) && !trust.accepts(other));
                try{SshHostTrust.from("target:22","",Map.of("other:22","invalid"));throw new AssertionError();}catch(IllegalArgumentException expected){}
                try{SshHostTrust.pinned("invalid");throw new AssertionError();}catch(IllegalArgumentException expected){}
            }
            case "session_pin" -> {
                var repository=new SshTrustRepository(SshHostTrust.from("second-enet:22","",Map.of("first:22",key,"second:22",other)));
                require(repository.check("target",KEY)==HostKeyRepository.OK);
                require(repository.check("target",OTHER)==HostKeyRepository.CHANGED);
                require(repository.accepted().equals(key) && repository.rejected().equals(other));
            }
            default -> throw new AssertionError("Unknown scenario");
        }
        System.out.println("PASS");
    }
}
'''


class SshOnboardingTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        jars = list((ROOT / ".gradle-user/caches/modules-2/files-2.1/com.github.mwiede/jsch/0.2.26").rglob("jsch-0.2.26.jar"))
        if not jars: raise unittest.SkipTest("cached JSch 0.2.26 jar unavailable")
        cls.temp = tempfile.TemporaryDirectory()
        cls.addClassCleanup(cls.temp.cleanup)
        directory = Path(cls.temp.name)
        driver = directory / "SshOnboardingDriver.java"
        driver.write_text(DRIVER, encoding="utf-8")
        cls.classpath = os.pathsep.join((str(directory), str(jars[0])))
        subprocess.run(["javac", "-encoding", "UTF-8", "-cp", str(jars[0]), "-d", str(directory), str(driver),
                        *map(str, (JAVA / (name + ".java") for name in
                         ("Commands", "ConnectionDefaults", "SshHostTrust", "SshTrustRepository")))],
                       check=True, capture_output=True, text=True)

    def invoke(self, scenario):
        result = subprocess.run(["java", "-cp", self.classpath, "dev.nbt.workbench.SshOnboardingDriver", scenario],
                                check=True, capture_output=True, text=True, timeout=10)
        self.assertEqual(result.stdout.strip(), "PASS")

    def test_builtin_defaults_and_redaction(self): self.invoke("defaults")
    def test_custom_credentials_and_validation(self): self.invoke("custom")
    def test_unknown_key_is_refused_not_auto_added(self): self.invoke("new_key")
    def test_saved_key_is_accepted(self): self.invoke("remembered")
    def test_changed_endpoint_key_is_refused_even_if_known_elsewhere(self): self.invoke("changed")
    def test_same_key_can_be_recognized_across_enet_addresses(self): self.invoke("transport_alias")
    def test_manual_pin_is_optional_but_cannot_override_a_saved_key(self): self.invoke("manual_pin")
    def test_snapshot_is_immutable_and_malformed_trust_is_rejected(self): self.invoke("snapshot")
    def test_session_cannot_switch_to_a_different_known_key(self): self.invoke("session_pin")


if __name__ == "__main__": unittest.main()
