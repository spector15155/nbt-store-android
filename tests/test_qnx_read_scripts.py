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
        source=source.replace("/fs/sda1",self.posix+"/fs/sda1")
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

    def test_startup_binary_and_empty_configuration_are_fixed_read_only_paths(self):
        library=self.root/"fs/sda0/opt/hmi/ID5/lib/libhmiplugin.so";library.parent.mkdir(parents=True);library.write_bytes(self.payload)
        config=self.root/"fs/sda0/opt/sys/etc/starter.cfg";config.parent.mkdir(parents=True);config.write_bytes(b"")
        before={p.relative_to(self.root) for p in self.root.rglob("*")}
        for index,expected in ((0,self.payload),(9,b"")):
            result=self.run_script("STARTUP_FILE",index)
            self.assertEqual(result.returncode,0,result.stderr)
            self.assertEqual(result.stdout,expected)
            result=self.run_script("STARTUP_METADATA",index)
            self.assertEqual(result.returncode,0,result.stderr)
            self.assertIn(b"NBTPM-FILE-1",result.stdout)
        after={p.relative_to(self.root) for p in self.root.rglob("*")}
        self.assertEqual(after-before,{Path("read.sh")})

    def test_failed_process_inspection_does_not_emit_a_complete_frame(self):
        (self.bin/"pidin").write_text("#!/bin/sh\nexit 7\n",newline="\n")
        (self.bin/"pidin").chmod(0o755)
        result=self.run_script("STARTUP_FACTS",0)
        self.assertEqual(result.returncode,74,result.stderr)
        self.assertNotIn(b"END-NBTPM-STARTUP-PROCESSES",result.stdout)

    def test_discovered_stream_and_most_libraries_are_read_as_exact_binary_files(self):
        for index, path in ((1, "fs/sda0/opt/hmi/ID5/lib/libhmibase.so"),
                            (8, "fs/sda0/opt/sys/lib/libimp_sys_most_base_nbt.cpp-ne.so.17")):
            with self.subTest(path=path):
                target=self.root/path
                target.parent.mkdir(parents=True,exist_ok=True)
                target.write_bytes(self.payload)
                result=self.run_script("STARTUP_FILE",index)
                self.assertEqual(result.returncode,0,result.stderr)
                self.assertEqual(result.stdout,self.payload)
                result=self.run_script("STARTUP_METADATA",index)
                self.assertEqual(result.returncode,0,result.stderr)
                self.assertIn(target.name.encode(),result.stdout)

    def test_missing_manager_is_a_normal_diagnostic_result(self):
        for kind in ("LOGS","STATUS"):
            result=self.run_script(kind)
            self.assertEqual(result.returncode,0,result.stderr)
            self.assertEqual(result.stderr,b"")
            self.assertIn(b"installation is checked separately" if kind=="STATUS" else b"may not be installed yet",result.stdout)

    def test_manager_diagnostics_expose_empty_logs_snapshot_and_only_bluetooth_metadata(self):
        folder=self.root/'fs/sda1/opt/nbtpm';folder.mkdir(parents=True,mode=0o700)
        (folder/'manager.log').write_bytes(b'')
        frame=b'NBTPM-UI-CATALOG-2\n123 bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb 0 0\nEND-NBTPM-UI-CATALOG\n'
        (folder/'ui-catalog').write_bytes(frame)
        result=self.run_script('LOGS');self.assertEqual(result.returncode,0,result.stderr)
        self.assertIn(b'NBTPM-MANAGER-DIAG-2',result.stdout);self.assertIn(frame,result.stdout)
        self.assertIn(b'NBTPM-BT-METADATA-1',result.stdout)
        self.assertEqual((folder/'manager.log').read_bytes(),b'');self.assertEqual((folder/'ui-catalog').read_bytes(),frame)
        source=(self.root/'read.sh').read_text()
        self.assertNotRegex(source,r'(?:cat|dd|head|tail|stty) [^\n]*btspp')
        self.assertNotIn('SppUuidRegister',source)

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

    def make_shell_link(self,target,link):
        link.parent.mkdir(parents=True,exist_ok=True)
        target_posix=self.posix+"/"+str(target.relative_to(self.root)).replace("\\","/")
        link_posix=self.posix+"/"+str(link.relative_to(self.root)).replace("\\","/")
        env=dict(os.environ)
        if os.name=="nt" and target.is_dir():
            env.update(NBTPM_TEST_LINK=str(link),NBTPM_TEST_TARGET=str(target))
            created=subprocess.run(["powershell","-NoProfile","-NonInteractive","-Command",'New-Item -ItemType Junction -Path $env:NBTPM_TEST_LINK -Target $env:NBTPM_TEST_TARGET -ErrorAction Stop | Out-Null'],env=env,capture_output=True)
            if created.returncode!=0:self.skipTest("Windows junction unavailable")
            result=subprocess.run([self.shell,"-c",'test -L "$1"',"link-test",link_posix],capture_output=True)
        else:
            if os.name=="nt":env["MSYS"]="winsymlinks:sys"
            result=subprocess.run([self.shell,"-c",'ln -s "$1" "$2" && test -L "$2"',"link-test",target_posix,link_posix],env=env,capture_output=True)
        if result.returncode!=0:self.skipTest("Shell symlink creation unavailable: "+result.stderr.decode("utf-8","replace"))

    def test_known_var_alias_reads_real_markers_and_logs_without_writes(self):
        state=self.root/"fs/sda1/opt/nbtpm";state.mkdir(parents=True)
        (state/"device.conf").write_text("test-profile")
        (state/"manager.log").write_text("marker from the real log\n")
        self.make_shell_link(self.root/"fs/sda1",self.root/"var")
        result=self.run_script("STATES")
        self.assertEqual(result.returncode,0,result.stderr)
        self.assertIn(b"device_profile=present",result.stdout)
        self.assertIn(b"hmi_arm=absent",result.stdout)
        result=self.run_script("LOGS")
        self.assertEqual(result.returncode,0,result.stderr)
        self.assertIn(b"marker from the real log",result.stdout)
        self.assertEqual((state/"device.conf").read_text(),"test-profile")
        result=self.run_script("PATH_LAYOUT")
        self.assertEqual(result.returncode,0,result.stderr)
        self.assertIn(b"NBTPM-PATH-LAYOUT-1",result.stdout)
        self.assertIn(b"END-NBTPM-PATH-LAYOUT",result.stdout)

    def test_unapproved_var_alias_is_refused(self):
        outside=self.root/"other/opt/nbtpm";outside.mkdir(parents=True)
        (outside/"manager.log").write_text("MUST-NOT-BE-READ")
        (self.root/"fs/sda1").mkdir()
        self.make_shell_link(self.root/"other",self.root/"var")
        result=self.run_script("LOGS")
        self.assertIn(b"unsafe_symlink",result.stdout)
        self.assertNotIn(b"MUST-NOT-BE-READ",result.stdout)

    def test_log_symlink_below_approved_var_root_is_refused(self):
        state=self.root/"fs/sda1/opt/nbtpm";state.mkdir(parents=True)
        outside=self.root/"outside-log";outside.write_text("MUST-NOT-BE-READ")
        self.make_shell_link(self.root/"fs/sda1",self.root/"var")
        self.make_shell_link(outside,state/"manager.log")
        result=self.run_script("LOGS")
        self.assertIn(b"unsafe_symlink",result.stdout)
        self.assertNotIn(b"MUST-NOT-BE-READ",result.stdout)

    def test_state_directory_link_below_approved_var_root_is_refused(self):
        (self.root/"fs/sda1/opt").mkdir(parents=True)
        outside=self.root/"other-state";outside.mkdir()
        (outside/"manager.log").write_text("MUST-NOT-BE-READ")
        self.make_shell_link(self.root/"fs/sda1",self.root/"var")
        self.make_shell_link(outside,self.root/"fs/sda1/opt/nbtpm")
        result=self.run_script("LOGS")
        self.assertIn(b"unsafe_symlink",result.stdout)
        self.assertNotIn(b"MUST-NOT-BE-READ",result.stdout)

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

    def test_installed_plugin_and_helper_reads_are_exact_and_missing_is_not_empty_success(self):
        plugin=self.root/"fs/sda0/opt/hmi/ID5/data/ro/Plugins/NpmManager/libNpmManager.so"
        helper=self.root/"fs/sda0/opt/nbtpm/nbtpm-inspect"
        for path in (plugin,helper):
            path.parent.mkdir(parents=True,exist_ok=True)
            path.write_bytes(b"exact\x00payload\xff")
        for index in (0,5):
            result=self.run_script("INSTALLED_FILE",index)
            self.assertEqual(result.returncode,0,result.stderr)
            self.assertEqual(result.stdout,b"exact\x00payload\xff")
        result=self.run_script("INSTALLED_FILE",1)
        self.assertEqual(result.returncode,71)
        self.assertEqual(result.stdout,b"")
        result=self.run_script("INSTALLATION")
        self.assertEqual(result.returncode,0,result.stderr)
        self.assertIn(b"plugin_install_lock=absent",result.stdout)
        self.assertIn(b"libNpmManager.so",result.stdout)
        self.assertIn(b"END-NBTPM-INSTALLATION",result.stdout)

    def test_hmi_reads_only_request_named_process_and_memory_listing(self):
        pidin=self.bin/"pidin"
        pidin.write_text('#!/bin/sh\n[ "$1" = -p ] && [ "$2" = HmiMain3D ] || exit 91\ncase "$3" in -F) [ "$4" = "%a %n" ] || exit 92; echo "123 /opt/hmi/ID5/bin/HmiMain3D";; memory) echo "libNpmManager.so @40000000 32K";; *) exit 93;; esac\n',newline="\n")
        pidin.chmod(0o755)
        for kind,expected in (("HMI_PROCESS",b"123 /opt/hmi/ID5/bin/HmiMain3D"),("HMI_MEMORY",b"libNpmManager.so @40000000 32K")):
            result=self.run_script(kind)
            self.assertEqual(result.returncode,0,result.stderr)
            self.assertIn(expected,result.stdout)
            self.assertEqual(result.stderr,b"")

    def test_history_is_bounded_and_missing_does_not_fabricate_contents(self):
        result=self.run_script('STORE_HISTORY');self.assertEqual(result.returncode,0,result.stderr)
        self.assertEqual(result.stdout.count(b'state=absent'),8)
        self.assertNotIn(b'BEGIN-CONTENT',result.stdout)
        folder=self.root/'var/opt/nbtpm';folder.mkdir(parents=True)
        marker=folder/'store-unload-attempt';marker.write_bytes(b'historical fixture\n')
        # Model root-owned QNX metadata explicitly on NTFS, then exercise the real shell branches.
        ls=self.bin/'ls';ls.write_text('#!/bin/sh\ncase "$2" in *store-unload-attempt) echo "-rw------- 1 0 0 ${HISTORY_FIXTURE_SIZE-19} Jan 1 2026 $2";; *) exec /bin/ls "$@";; esac\n',newline='\n');ls.chmod(0o755)
        result=self.run_script('STORE_HISTORY');self.assertEqual(result.returncode,0,result.stderr)
        self.assertIn(b'item=store-unload-attempt\nstate=present\nBEGIN-CONTENT\nhistorical fixture\nEND-CONTENT',result.stdout.replace(b'\r\n',b'\n'))
        ls.write_text('#!/bin/sh\ncase "$2" in *store-unload-attempt) echo "-rw------- 1 0 0 4097 Jan 1 2026 $2";; *) exec /bin/ls "$@";; esac\n',newline='\n')
        result=self.run_script('STORE_HISTORY');self.assertEqual(result.returncode,0,result.stderr)
        self.assertIn(b'state=oversized',result.stdout);self.assertNotIn(b'historical fixture',result.stdout)
        self.assertEqual(marker.read_bytes(),b'historical fixture\n')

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
