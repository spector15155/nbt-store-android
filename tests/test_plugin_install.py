"""The five plugin files land next to NbtAad and an existing directory is refused."""
import os
import re
import shutil
import subprocess
import tempfile
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
SOURCE = ROOT / "app/src/main/assets/plugin-install.sh"
OP = "a" * 32
FILES = ["libNpmManager.so", "NpmManager.manifest", "NpmManager.xml",
         "NpmManager_ALL_Texts.zip", "NpmManager_ALL_Images.zip"]


class PluginInstallTests(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.root = Path(self.tmp.name)
        self.bin = self.root / "bin"
        self.bin.mkdir()
        self.shell = r"C:\Program Files\Git\usr\bin\sh.exe" if os.name == "nt" else shutil.which("sh")
        if os.name == "nt":
            shell_root = subprocess.run([r"C:\Program Files\Git\usr\bin\cygpath.exe", "-u", str(self.root)],
                                        text=True, capture_output=True, check=True).stdout.strip()
        else:
            shell_root = str(self.root)
        self.shell_root = shell_root
        src = self.root / "fs/sda0/opt" / f"nbtpm-plugin-{OP}"
        src.mkdir(parents=True)
        for name in FILES:
            (src / name).write_text("fixture " + name)
        aa = self.root / "fs/sda0/opt/hmi/ID5/data/ro/Plugins/NbtAad"
        aa.mkdir(parents=True)
        (aa / "libNbtAad.so").write_text("android-auto")
        (self.root / "dev").mkdir()
        self.put("uname", "if [ \"$1\" = -s ]; then echo QNX; else echo hu-omap; fi")
        self.put("pidin", "printf '%s 0\\n' \"$PPID\"")
        self.put("mount", f"echo \"$*\" >> '{shell_root}/mount.log'\ncase \"$*\" in *' remount ro '*|*' remount,ro '*) [ \"${{FAIL_RO:-0}}\" != 1 ] || exit 1;; esac")
        self.put("sync", ":")
        source = SOURCE.read_text().replace("__OPERATION__", OP).replace("__DIGEST__", "b" * 64)
        for old, token in (("/fs/sda0", "@@SDA@@"), ("/fs", "@@FS@@")):
            source = re.sub(re.escape(old) + r"(?=/|[\s\"';]|$)", token, source)
        source = source.replace("@@SDA@@", shell_root + "/fs/sda0").replace("@@FS@@", shell_root + "/fs")
        self.script = self.root / "install.sh"
        self.script.write_text(source)

    def put(self, name, body):
        path = self.bin / name
        path.write_text("#!/bin/sh\n" + body + "\n")
        path.chmod(0o755)

    def run_install(self, extra_env=None):
        env = os.environ.copy()
        env["PATH"] = str(self.bin) + os.pathsep + r"C:\Program Files\Git\usr\bin" + os.pathsep + env.get("PATH", "")
        if extra_env:
            env.update(extra_env)
        return subprocess.run([self.shell, str(self.script)], env=env, text=True, capture_output=True)

    def test_copies_five_files_and_leaves_android_auto(self):
        result = self.run_install()
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertEqual(result.stdout.strip(), f"PLUGIN_INSTALLED={OP}")
        plugin = self.root / "fs/sda0/opt/hmi/ID5/data/ro/Plugins/NpmManager"
        for name in FILES:
            self.assertEqual((plugin / name).read_text(), "fixture " + name)
        self.assertEqual((self.root / "fs/sda0/opt/hmi/ID5/data/ro/Plugins/NbtAad/libNbtAad.so").read_text(), "android-auto")

    def test_existing_plugin_directory_is_refused(self):
        plugin = self.root / "fs/sda0/opt/hmi/ID5/data/ro/Plugins/NpmManager"
        plugin.mkdir()
        (plugin / "keep").write_text("already there")
        result = self.run_install()
        self.assertNotEqual(result.returncode, 0)
        self.assertEqual((plugin / "keep").read_text(), "already there")

    def test_copy_failure_does_not_expose_a_partial_plugin(self):
        self.put("cp", "case \"$2\" in */publish/NpmManager.manifest) exit 1;; esac\nexec /usr/bin/cp \"$@\"")
        result=self.run_install()
        self.assertNotEqual(result.returncode,0)
        self.assertFalse((self.root/"fs/sda0/opt/hmi/ID5/data/ro/Plugins/NpmManager").exists())
        self.assertFalse((self.root/"fs/sda0/opt/nbtpm-plugin.lock").exists())
        self.assertIn(" remount ro ",(self.root/"mount.log").read_text())
        self.assertEqual((self.root/"fs/sda0/opt/hmi/ID5/data/ro/Plugins/NbtAad/libNbtAad.so").read_text(),"android-auto")

    def test_failed_readonly_restore_retains_lock_and_never_reports_success(self):
        result=self.run_install({"FAIL_RO":"1"})
        self.assertNotEqual(result.returncode,0)
        self.assertNotIn("PLUGIN_INSTALLED=",result.stdout)
        self.assertTrue((self.root/"fs/sda0/opt/nbtpm-plugin.lock").is_dir())
        self.assertIn("phase=readonly-unconfirmed",(self.root/"fs/sda0/opt"/f"nbtpm-plugin-{OP}/install.state").read_text())

    def test_existing_plugin_lock_is_preserved(self):
        lock=self.root/"fs/sda0/opt/nbtpm-plugin.lock";lock.mkdir();(lock/"owner").write_text("previous-operation")
        result=self.run_install()
        self.assertNotEqual(result.returncode,0)
        self.assertEqual((lock/"owner").read_text(),"previous-operation")
        self.assertFalse((self.root/"fs/sda0/opt/hmi/ID5/data/ro/Plugins/NpmManager").exists())

    def test_signal_after_publication_quarantines_only_this_plugin(self):
        self.put("mv", "case \"$2\" in */Plugins/NpmManager) /usr/bin/mv \"$@\" || exit 1; kill -TERM \"$PPID\"; exit 0;; esac\nexec /usr/bin/mv \"$@\"")
        result=self.run_install()
        self.assertNotEqual(result.returncode,0)
        self.assertFalse((self.root/"fs/sda0/opt/hmi/ID5/data/ro/Plugins/NpmManager").exists())
        self.assertTrue((self.root/"fs/sda0/opt"/f"nbtpm-plugin-{OP}/quarantine/libNpmManager.so").is_file())
        self.assertEqual((self.root/"fs/sda0/opt/hmi/ID5/data/ro/Plugins/NbtAad/libNbtAad.so").read_text(),"android-auto")


if __name__ == "__main__":
    unittest.main()
