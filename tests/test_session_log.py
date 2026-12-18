"""Phone-only log bounds, redaction and persistence. Never opens SSH or contacts a vehicle."""
from pathlib import Path
import subprocess
import tempfile
import unittest

ROOT=Path(__file__).resolve().parents[1]
DRIVER=r'''
package dev.nbt.workbench;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

public final class SessionLogDriver {
    static void require(boolean ok){if(!ok)throw new AssertionError();}
    public static void main(String[] args)throws Exception{
        SessionLog log=new SessionLog();
        switch(args[0]){
            case "privacy" -> {
                log.hideSecret("custom-password-42!");
                log.record("ACTION","custom-password-42!","password=unknown-secret\nauthorization=Bearer abc123\npassphrase=wifi-secret\nVIN: WBA12345678901234\nMAC: a1:b2:c3:d4:e5:f6\nBMWMAC=A1B2C3D4E5F6\ncustom-password-42!\n-----BEGIN OPENSSH PRIVATE KEY-----\nprivate-body\n-----END OPENSSH PRIVATE KEY-----\nAddress 172.16.224.1\n\\x1b");
                String text=log.snapshot();
                for(String secret:new String[]{"custom-password-42!","unknown-secret","abc123","wifi-secret","WBA12345678901234","a1:b2:c3:d4:e5:f6","A1B2C3D4E5F6","private-body"})require(!text.contains(secret));
                require(text.contains("172.16.224.1") && text.contains("REDACTED"));
            }
            case "overlapping" -> {
                log.hideSecret("private");log.hideSecret("private-password");
                log.record("ERROR","Credentials","private-password private");
                require(!log.snapshot().contains("private-password") && !log.snapshot().contains("private private"));
            }
            case "bounds" -> {
                log.record("ACTION","oldest-event","first");
                for(int i=0;i<600;i++)log.record("SSH","entry-"+i,"界".repeat(2000));
                String text=log.snapshot();
                require(!text.contains("oldest-event") && text.contains("entry-599"));
                require(!text.contains("Older entries discarded: 0") && log.bytes().length<=SessionLog.MAX_EXPORT);
                log.record("SSH","oversized","BEGIN-TRACE\n"+"x".repeat(100000)+"\nRegistered start refused: PM010: Application volume is still read-only\npassword=tail-password");
                text=log.snapshot();require(text.contains("entry truncated") && text.contains("BEGIN-TRACE") && text.contains("Registered start refused: PM010: Application volume is still read-only"));
                require(!text.contains("tail-password") && log.bytes().length<=SessionLog.MAX_EXPORT);
            }
            case "snapshot" -> {
                log.record("ACTION","first-button","");byte[] saved=log.bytes();
                log.record("ERROR","second-button","stderr: missing utility");
                require(!new String(saved,StandardCharsets.UTF_8).contains("second-button"));
                require(log.snapshot().contains("second-button") && log.snapshot().contains("missing utility"));
            }
            case "archive" -> {
                var constructor=SessionLog.class.getDeclaredConstructor(File.class);
                constructor.setAccessible(true);
                log=constructor.newInstance(new File(args[1]));
                log.record("SSH","long output","a".repeat(20000)+"middle-marker"+"b".repeat(20000)+"\npassword=hidden-value");
                for(int i=0;i<180;i++)log.record("TEST","event "+i,"x".repeat(2000));
                log.record("ERROR","last failure","end-marker");
                var output=new java.io.ByteArrayOutputStream();
                log.exportTo(output);
                String saved=output.toString(StandardCharsets.UTF_8);
                require(!log.snapshot().contains("middle-marker"));
                require(saved.contains("middle-marker") && saved.contains("end-marker") && !saved.contains("hidden-value"));
                SessionLog restored=constructor.newInstance(new File(args[1]));
                restored.record("TEST","after restart","restarted");
                output.reset();
                restored.exportTo(output);
                saved=output.toString(StandardCharsets.UTF_8);
                require(saved.contains("middle-marker") && saved.contains("restarted"));
            }
            case "persist" -> {
                File directory=new File(args[1]);
                var constructor=SessionLog.class.getDeclaredConstructor(File.class);constructor.setAccessible(true);
                log=constructor.newInstance(directory);log.hideSecret("persistent-test-password");
                log.record("SSH","first-process","persistent-test-password");
                Path file=directory.toPath().resolve("session.log");String text="";
                for(int i=0;i<100;i++){if(Files.exists(file)){text=Files.readString(file);if(text.contains("first-process"))break;}Thread.sleep(20);}
                require(text.contains("first-process") && !text.contains("persistent-test-password"));
                log.record("ACTION","second-save","new data");
                for(int i=0;i<100;i++){text=Files.readString(file);if(text.contains("second-save"))break;Thread.sleep(20);}
                require(text.contains("second-save"));
                SessionLog restored=constructor.newInstance(directory);
                require(restored.snapshot().contains("second-save") && !restored.snapshot().contains("persistent-test-password"));
            }
            default -> throw new AssertionError();
        }
        System.out.println("PASS");
    }
}
'''


class SessionLogTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.temp=tempfile.TemporaryDirectory();cls.addClassCleanup(cls.temp.cleanup)
        directory=Path(cls.temp.name);driver=directory/"SessionLogDriver.java";driver.write_text(DRIVER,encoding="utf-8")
        subprocess.run(["javac","-encoding","UTF-8","-d",str(directory),str(driver),str(ROOT/"app/src/main/java/dev/nbt/workbench/SessionLog.java")],check=True,capture_output=True,text=True)

    def invoke(self,scenario):
        with tempfile.TemporaryDirectory() as storage:
            result=subprocess.run(["java","-cp",self.temp.name,"dev.nbt.workbench.SessionLogDriver",scenario,storage],check=True,capture_output=True,text=True,timeout=15)
            self.assertEqual(result.stdout.strip(),"PASS")

    def test_passwords_keys_vin_and_mac_are_redacted(self):self.invoke("privacy")
    def test_overlapping_passwords_do_not_break_redaction(self):self.invoke("overlapping")
    def test_entries_and_utf8_export_are_bounded(self):self.invoke("bounds")
    def test_export_is_an_immutable_snapshot(self):self.invoke("snapshot")
    def test_export_preserves_long_records_across_restart(self):self.invoke("archive")
    def test_private_phone_log_is_replaced_and_restored_without_credentials(self):self.invoke("persist")


if __name__=="__main__":unittest.main()
