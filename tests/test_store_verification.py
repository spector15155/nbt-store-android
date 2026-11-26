"""Exercise the production post-install collector with bounded, read-only SSH doubles."""
from pathlib import Path
import subprocess
import tempfile
import unittest
import zipfile

ROOT = Path(__file__).resolve().parents[1]
JAVA = ROOT / "app/src/main/java/dev/nbt/workbench"
STUBS = r'''
package dev.nbt.workbench;
import java.io.*;
import java.nio.file.*;
import java.util.*;

final class ManagerBundle {
    record ImportedBundle(String digest,List<File> files){}
    static void revalidate(ImportedBundle kit)throws IOException {
        if(kit==null || kit.files().size()!=9)throw new IOException("invalid kit");
    }
}
final class BootstrapPreflight {
    static final String NODE_PROBE="node-probe";
    static String omapCommand(String output){return output.contains("hu-jacinto")?"on -f /net/hu-omap/ /bin/sh -s":"/bin/sh -s";}
}
final class HmiBinaryCheck {
    static String compare(SshClient ssh,File file,java.util.function.Consumer<String> progress,long deadline){
        if(file==null || deadline<=System.nanoTime())throw new AssertionError("Missing plugin/deadline");
        return "SYNTHETIC_FIRMWARE_COMPARISON\n";
    }
}
final class SshClient {
    record Result(int exitCode,String output,String stderr){}
    Path baseline; String mode; long generation=1; int processReads; List<String> commands=new ArrayList<>();
    SshClient(String mode){this.mode=mode;}
    long generation(){return generation;}
    boolean isConnected(){return true;}
    Result execute(String command,Object ignored,int timeout)throws Exception {
        if(timeout<1 || timeout>15000)throw new AssertionError("unbounded timeout");
        commands.add(command);
        if(command.equals(BootstrapPreflight.NODE_PROBE))return new Result(0,"QNX\n"+(mode.equals("remote")?"hu-jacinto":"hu-omap"),"");
        if(!QnxReadCommands.allowed(command,false))throw new AssertionError("unexpected command");
        boolean remote=mode.equals("remote");
        if(command.equals(QnxReadCommands.command(remote,QnxReadCommands.Kind.PATH_LAYOUT,0)))return new Result(0,"NBTPM-PATH-LAYOUT-1\n/var -> /fs/sda1\nEND-NBTPM-PATH-LAYOUT\n","");
        if(command.equals(QnxReadCommands.command(remote,QnxReadCommands.Kind.STORE_HISTORY,0))){StringBuilder out=new StringBuilder("NBTPM-STORE-HISTORY-1\n");for(String name:QnxReadCommands.HISTORY_NAMES)out.append("item=").append(name).append("\nstate=absent\n");return new Result(0,out+"END-NBTPM-STORE-HISTORY\n","");}
        if(command.equals(QnxReadCommands.command(remote,QnxReadCommands.Kind.INSTALLATION,0)))
            return new Result(0,"NBTPM-INSTALLATION-1\nplugin_install_lock="+(mode.equals("plugin-lock")?"present":"absent")+"\nEND-NBTPM-INSTALLATION\n","");
        if(command.equals(QnxReadCommands.command(remote,QnxReadCommands.Kind.HMI_PROCESS,0))){
            processReads++;
            if(mode.equals("pidin-error"))return new Result(1,"123 /opt/hmi/HmiMain3D", "error");
            if(mode.equals("false-process"))return new Result(0,"PID NAME\n123 /bin/sh HmiMain3D\n124 /opt/FakeHmiMain3D\n125 /opt/HmiMain3D-helper","");
            return new Result(0,"PID NAME\n"+(mode.equals("restarted")&&processReads==2?"456":"123")+" /opt/hmi/ID5/bin/HmiMain3D","");
        }
        if(command.equals(QnxReadCommands.command(remote,QnxReadCommands.Kind.HMI_MEMORY,0)))return new Result(0,"libNpmManager.so @40000000 32K","");
        if(command.equals(QnxReadCommands.command(remote,QnxReadCommands.Kind.STATES,0))){
            if(mode.equals("bad-markers"))return new Result(0,"NBTPM-STATES-1\n","");
            StringBuilder out=new StringBuilder("NBTPM-STATES-1\n");
            for(String[] state:QnxReadCommands.STATES)out.append(state[0]).append("=").append(mode.equals("unsafe-markers")&&state[0].equals("device_profile")?"unsafe_symlink":mode.equals("pending")&&state[0].equals("pending_transaction")?"present":"absent").append('\n');
            return new Result(0,out+"END-NBTPM-STATES\n","");
        }
        if(command.equals(QnxReadCommands.command(remote,QnxReadCommands.Kind.LOGS,0)) || command.equals(QnxReadCommands.command(remote,QnxReadCommands.Kind.STATUS,0)))return new Result(0,"Old manager initialization succeeded","");
        throw new AssertionError("mutating or unexpected operation");
    }
    Result streamRead(String command,OutputStream out,long limit,int timeout)throws Exception {
        if(!QnxReadCommands.allowed(command,true))throw new AssertionError("unexpected read");
        if(timeout<1 || timeout>15000)throw new AssertionError("unbounded timeout");
        commands.add(command);
        for(int i=0;i<9;i++)if(command.equals(QnxReadCommands.command(mode.equals("remote"),QnxReadCommands.Kind.INSTALLED_FILE,i))){
            if(mode.equals("lost-session")&&i==2)generation++;
            if(mode.equals("missing")&&i==0)return new Result(71,"","");
            if(mode.equals("oversized")&&i==4)throw new IOException("read limit");
            byte[] bytes=mode.equals("baseline")?Files.readAllBytes(baseline.resolve(QnxReadCommands.INSTALLED_NAMES[i])):(i==1?"<plugin><autoStart>no</autoStart></plugin>":QnxReadCommands.INSTALLED_NAMES[i]).getBytes("UTF-8");
            if(mode.equals("different")&&i==2)bytes[0]^=1;
            if(bytes.length>limit)throw new IOException("read limit");
            out.write(bytes);return new Result(0,"","");
        }
        throw new AssertionError("unexpected file path");
    }
}
public final class VerificationDriver {
    public static void main(String[] args)throws Exception {
        Path root=Paths.get(args[1]); List<File> files=new ArrayList<>();
        for(String name:QnxReadCommands.INSTALLED_NAMES){Path file=root.resolve(name);Files.writeString(file,name.equals("NpmManager.manifest")?"<plugin><autoStart>no</autoStart></plugin>":name);files.add(file.toFile());}
        SshClient ssh=new SshClient(args[0]);if(args.length>2)ssh.baseline=Paths.get(args[2]);
        try {
            StoreVerification.Result result=StoreVerification.collect(ssh,new ManagerBundle.ImportedBundle("a".repeat(64),files),"test",ignored->{},args[0].equals("firmware"));
            System.out.print("FILES_CONFIRMED="+result.filesConfirmed()+"\nKIT_STATE="+result.kitState()+"\n"+result.report());
        }catch(java.io.InterruptedIOException expected){System.out.print("DISCARDED: "+expected.getMessage());}
    }
}
'''


class StoreVerificationTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.storage = tempfile.TemporaryDirectory()
        cls.addClassCleanup(cls.storage.cleanup)
        cls.root = Path(cls.storage.name)
        driver = cls.root / "VerificationDriver.java"
        driver.write_text(STUBS, encoding="utf-8")
        subprocess.run(["javac", "-encoding", "UTF-8", "-d", str(cls.root), str(driver),
                        *[str(JAVA/(name+".java")) for name in ["QnxReadCommands","StoreVerification","StoreHistory","StoreBaseline","StoreOperationState","MemorySummary","StoreManifest","StoreReviewTarget"]]], check=True, capture_output=True)

    def collect(self, mode):
        with tempfile.TemporaryDirectory() as payload:
            return subprocess.run(["java", "-cp", str(self.root), "dev.nbt.workbench.VerificationDriver", mode, payload],
                                  check=True, capture_output=True, text=True).stdout

    def test_all_files_match_but_old_logs_and_mapping_do_not_approve_startup(self):
        for mode in ("normal", "remote"):
            text = self.collect(mode)
            self.assertIn("FILES_CONFIRMED=true",text)
            self.assertIn("Store files: 5 / 5 match", text)
            self.assertIn("Diagnostics: 4 / 4 match", text)
            self.assertIn("HMI: Observed (PID 123)", text)
            self.assertIn("Store startup: unverified", text)
            self.assertIn("Recovery verified: false", text)
            self.assertIn("Old manager initialization succeeded", text)
            self.assertIn("current startup permission are not verified", text)
            self.assertNotIn("native firmware gate remains closed", text)

    def test_missing_unreadable_and_different_files_are_not_matches(self):
        for mode in ("missing", "oversized", "different"):
            text = self.collect(mode)
            self.assertIn("FILES_CONFIRMED=false",text)
            self.assertIn("Store files: 4 / 5 match", text)
            self.assertIn("before repairing", text)

    def test_changed_hmi_cannot_be_reported_as_stable(self):
        for mode in ("restarted", "false-process", "pidin-error"):
            text = self.collect(mode)
            self.assertIn("FILES_CONFIRMED=false",text)
            self.assertIn("HMI: Unconfirmed or changed", text)
            self.assertNotIn("HMI: Observed", text)

    def test_lost_session_discards_result(self):
        text = self.collect("lost-session")
        self.assertTrue(text.startswith("DISCARDED:"))
        self.assertNotIn("RESULT", text)

    def test_recovery_marker_takes_priority_over_matching_files(self):
        for mode in ("pending", "plugin-lock"):
            text = self.collect(mode)
            self.assertIn("FILES_CONFIRMED=false",text)
            self.assertIn("Recovery markers are present", text)
            self.assertNotIn("Files match and HMI was observed", text)

    def test_incomplete_marker_frame_is_reported_without_fabricated_state(self):
        text = self.collect("bad-markers")
        self.assertIn("FILES_CONFIRMED=false",text)
        self.assertIn("Startup markers: Unavailable", text)
        self.assertIn("Startup markers unavailable or incomplete", text)
        self.assertIn("could not be read safely", text)

    def test_unsafe_marker_is_not_treated_as_absent(self):
        text = self.collect("unsafe-markers")
        self.assertIn("FILES_CONFIRMED=false",text)
        self.assertIn("device_profile=unsafe_symlink", text)
        self.assertIn("Unreadable does not mean absent", text)
        self.assertNotIn("Next: Files match and HMI was observed", text)

    def test_actual_previous_xml_is_hashed_with_independent_budget(self):
        with tempfile.TemporaryDirectory() as old, tempfile.TemporaryDirectory() as selected:
            with zipfile.ZipFile(ROOT.parent/'nbt-plugin-manager/build/ui-preview/previous-manager.zip') as archive:
                archive.extractall(old)
            xml_size=(Path(old)/'NpmManager.xml').stat().st_size
            self.assertGreater(xml_size,4096)
            result=subprocess.run(['java','-cp',str(self.root),'dev.nbt.workbench.VerificationDriver','baseline',selected,old],check=True,capture_output=True,text=True)
            self.assertIn('Approved predecessor: 9 / 9 match',result.stdout)
            self.assertIn(f'Bytes read: {xml_size}; result: approved baseline',result.stdout)
            self.assertIn('The exact approved predecessor is intact',result.stdout)
            self.assertNotIn('check failed',result.stdout)

    def test_recent_predecessor_and_mixed_versions_are_distinguished(self):
        manager=ROOT.parent/'nbt-plugin-manager/build/ui-preview'
        with tempfile.TemporaryDirectory() as installed, tempfile.TemporaryDirectory() as selected:
            with zipfile.ZipFile(manager/'recent-manager.zip') as archive:archive.extractall(installed)
            def collect():return subprocess.run(['java','-cp',str(self.root),'dev.nbt.workbench.VerificationDriver','baseline',selected,installed],check=True,capture_output=True,text=True).stdout
            self.assertIn('KIT_STATE=BASELINE',collect())
            with zipfile.ZipFile(manager/'previous-manager.zip') as archive:(Path(installed)/'nbtpm').write_bytes(archive.read('nbtpm'))
            result=collect()
            self.assertIn('KIT_STATE=MIXED_OR_DIFFERENT',result)
            self.assertNotIn('The exact approved predecessor is intact',result)

    def test_full_check_includes_firmware_comparison(self):
        text = self.collect("firmware")
        self.assertIn("SYNTHETIC_FIRMWARE_COMPARISON", text)
        self.assertIn("PATH_LAYOUT", text)
        self.assertIn("Mapping rows are not physical RAM totals", text)


if __name__ == "__main__":
    unittest.main()
