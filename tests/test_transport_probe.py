"""Production SSH transfer/controller with a synthetic endpoint; never a HU."""
import os
from pathlib import Path
import subprocess
import tempfile
import unittest
import test_recovery_probe as shared

ROOT=shared.ROOT
JAVA=shared.JAVA
SESSION=shared.SESSION.replace("RecoverySession","TransportSession")
start=SESSION.index('     String[] keys={')
end=SESSION.index('return;',start)+len('return;')
SESSION=SESSION[:start]+r'''
     String[] keys={"status","stage","attached","subscriptions","device_seen","device","comm_seen","comm","registry_seen","last_id","last_type","last_capacity","last_size","last_cursor","last_error","targets"};
     String[] values={"complete","attributes","1","1","1","258","1","2","1","3221225473","514","128","8","0","0","1"};
     if(mode.equals("timeout"))values[0]="timeout";
     if(mode.equals("bad-number"))values[5]="65536";
     if(mode.equals("bad-bounds"))values[12]="129";
     if(mode.equals("duplicate"))values[15]="2";
     if(mode.equals("loader-failure")){values[0]="adapter_failed";values[1]="dlopen";for(int i=2;i<values.length;i++)values[i]="0";error.write("DSI library open failed: Library cannot be found\n".getBytes());}
     emit(mode.equals("old-schema")?"NBTPM-MANUAL-DISCOVERY-1\n":"NBTPM-MANUAL-DISCOVERY-2\n");for(int i=0;i<keys.length;i++)emit(keys[i]+"="+values[i]+"\n");
     if(!mode.equals("loader-failure"))emit(mode.equals("bad-target")?"target=65535,255\n":"target=257,1\n");
     if(mode.equals("duplicate"))emit("target=257,1\n");
     if(mode.equals("long-stderr"))error.write(("synthetic-loader-trace\n".repeat(1500)+"FINAL-MISSING-DEPENDENCY.so\n").getBytes());
     emit("load_requests="+(mode.equals("bad-frame")?"1":"0")+"\npersistent_writes_requested=0\nstartup_approved=0\nEND-NBTPM-MANUAL-DISCOVERY\n");return;
'''+SESSION[end:]
DRIVER=shared.DRIVER.replace("RecoveryDriver","TransportDriver").replace("RecoverySession","TransportSession").replace("RecoveryProbe","TransportProbe")
DRIVER=DRIVER.replace("byte[] bytes=payload();","byte[] bytes=java.nio.file.Files.readAllBytes(java.nio.file.Path.of(args[1]));")
FRAME_DRIVER=r'''
package dev.nbt.workbench;
public final class TransportFrameDriver {
 public static void main(String[] args)throws Exception {
  String frame=java.nio.file.Files.readString(java.nio.file.Path.of(args[0]));
  try{var f=TransportProbe.parse(frame);System.out.println("OK|"+f.get("device")+"|"+f.get("comm")+"|"+f.get("targets"));}
  catch(java.io.IOException refused){System.out.println("REFUSED");}
 }
}
'''


class TransportProbeTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.temp=tempfile.TemporaryDirectory();cls.addClassCleanup(cls.temp.cleanup);directory=Path(cls.temp.name)
        jar=next((ROOT/".gradle-user/caches/modules-2/files-2.1/com.github.mwiede/jsch/0.2.26").rglob("jsch-0.2.26.jar"))
        cls.classpath=os.pathsep.join((str(directory),str(jar)));sources=[]
        for name,body in {**shared.STUBS,"TransportSession":SESSION,"TransportDriver":DRIVER,"TransportFrameDriver":FRAME_DRIVER}.items():
            path=directory/(name+".java");path.write_text(body,encoding="utf-8");sources.append(path)
        sources.extend(JAVA/(name+".java") for name in ("SshClient","MemorySummary","EthernetAccess","StagingTarget","RecoveryRamTarget","TransportRamTarget","TransportProbeBinary","TransportProbe","BootstrapPreflight","StoreStartPermission","QnxReadCommands","Commands","SshHostTrust","SshTrustRepository"))
        compiled=subprocess.run(["javac","-encoding","UTF-8","-cp",cls.classpath,"-d",str(directory),*map(str,sources)],capture_output=True)
        if compiled.returncode:raise AssertionError(compiled.stderr.decode("utf-8","replace"))

    def invoke(self,mode):
        return subprocess.run(["java","-cp",self.classpath,"dev.nbt.workbench.TransportDriver",mode,
                               str(ROOT/"app/src/main/assets/manual/discovery.bin")],check=True,capture_output=True,text=True).stdout

    def test_verified_discovery_runs_once_and_cleans_without_startup_approval(self):
        text=self.invoke("normal")
        self.assertIn("COUNTS 1 1 1",text)
        self.assertIn("HMIControl candidates: 1",text)
        self.assertIn("startup_approved=0",text)
        self.assertIn("RAM cleanup: confirmed",text)

    def test_corrupt_or_oversized_readback_is_never_executed(self):
        for mode in ("corrupt","oversize"):
            text=self.invoke(mode);self.assertIn("COUNTS 1 0 1",text);self.assertIn("did not complete",text)

    def test_unknown_execution_completion_is_not_retried_or_deleted(self):
        self.assertIn("COUNTS 1 1 0",self.invoke("unknown-exit"))
        self.assertIn("COUNTS 1 0 0",self.invoke("cancel"))

    def test_invalid_frame_or_exit_never_becomes_discovery_success(self):
        for mode in ("bad-frame","bad-exit","bad-number","bad-target","duplicate","bad-bounds","old-schema"):
            text=self.invoke(mode);self.assertIn("did not complete",text);self.assertNotIn("attributes received",text)

    def test_timeout_and_failed_cleanup_remain_visible(self):
        self.assertIn("Service discovery: timeout",self.invoke("timeout"))
        self.assertIn("RAM cleanup: unconfirmed",self.invoke("cleanup-fail"))

    def test_loader_failure_is_named_and_cleanup_is_still_confirmed(self):
        text=self.invoke("loader-failure")
        self.assertIn("adapter_failed at dlopen",text)
        self.assertIn("Library cannot be found",text)
        self.assertIn("RAM cleanup: confirmed",text)
        self.assertIn("COUNTS 1 1 1",text)
        self.assertNotIn("attributes received",text)

    def test_invalid_elf_is_refused_before_ssh(self):
        text=self.invoke("bad-elf");self.assertIn("REJECTED",text);self.assertIn("COUNTS 0 0 0",text)

    def test_long_loader_trace_retains_final_error_within_log_entry_budget(self):
        text=self.invoke("long-stderr")
        self.assertIn("FINAL-MISSING-DEPENDENCY.so",text)
        self.assertIn("diagnostics shortened; final lines retained",text)
        self.assertLess(len(text),16*1024)

    def parse_frame(self,text):
        path=Path(self.temp.name)/"frame.txt";path.write_text(text,encoding="ascii")
        return subprocess.run(["java","-cp",self.classpath,"dev.nbt.workbench.TransportFrameDriver",str(path)],
                              check=True,capture_output=True,text=True).stdout.strip()

    def test_actual_hu_frame_with_raw_comm_one_is_accepted_as_discovery_only(self):
        text=(ROOT/"tests/fixtures/manual-discovery-ipc-complete.txt").read_text(encoding="ascii")
        self.assertEqual(self.parse_frame(text),"OK|8192|1|1")
        self.assertIn("target=8219,1\n",text)
        self.assertIn("startup_approved=0\n",text)

    def test_actual_frame_does_not_accept_activation_claims_broadcast_or_bad_bounds(self):
        text=(ROOT/"tests/fixtures/manual-discovery-ipc-complete.txt").read_text(encoding="ascii")
        for old,new in (("startup_approved=0","startup_approved=1"),("load_requests=0","load_requests=1"),
                        ("target=8219,1","target=65535,1"),("last_size=440","last_size=513")):
            with self.subTest(field=old):self.assertEqual(self.parse_frame(text.replace(old,new)),"REFUSED")


if __name__=="__main__":unittest.main()
