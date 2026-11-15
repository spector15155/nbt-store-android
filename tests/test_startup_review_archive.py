"""Production startup export against a finite fake SSH endpoint, never a vehicle."""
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
import java.nio.charset.*;
import java.util.*;
final class SshClient {
 record Result(int exitCode,String output,String stderr){}
 String mode;long generation;int commands,reads;int[] metadata=new int[QnxReadCommands.STARTUP_FILES.length];
 SshClient(String mode){this.mode=mode;}
 long generation(){return generation;}
 boolean isEthernetConnection(){return !mode.equals("no-enet");}
 boolean remote(){return mode.equals("remote");}
 boolean exists(int i){return !mode.equals("missing") && (i==0 || i==9 || i==10);}
 byte[] data(int i){
  if(i==10)return new byte[0];
  if(i==9)return mode.equals("bad-text")?new byte[]{(byte)255}:"HMI=/opt/hmi/bin/zipped/HmiMain3D\nsecret=SECRET\n".getBytes(StandardCharsets.UTF_8);
  byte[] b=new byte[64];b[0]=127;b[1]='E';b[2]='L';b[3]='F';b[4]=1;b[5]=1;b[18]=40;
  if(mode.equals("bad-elf"))b[18]=3;return b;
 }
 Result execute(String command,byte[] input,int timeout){
  commands++;if(input!=null || timeout<1 || timeout>15000)throw new AssertionError("Unexpected input/timeout");
  if(command.equals(BootstrapPreflight.NODE_PROBE))return new Result(0,"QNX\n"+(mode.equals("wrong-node")?"hu-omap;touch /x":remote()?"hu-jacinto":"hu-omap"),"");
  if(!QnxReadCommands.allowed(command,false) || QnxReadCommands.allowed(command,true))throw new AssertionError("Unexpected command or unbounded binary read");
  if(command.equals(QnxReadCommands.entryStartupCommand()))return new Result(0,"process arguments SECRET","");
  for(int i=0;i<QnxReadCommands.STARTUP_FACT_NAMES.length;i++)if(command.equals(QnxReadCommands.command(remote(),QnxReadCommands.Kind.STARTUP_FACTS,i)))
   return new Result(mode.equals("missing-fact")?73:0,"fixed facts SECRET","");
  for(int i=0;i<metadata.length;i++)if(command.equals(QnxReadCommands.command(remote(),QnxReadCommands.Kind.STARTUP_METADATA,i))){
   metadata[i]++;
   if(!exists(i))return new Result(71,"status=absent","");
   if(mode.equals("symlink") && i==0)return new Result(71,"status=unsafe_symlink","");
   long size=mode.equals("size") && i==0?17L*1024*1024:data(i).length;
   int uid=mode.equals("owner")&&i==0?1:0;
   String type=mode.equals("special")&&i==0?"nrwxr-xr-x":"-rwxr-xr-x";
   String clock=mode.equals("changed")&&i==0&&metadata[i]>1?"11:01":"11:00";
   if(mode.equals("late-cancel")&&i==0&&metadata[i]>1)generation++;
   return new Result(0,"NBTPM-FILE-1\n"+type+" 1 "+uid+" 0 "+size+" Nov 14 "+clock+" "+QnxReadCommands.STARTUP_FILES[i]+"\nEND-NBTPM-FILE\n","");
  }
  throw new AssertionError("Unexpected command");
 }
 Result streamRead(String command,OutputStream out,long limit,int timeout)throws Exception{
  if(!QnxReadCommands.allowed(command,true) || timeout<1 || timeout>30000)throw new AssertionError("Wrong binary policy");
  for(int i=0;i<metadata.length;i++)if(command.equals(QnxReadCommands.command(remote(),QnxReadCommands.Kind.STARTUP_FILE,i))){
   if(!exists(i) || limit!=Math.max(1,data(i).length))throw new AssertionError("Read outside declared bounds");
   reads++;if(mode.equals("cancel"))generation++;
   byte[] bytes=data(i);out.write(bytes,0,mode.equals("short")?bytes.length-1:bytes.length);
   if(mode.equals("oversize"))out.write(1);
   return new Result(mode.equals("read-exit")?72:0,"","");
  }
  throw new AssertionError("Unexpected read");
 }
}
public final class StartupDriver {
 public static void main(String[] args)throws Exception{
  SshClient ssh=new SshClient(args[0]);
  try(OutputStream file=new FileOutputStream(args[1])){
   OutputStream target=args[0].equals("full")?new OutputStream(){public void write(int b)throws IOException{throw new IOException("disk full");}}:file;
   try{
    String summary=StartupReviewArchive.write(ssh,0,target,"test",s->{},s->s.replace("SECRET","[REDACTED]"));
    target.write(new byte[0]);System.out.println("OK\n"+summary);
   }catch(Exception e){System.out.println("ERROR\n"+e.getMessage());}
  }
  System.out.println("READS="+ssh.reads+" COMMANDS="+ssh.commands);
 }
}
'''


class StartupArchiveTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.temp = tempfile.TemporaryDirectory()
        cls.addClassCleanup(cls.temp.cleanup)
        cls.classes = Path(cls.temp.name)
        source = cls.classes / "StartupDriver.java"
        source.write_text(DRIVER, encoding="utf-8")
        names = ("StartupReviewArchive", "QnxReadCommands", "ShellReportReader", "HuDiagnosticReport", "BootstrapPreflight")
        result = subprocess.run(["javac", "-encoding", "UTF-8", "-d", str(cls.classes), str(source),
                                 *(str(JAVA / (name + ".java")) for name in names)], capture_output=True, text=True)
        if result.returncode:
            raise AssertionError(result.stderr)

    def collect(self, mode):
        path = self.classes / (mode + ".zip")
        output = subprocess.run(["java", "-cp", str(self.classes), "dev.nbt.workbench.StartupDriver", mode, str(path)],
                                capture_output=True, text=True, check=True).stdout
        return path, output

    def test_direct_and_qnet_exports_include_hashes_redacted_text_and_honest_gaps(self):
        for mode in ("normal", "remote"):
            with self.subTest(mode=mode):
                path, output = self.collect(mode)
                self.assertTrue(output.startswith("OK\n"), output)
                with zipfile.ZipFile(path) as archive:
                    self.assertEqual(archive.namelist()[-1], "review.json")
                    review = json.loads(archive.read("review.json"))
                    self.assertTrue(review["archive_complete"])
                    self.assertFalse(review["all_checks_available"])
                    self.assertFalse(review["hu_writes_requested"])
                    self.assertFalse(review["recovery_verified"])
                    self.assertEqual(review["copied_files"], 3)
                    self.assertEqual(len(review["records"]), 22)
                    for record in review["records"]:
                        if "entry" in record:
                            data = archive.read(record["entry"])
                            self.assertNotIn(b"SECRET", data)
                            self.assertEqual(record["export_sha256"], hashlib.sha256(data).hexdigest())
                            if record["kind"] == "file":
                                self.assertEqual(record["export_size"], len(data))
                                if record["path"].endswith("starter.cfg") and record["source_size"]:
                                    self.assertNotEqual(record["source_sha256"], record["export_sha256"])

    def test_missing_optional_files_and_failed_facts_are_visible(self):
        for mode in ("missing", "missing-fact"):
            path, output = self.collect(mode)
            self.assertTrue(output.startswith("OK\n"), output)
            with zipfile.ZipFile(path) as archive:
                review = json.loads(archive.read("review.json"))
                self.assertGreater(review["unavailable_items"], 0)
                self.assertFalse(review["all_checks_available"])

    def test_untrusted_or_unrecognized_files_are_never_exported_as_valid(self):
        for mode, status in (("owner", "metadata_refused"), ("special", "metadata_refused"), ("size", "metadata_refused"),
                             ("symlink", "unsafe_symlink"), ("bad-elf", "unexpected_elf"), ("bad-text", "unexpected_text_encoding")):
            with self.subTest(mode=mode):
                path, output = self.collect(mode)
                self.assertTrue(output.startswith("OK\n"), output)
                with zipfile.ZipFile(path) as archive:
                    records = json.loads(archive.read("review.json"))["records"]
                    self.assertTrue(any(r["status"] == status and "entry" not in r for r in records))

    def test_failed_or_changed_stream_and_cancellation_never_write_completion(self):
        for mode in ("changed", "short", "oversize", "read-exit", "cancel", "late-cancel", "full", "wrong-node"):
            with self.subTest(mode=mode):
                path, output = self.collect(mode)
                self.assertTrue(output.startswith("ERROR\n"), output)
                if zipfile.is_zipfile(path):
                    with zipfile.ZipFile(path) as archive:
                        self.assertNotIn("review.json", archive.namelist())

    def test_no_enet_means_no_remote_commands(self):
        _, output = self.collect("no-enet")
        self.assertTrue(output.startswith("ERROR\n"), output)
        self.assertIn("READS=0 COMMANDS=0", output)


if __name__ == "__main__":
    unittest.main()
