"""Execute actual generated RAM scripts against a temporary tree, never real /dev/shmem or HU."""
import hashlib
import os
from pathlib import Path
import shlex
import subprocess
import tempfile
import unittest

ROOT=Path(__file__).resolve().parents[1]
QNX_UNSET='''qnx_unset() {
  [ "$#" = 1 ] && [ "$1" = LD_PRELOAD ] || return 95
  [ "${LD_PRELOAD+x}" = x ] || return 1
  command unset LD_PRELOAD
}
'''
DRIVER='''package dev.nbt.workbench; public final class RamScriptDriver { public static void main(String[] a){var t=new RecoveryRamTarget("a".repeat(32),false,a[1],Integer.parseInt(a[2]));System.out.print(switch(a[0]){case "create"->t.create();case "upload"->t.upload();case "readback"->t.readback();case "run"->t.run();default->t.cleanup();});}}'''


class RamScriptTests(unittest.TestCase):
    target_class="RecoveryRamTarget"
    ram_prefix="nbtpm-probe-"
    @classmethod
    def setUpClass(cls):
        cls.build=tempfile.TemporaryDirectory();cls.addClassCleanup(cls.build.cleanup)
        source=Path(cls.build.name)/"RamScriptDriver.java";source.write_text(DRIVER.replace("RecoveryRamTarget",cls.target_class))
        subprocess.run(["javac","-d",cls.build.name,str(source),str(ROOT/("app/src/main/java/dev/nbt/workbench/"+cls.target_class+".java")),
                        str(ROOT/"app/src/main/java/dev/nbt/workbench/BootstrapPreflight.java")],check=True,capture_output=True)

    def setUp(self):
        self.temp=tempfile.TemporaryDirectory();self.addCleanup(self.temp.cleanup);self.root=Path(self.temp.name)
        self.shell=r"C:\Program Files\Git\usr\bin\sh.exe" if os.name=="nt" else "/bin/sh"
        self.posix=subprocess.run([r"C:\Program Files\Git\usr\bin\cygpath.exe","-u",str(self.root)],check=True,capture_output=True,text=True).stdout.strip() if os.name=="nt" else str(self.root)
        (self.root/"dev/shmem").mkdir(parents=True);self.bin=self.root/"bin";self.bin.mkdir()
        (self.bin/"uname").write_text('#!/bin/sh\ncase "$1" in -s) echo QNX;; -n) echo hu-omap;; esac\n',newline="\n")
        (self.bin/"id").write_text('#!/bin/sh\necho "id is unavailable on this HU" >&2\nexit 99\n',newline="\n")
        (self.bin/"pidin").write_text('''#!/bin/sh
[ "$#" = 4 ] && [ "$1" = -p ] && [ "$3" = -F ] && [ "$4" = '%a %W' ] || exit 91
echo 'pid uid'
case "${PROBE_PIDIN_MODE-ok}" in
  failed) exit 7;;
  missing) exit 0;;
  foreign) echo "999999999 0";;
  malformed) echo "$2 root";;
  extra) echo "$2 0 unexpected";;
  conflicting) echo "$2 0"; echo "$2 42";;
  *) echo "$2 ${PROBE_TEST_UID-0}";;
esac
''',newline="\n")
        (self.bin/"ls").write_text('''#!/bin/sh
/bin/ls "$@" | /usr/bin/awk '{ $3=0; if(ENVIRON["PROBE_WINDOWS_MODES"]=="1") { mode="600"; if($NF !~ /[.]claim$/) { getline mode < ENVIRON["PROBE_MODE_FILE"]; close(ENVIRON["PROBE_MODE_FILE"]) } $1=(mode=="700"?"-rwx------":"-rw-------") } if(ENVIRON["PROBE_TEST_N"]=="1")sub(/^-/,"n",$1); if(ENVIRON["PROBE_BAD_OWNER"]=="1")$3=42; print }'
''',newline="\n")
        # NTFS/Git synthesizes execute bits from a shebang and does not model umask/chmod like QNX.
        # Keep that test metadata under explicit fixture control; native tests use real POSIX metadata.
        (self.bin/"chmod").write_text('#!/bin/sh\n/bin/chmod "$@" || exit $?\nif [ "${PROBE_WINDOWS_MODES-0}" = 1 ]; then echo "$1" > "$PROBE_MODE_FILE"; fi\n',newline="\n")
        for p in self.bin.iterdir():p.chmod(0o755)
        self.payload=b"#!/bin/sh\necho SIMULATED-DIAGNOSTIC-ONLY\n# enough padding to exceed fifty-two bytes\n"
        self.sha=hashlib.sha256(self.payload).hexdigest()
        self.path=self.root/"dev/shmem"/(self.ram_prefix+"a"*32);self.claim=self.path.with_name(self.path.name+".claim")

    def invoke(self,phase,input=None,**environment):
        modefile=self.root/"mode.txt"
        if phase=="create" and modefile.exists():modefile.unlink()
        command=subprocess.run(["java","-cp",self.build.name,"dev.nbt.workbench.RamScriptDriver",phase,self.sha,str(len(self.payload))],check=True,capture_output=True,text=True).stdout
        script=shlex.split(command)[2]
        script=script.replace("PATH=/proc/boot:/bin:/usr/bin:/sbin:/usr/sbin",f"PATH='{self.posix}/bin':/bin:/usr/bin")
        script=script.replace("/dev",self.posix+"/dev")
        # QNX ksh reports failure when unsetting an already absent parameter.
        script=QNX_UNSET+script.replace("unset LD_PRELOAD","qnx_unset LD_PRELOAD")
        if environment.pop("PROBE_PRELOAD_REFUSE",False):
            script='LD_PRELOAD=\nreadonly LD_PRELOAD\n'+script
        if environment.pop("PROBE_DEBUG_OUTPUT_REFUSE",False):
            script='LD_DEBUG_OUTPUT=\nreadonly LD_DEBUG_OUTPUT\n'+script
        target=self.root/"run.sh";target.write_text(script,newline="\n")
        return subprocess.run([self.shell,self.posix+"/run.sh"],input=input,capture_output=True,env={**os.environ,"PROBE_WINDOWS_MODES":"1" if os.name=="nt" else "0","PROBE_MODE_FILE":self.posix+"/mode.txt",**environment},timeout=10)

    def test_flat_regular_and_qnx_name_special_transfers_run_and_clean_only_owned_files(self):
        for kind in ("0","1"):
            other=self.path.parent/"keep-other-file";other.write_bytes(b"keep")
            for phase,payload in (("create",None),("upload",self.payload)):
                result=self.invoke(phase,payload,PROBE_TEST_N=kind);self.assertEqual(result.returncode,0,result.stderr)
            result=self.invoke("readback",PROBE_TEST_N=kind);self.assertEqual(result.returncode,0,result.stderr);self.assertEqual(result.stdout,self.payload)
            result=self.invoke("run",PROBE_TEST_N=kind);self.assertEqual(result.returncode,0,result.stderr);self.assertIn(b"SIMULATED-DIAGNOSTIC-ONLY",result.stdout)
            result=self.invoke("cleanup",PROBE_TEST_N=kind);self.assertEqual(result.returncode,0,result.stderr)
            self.assertFalse(self.path.exists());self.assertFalse(self.claim.exists());self.assertEqual(other.read_bytes(),b"keep")

    def test_existing_files_and_foreign_claims_are_not_overwritten_or_removed(self):
        self.path.write_bytes(b"keep")
        self.assertNotEqual(self.invoke("create").returncode,0)
        self.assertNotEqual(self.invoke("cleanup").returncode,0)
        self.assertEqual(self.path.read_bytes(),b"keep")
        self.claim.write_bytes(b"foreign claim\n");self.claim.chmod(0o600)
        self.assertNotEqual(self.invoke("cleanup").returncode,0)
        self.assertEqual(self.claim.read_bytes(),b"foreign claim\n")

    def test_nonroot_refused_before_creating_any_ram_file(self):
        result=self.invoke("create",PROBE_TEST_UID="42")
        self.assertNotEqual(result.returncode,0)
        self.assertIn(b"NBTPM-RAM-FAIL-1 phase=identity exit=43",result.stderr)
        self.assertFalse(list(self.path.parent.iterdir()))

    def test_failed_missing_or_malformed_pid_credentials_block_ram_writes(self):
        for mode,code in (("failed",42),("missing",44),("foreign",44),("malformed",43),("extra",43),("conflicting",43)):
            with self.subTest(mode=mode):
                result=self.invoke("create",PROBE_PIDIN_MODE=mode)
                self.assertEqual(result.returncode,code,result.stderr)
                self.assertIn(f"NBTPM-RAM-FAIL-1 phase=identity exit={code}".encode(),result.stderr)
                self.assertFalse(list(self.path.parent.iterdir()))

    def test_qnx_unset_semantics_reproduce_silent_failure_and_guard_handles_absence(self):
        environment={key:value for key,value in os.environ.items() if key!="LD_PRELOAD"}
        legacy=subprocess.run([self.shell,"-c",QNX_UNSET+'set -eu\nqnx_unset LD_PRELOAD\necho should-not-run\n'],
                              env=environment,capture_output=True,timeout=10)
        self.assertEqual(legacy.returncode,1)
        self.assertEqual(legacy.stdout,b"")
        self.assertEqual(legacy.stderr,b"")
        # Ensure the real production prefix works with this same stricter unset behavior.
        result=self.invoke("create")
        self.assertEqual(result.returncode,0,result.stderr)
        self.assertIn(b"NBTPM-RAM-CLAIMED-1",result.stdout)
        self.assertEqual(self.invoke("cleanup").returncode,0)

    def test_present_empty_preload_is_cleared_and_unclearable_preload_blocks_writes(self):
        result=self.invoke("create",LD_PRELOAD="")
        self.assertEqual(result.returncode,0,result.stderr)
        self.assertEqual(self.invoke("cleanup",LD_PRELOAD="").returncode,0)
        result=self.invoke("create",PROBE_PRELOAD_REFUSE=True)
        self.assertNotEqual(result.returncode,0)
        self.assertIn(b"NBTPM-RAM-FAIL-1 phase=environment",result.stderr)
        self.assertFalse(list(self.path.parent.iterdir()))

    def test_changed_ownership_blocks_readback_execution_and_cleanup(self):
        self.assertEqual(self.invoke("create").returncode,0)
        self.assertEqual(self.invoke("upload",self.payload).returncode,0)
        for phase in ("readback","run","cleanup"):
            self.assertNotEqual(self.invoke(phase,PROBE_BAD_OWNER="1").returncode,0)
        self.assertEqual(self.path.read_bytes(),self.payload)


if __name__=="__main__":unittest.main()
