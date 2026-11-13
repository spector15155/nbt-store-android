"""Run fixed diagnostic scripts against a temporary filesystem with a fake QNX uname."""
import os
from pathlib import Path
import re
import subprocess
import tempfile
import unittest

ROOT=Path(__file__).resolve().parents[1]
DRIVER=r'''
package dev.nbt.workbench;
public final class ReadScriptDriver {
    public static void main(String[] args){System.out.print(QnxReadCommands.script(QnxReadCommands.Kind.valueOf(args[0]),Integer.parseInt(args[1])));}
}
'''


class ReadScriptTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.classes=tempfile.TemporaryDirectory();cls.addClassCleanup(cls.classes.cleanup)
        driver=Path(cls.classes.name)/"ReadScriptDriver.java";driver.write_text(DRIVER)
        subprocess.run(["javac","-encoding","UTF-8","-d",cls.classes.name,str(driver),str(ROOT/"app/src/main/java/dev/nbt/workbench/QnxReadCommands.java")],check=True,capture_output=True)

    def setUp(self):
        self.storage=tempfile.TemporaryDirectory();self.addCleanup(self.storage.cleanup)
        self.root=Path(self.storage.name)
        self.shell=r"C:\Program Files\Git\usr\bin\sh.exe" if os.name=="nt" else "/bin/sh"
        if os.name=="nt":
            self.posix=subprocess.run([r"C:\Program Files\Git\usr\bin\cygpath.exe","-u",str(self.root)],check=True,capture_output=True,text=True).stdout.strip()
        else:self.posix=str(self.root)
        self.bin=self.root/"test-bin";self.bin.mkdir()
        (self.bin/"uname").write_text("#!/bin/sh\ncase \"$1\" in -s) echo QNX;; -n) echo hu-omap;; -r) echo 6.5.0;; -m) echo TI-OMAP5432-uEVM;; -p) echo armle;; *) exit 1;; esac\n",newline="\n")
        (self.bin/"uname").chmod(0o755)
        self.firmware=self.root/"fs/sda0/opt/hmi/ID5/bin/HmiMain3D";self.firmware.parent.mkdir(parents=True)
        self.payload=bytearray(64);self.payload[:6]=b"\x7fELF\x01\x01";self.payload[18]=40
        self.firmware.write_bytes(self.payload)

    def script(self,kind,index=0):
        source=subprocess.run(["java","-cp",self.classes.name,"dev.nbt.workbench.ReadScriptDriver",kind,str(index)],check=True,capture_output=True,text=True).stdout
        source=source.replace("PATH=/proc/boot:/bin:/usr/bin:/sbin:/usr/sbin",f"PATH='{self.posix}/test-bin':/bin:/usr/bin")
        source=source.replace("/fs/sda0",self.posix+"/fs/sda0").replace("'/fs'","'"+self.posix+"/fs'")
        source=source.replace("/var/opt",self.posix+"/var/opt").replace("'/var'","'"+self.posix+"/var'")
        source=re.sub(r"(?<!sda0)/opt/conn", self.posix+"/opt/conn", source)
        source=source.replace("'/opt'", "'"+self.posix+"/opt'")
        source=source.replace("/mnt", self.posix+"/mnt")
        # Reproduce the HU shell where printf is neither a builtin nor an executable.
        source='printf() { echo "printf unavailable" >&2; return 126; }\n'+source
        target=self.root/"read.sh";target.write_text(source,encoding="utf-8",newline="\n")
        return self.posix+"/read.sh"

    def run_script(self,kind,index=0):
        return subprocess.run([self.shell,self.script(kind,index)],capture_output=True,timeout=10)

    def test_runtime_and_syntax_are_valid(self):
        result=self.run_script("RUNTIME")
        self.assertEqual(result.returncode,0,result.stderr)
        self.assertEqual(result.stderr,b"")
        self.assertEqual(result.stdout.replace(b"\r\n",b"\n"),b"NBTPM-RUNTIME-1\nos=QNX\nrelease=6.5.0\nmachine=TI-OMAP5432-uEVM\nprocessor=armle\nEND-NBTPM-RUNTIME\n")

    def test_regular_firmware_is_streamed_exactly(self):
        result=self.run_script("FILE")
        self.assertEqual(result.returncode,0,result.stderr)
        self.assertEqual(result.stdout,self.payload)
        metadata=self.run_script("METADATA")
        self.assertEqual(metadata.returncode,0,metadata.stderr)
        self.assertEqual(metadata.stderr,b"")
        self.assertIn(b"NBTPM-FILE-1",metadata.stdout)

    def test_symlink_is_refused_before_read(self):
        target=self.root/"outside.bin";target.write_bytes(b"MUST-NOT-BE-READ")
        self.firmware.unlink()
        # ln works on Git's POSIX layer too; force a real symlink rather than its copy fallback.
        if os.name=="nt":
            try:self.firmware.symlink_to(target)
            except OSError:self.skipTest("Windows symlink creation is unavailable")
        else:self.firmware.symlink_to(target)
        result=self.run_script("FILE")
        self.assertNotEqual(result.returncode,0)
        self.assertEqual(result.stdout,b"")

    def test_missing_manager_is_a_normal_diagnostic_result(self):
        for kind in ("LOGS","STATUS"):
            result=self.run_script(kind)
            self.assertEqual(result.returncode,0,result.stderr)
            self.assertEqual(result.stderr,b"")
            self.assertIn(b"may not be installed yet",result.stdout)

    def test_missing_plugin_directory_is_reported_without_printf(self):
        result=self.run_script("INVENTORY")
        self.assertEqual(result.returncode,0,result.stderr)
        self.assertEqual(result.stderr,b"")
        self.assertIn(b"Plugin directory: absent",result.stdout)

    def test_marker_scan_does_not_create_files(self):
        before={p.relative_to(self.root) for p in self.root.rglob("*")}
        result=self.run_script("STATES")
        after={p.relative_to(self.root) for p in self.root.rglob("*")}
        self.assertEqual(result.returncode,0,result.stderr)
        self.assertEqual(result.stderr,b"")
        self.assertIn(b"pending_transaction=absent",result.stdout)
        self.assertEqual(after-before,{Path("read.sh")})

    def test_store_readiness_reads_usb_and_boot_marker_without_writing(self):
        plugins=self.root/"fs/sda0/opt/hmi/ID5/data/ro/Plugins/NbtAad"
        plugins.mkdir(parents=True)
        usb=self.root/"mnt/umassTEST/nbt-packages/Demo"
        usb.mkdir(parents=True)
        (self.root/"mnt/umassTEST/NBT_SAFE_MODE").write_text("stop\n",encoding="ascii")
        hook=self.root/"opt/conn/bin/start_webserver.sh"
        hook.parent.mkdir(parents=True)
        hook.write_text("#! /bin/sh\nnbt-aa-tile hook\n",encoding="ascii",newline="\n")
        for path in (plugins,usb,hook.parent,self.root/"mnt",self.root/"opt",self.root/"opt/conn"):
            path.mkdir(parents=True,exist_ok=True)
            path.chmod(0o755)
        before={p.relative_to(self.root) for p in self.root.rglob("*")}
        script=self.script("STORE")
        source=Path(self.root/"read.sh").read_text(encoding="utf-8")
        self.assertNotIn("remount",source)
        result=subprocess.run([self.shell,script],capture_output=True,timeout=15)
        after={p.relative_to(self.root) for p in self.root.rglob("*")}
        self.assertEqual(result.returncode,0,result.stderr.decode("utf-8","replace")+"\n"+result.stdout.decode("utf-8","replace"))
        self.assertEqual(result.stderr,b"")
        text=result.stdout.replace(b"\r\n",b"\n").decode("utf-8")
        self.assertIn("NBTPM-STORE-READY-1\n",text)
        self.assertIn("node=hu-omap\n",text)
        self.assertIn("usb=umassTEST\n",text)
        self.assertIn("safe=umassTEST present\n",text)
        self.assertIn("package=umassTEST/Demo\n",text)
        self.assertIn("plugin=NbtAad\n",text)
        self.assertIn("hook_tile=yes\n",text)
        self.assertIn("END-NBTPM-STORE-READY\n",text)
        self.assertNotIn("nbt-aa-tile hook",text)
        self.assertEqual(after-before,{Path("read.sh")})

    def test_launcher_probe_lists_no_bodies_when_tools_are_missing(self):
        result=self.run_script("LAUNCHER")
        self.assertEqual(result.returncode,0,result.stderr)
        self.assertEqual(result.stderr,b"")
        text=result.stdout.replace(b"\r\n",b"\n").decode("utf-8")
        self.assertIn("NBTPM-LAUNCHER-1\n",text)
        self.assertIn("pidin=unavailable\n",text)
        self.assertIn("hits=",text)
        self.assertIn("END-NBTPM-LAUNCHER\n",text)


if __name__=="__main__":unittest.main()
