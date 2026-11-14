"""Production archive writer: fixed reads, metadata, byte limits, cancellation and completion marker."""
import hashlib
import json
from pathlib import Path
import subprocess
import tempfile
import unittest
import zipfile

ROOT = Path(__file__).resolve().parents[1]
JAVA = ROOT / "app/src/main/java/dev/nbt/workbench"
DRIVER = r'''
package dev.nbt.workbench;
import java.io.*;
import java.util.*;
final class SshClient {
    record Result(int exitCode,String output,String stderr){}
    String mode; long generation; int reads,commands; int[] metadataCalls={0,0,0};
    SshClient(String mode){this.mode=mode;}
    long generation(){return generation;}
    boolean isEthernetConnection(){return !mode.equals("no-enet");}
    long size(int index){return mode.equals("total-limit")&&index<2?128L*1024*1024:64;}
    Result execute(String command,byte[] input,int timeout){
        if(input!=null || timeout<1 || timeout>15000)throw new AssertionError("unexpected exec input/timeout");
        commands++;
        if(command.equals(BootstrapPreflight.NODE_PROBE))return new Result(0,"QNX\n"+(mode.equals("remote")?"hu-jacinto":"hu-omap"),"");
        for(int i=0;i<3;i++)if(command.equals(QnxReadCommands.command(mode.equals("remote"),QnxReadCommands.Kind.METADATA,i))){
            metadataCalls[i]++;
            if(mode.equals("symlink")&&i==1)return new Result(71,"","");
            String uid=mode.equals("owner")?"1":"0";
            String time=mode.equals("changed")&&metadataCalls[i]>1?"10:01":"10:00";
            if(mode.equals("late-cancel")&&i==2&&metadataCalls[i]>1)generation++;
            return new Result(0,"NBTPM-FILE-1\n-rwxrwxr-x 2 "+uid+" 0 "+size(i)+" Nov 14 "+time+" "+QnxReadCommands.FILES[i]+"\nEND-NBTPM-FILE\n","");
        }
        throw new AssertionError("Mutation or unexpected command");
    }
    Result streamRead(String command,OutputStream out,long limit,int timeout)throws Exception{
        if(timeout<1 || timeout>90000)throw new AssertionError("unexpected read timeout");
        for(int i=0;i<3;i++)if(command.equals(QnxReadCommands.command(mode.equals("remote"),QnxReadCommands.Kind.FILE,i))){
            if(limit!=size(i))throw new AssertionError("unbounded read");
            reads++;byte[] payload=new byte[64];payload[0]=127;payload[1]='E';payload[2]='L';payload[3]='F';payload[4]=1;payload[5]=1;payload[18]=40;payload[24]=(byte)i;
            if(mode.equals("bad-elf"))payload[18]=3;
            if(mode.equals("cancel"))generation++;
            out.write(payload,0,mode.equals("short")?63:64);
            if(mode.equals("oversize"))out.write(1);
            if(mode.equals("total-limit")){
                byte[] zeros=new byte[8192];long left=size(i)-64;
                while(left>0){int n=(int)Math.min(left,zeros.length);out.write(zeros,0,n);left-=n;}
            }
            return new Result(mode.equals("read-exit")?72:0,"","");
        }
        throw new AssertionError("Unexpected file read");
    }
}
public final class FirmwareArchiveDriver {
    static final class Destination extends FileOutputStream {
        boolean closed;
        Destination(String path)throws Exception{super(path);}
        @Override public void close()throws IOException{closed=true;super.close();}
    }
    public static void main(String[] args)throws Exception {
        SshClient ssh=new SshClient(args[0]);
        try(Destination output=new Destination(args[1])){
            OutputStream destination=args[0].equals("write-fail")?new OutputStream(){public void write(int value)throws IOException{throw new IOException("full");}}:output;
            try{
                String result=FirmwareReviewArchive.write(ssh,0,destination,"test",ignored->{});
                if(output.closed)throw new AssertionError("Writer closed caller's stream");
                System.out.print("OK\n"+result);
            }catch(IOException expected){System.out.print("ERROR\n"+expected.getMessage());}
        }
        System.out.print("\nREADS="+ssh.reads+"\nCOMMANDS="+ssh.commands);
    }
}
'''


class FirmwareArchiveTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.storage = tempfile.TemporaryDirectory()
        cls.addClassCleanup(cls.storage.cleanup)
        cls.root = Path(cls.storage.name)
        driver = cls.root / "FirmwareArchiveDriver.java"
        driver.write_text(DRIVER, encoding="utf-8")
        sources = ["FirmwareReviewArchive.java", "QnxReadCommands.java", "BootstrapPreflight.java",
                   "ShellReportReader.java", "HuDiagnosticReport.java"]
        subprocess.run(["javac", "-encoding", "UTF-8", "-d", str(cls.root), str(driver),
                        *[str(JAVA / name) for name in sources]], check=True, capture_output=True)

    def capture(self, mode):
        archive = self.root / (mode + ".zip")
        result = subprocess.run(["java", "-cp", str(self.root), "dev.nbt.workbench.FirmwareArchiveDriver", mode, str(archive)],
                                check=True, capture_output=True, text=True, timeout=40)
        return archive, result.stdout

    def assert_incomplete(self, mode):
        archive, output = self.capture(mode)
        self.assertTrue(output.startswith("ERROR\n"), output)
        if zipfile.is_zipfile(archive):
            with zipfile.ZipFile(archive) as data:
                self.assertNotIn("review.json", data.namelist())
        return output

    def test_direct_and_qnet_exports_have_exact_bytes_and_matching_hashes(self):
        for mode in ("normal", "remote"):
            archive, output = self.capture(mode)
            self.assertTrue(output.startswith("OK\n"), output)
            with zipfile.ZipFile(archive) as data:
                self.assertEqual(data.namelist(), ["firmware/HmiMain3D", "firmware/libAppFramework.A.so", "firmware/libCoreFramework.A.so", "review.json"])
                manifest = json.loads(data.read("review.json"))
                self.assertTrue(manifest["archive_complete"])
                self.assertFalse(manifest["native_compatibility_verified"])
                self.assertFalse(manifest["recovery_verified"])
                report = manifest["hu_report"]
                hashes = []
                for entry, record in zip(manifest["archive_files"], report["firmware"]):
                    contents = data.read(entry)
                    self.assertEqual(len(contents), 64)
                    self.assertEqual(contents[:6], b"\x7fELF\x01\x01")
                    digest = hashlib.sha256(contents).hexdigest()
                    self.assertEqual(record["sha256"], digest)
                    hashes.append(digest)
                self.assertEqual(report["fingerprint"], hashlib.sha256(("\n".join(hashes)+"\n").encode()).hexdigest())
                self.assertEqual(report["states"]["snapshot_atomic"], "false")

    def test_changed_metadata_bad_elf_read_errors_and_bounds_do_not_mark_completion(self):
        for mode in ("changed", "bad-elf", "short", "oversize", "read-exit", "symlink", "owner"):
            self.assert_incomplete(mode)

    def test_cancel_before_completion_never_writes_completion_manifest(self):
        for mode in ("cancel", "late-cancel"):
            self.assert_incomplete(mode)

    def test_no_enet_fails_before_any_remote_command(self):
        output = self.assert_incomplete("no-enet")
        self.assertIn("READS=0", output)
        self.assertIn("COMMANDS=0", output)

    def test_full_destination_is_not_success(self):
        self.assert_incomplete("write-fail")

    def test_total_read_budget_stops_before_third_file(self):
        output = self.assert_incomplete("total-limit")
        self.assertIn("total read limit", output)
        self.assertIn("READS=2", output)


if __name__ == "__main__":
    unittest.main()
