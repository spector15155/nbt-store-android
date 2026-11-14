"""Run the static final-install script only after rewriting every HU path to a temp tree."""
from pathlib import Path
import os
import re
import shutil
import subprocess
import tempfile
import unittest

ROOT = Path(__file__).resolve().parents[1]
SOURCE = ROOT / "app/src/main/assets/manager-install.sh"
OP = "a" * 32
DIGEST = "b" * 64
FP = "c" * 64
HELPER_FILES = ["bootstrap.npm", "nbtpm-inspect", "nbtpm", "nbtpm-boot-guard"]
PLUGIN_FILES = ["libNpmManager.so", "NpmManager.manifest", "NpmManager.xml",
                "NpmManager_ALL_Texts.zip", "NpmManager_ALL_Images.zip"]


class FinalInstallTests(unittest.TestCase):
    def put_command(self, name, body):
        path = self.bin / name
        path.write_text("#!/bin/sh\n" + body + "\n")
        path.chmod(0o755)

    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory(prefix="nbt-final-install-")
        self.addCleanup(self.tmp.cleanup)
        self.root = Path(self.tmp.name)
        self.bin = self.root / "bin"
        self.bin.mkdir()
        self.log = self.root / "mount.log"
        self.shell = shutil.which("sh")
        if os.name == "nt":
            self.shell = r"C:\Program Files\Git\usr\bin\sh.exe"
            conv = subprocess.run([r"C:\Program Files\Git\usr\bin\cygpath.exe", "-u", str(self.root)],
                                  text=True, capture_output=True, check=True)
            shell_root = conv.stdout.strip()
        else:
            shell_root = str(self.root)
        self.shell_root = shell_root
        self.src = self.root / "fs/sda0/opt" / f"nbtpm-setup-{OP}"
        self.src.mkdir(parents=True)
        (self.root / "dev").mkdir(parents=True, exist_ok=True)
        (self.root / "fs/sda0/opt/hmi/ID5/data/ro/Plugins").mkdir(parents=True)
        (self.root / "var/opt").mkdir(parents=True, exist_ok=True)
        for name in HELPER_FILES + PLUGIN_FILES:
            dest = self.src / name
            if name == "nbtpm-inspect":
                dest.write_text(f"#!/bin/sh\ncase \"$1\" in capabilities) echo 'NBTPM-INSPECT-2 fingerprint readonly';; fingerprint) echo 'Fingerprint (NOT an approval): {FP}';; readonly) echo APP_VOLUME_READ_ONLY;; *) exit 1;; esac\n")
                dest.chmod(0o755)
            else:
                dest.write_text("fixture " + name)
        self.put_command("uname", "if [ \"$1\" = -s ]; then echo QNX; else echo hu-omap; fi")
        self.put_command("pidin", "printf '%s 0\\n' \"$PPID\"")
        self.put_command("mount", f"printf '%s\\n' \"$*\" >> '{self.log}'\n[ \"${{FAIL_RO:-0}}\" != 1 ] || [ \"$3\" != ro ]")
        self.put_command("sync", ":")
        self.install_script = self.root / "install.sh"
        source = SOURCE.read_text().replace("__OPERATION__", OP).replace("__DIGEST__", DIGEST)
        replacements = {"/dev/shmem": "@@SHMEM@@", "/dev": "@@DEV@@",
                        "/fs/sda0": "@@SDA@@", "/fs": "@@FS@@",
                        "/var/opt": "@@VAROPT@@", "/var": "@@VAR@@"}
        for old in sorted(replacements, key=len, reverse=True):
            source = re.sub(re.escape(old) + r"(?=/|[\s\"';]|$)", lambda _: replacements[old], source)
        mapped = {"@@SHMEM@@": shell_root + "/dev/shmem", "@@DEV@@": shell_root + "/dev",
                  "@@SDA@@": shell_root + "/fs/sda0", "@@FS@@": shell_root + "/fs",
                  "@@VAROPT@@": shell_root + "/var/opt", "@@VAR@@": shell_root + "/var"}
        source = re.sub(r"@@(?:SHMEM|DEV|SDA|FS|VAROPT|VAR)@@", lambda m: mapped[m.group()], source)
        self.install_script.write_text(source)

    def run_install(self, extra_env=None):
        env = os.environ.copy()
        git_tools = r"C:\Program Files\Git\usr\bin"
        env["PATH"] = str(self.bin) + os.pathsep + git_tools + os.pathsep + env.get("PATH", "")
        if extra_env:
            env.update(extra_env)
        return subprocess.run([self.shell, str(self.install_script)], cwd=self.root,
                              env=env, text=True, capture_output=True)

    def test_installs_helper_only_and_leaves_plugin_directory_absent(self):
        neighbor = self.root / "fs/sda0/opt/hmi/ID5/data/ro/Plugins/NbtAad"
        neighbor.mkdir()
        (neighbor / "keep").write_text("android-auto")
        result = self.run_install()
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertEqual(result.stdout.strip(), f"INSTALLED_HELPER_ONLY={OP}")
        helper = self.root / "fs/sda0/opt/nbtpm"
        plugin = self.root / "fs/sda0/opt/hmi/ID5/data/ro/Plugins/NpmManager"
        self.assertFalse(plugin.exists())
        self.assertEqual((neighbor / "keep").read_text(), "android-auto")
        probe = self.root / "mode-probe"
        probe.write_text("x")
        probe.chmod(0o600)
        modes_stick = (probe.stat().st_mode & 0o777) == 0o600
        for name in HELPER_FILES:
            target = helper / name
            self.assertEqual(target.read_text(), "fixture " + name) if name != "nbtpm-inspect" else None
            if modes_stick:
                expected_mode = 0o755 if name in {"nbtpm-inspect", "nbtpm", "nbtpm-boot-guard"} else 0o600
                self.assertEqual(target.stat().st_mode & 0o777, expected_mode)
        for name in PLUGIN_FILES:
            self.assertFalse((helper / name).exists())
        self.assertEqual((self.root / "var/opt/nbtpm/device.conf").read_text(),
                         f"NBTPM-DEVICE-1 {FP} deny-local-packages\n")
        receipt = self.root / "var/opt" / f"nbtpm-bootstrap-{OP}.state"
        self.assertEqual(receipt.read_text(),
                         f"NBTPM-INSTALL-1\noperation={OP}\ndigest={DIGEST}\nstatus=helper-only\nplugin=withheld\nhmi_startup=blocked\n")
        self.assertFalse((self.root / "var/opt/nbtpm/volume-uncertain").exists())
        self.assertEqual(self.log.read_text().splitlines()[0], "-o remount rw " + self.shell_root + "/fs/sda0")
        self.assertEqual(self.log.read_text().splitlines()[-1], "-o remount ro " + self.shell_root + "/fs/sda0")

    def test_existing_final_path_refuses_before_remount(self):
        final = self.root / "fs/sda0/opt/nbtpm"
        final.mkdir()
        (final / "keep").write_text("managed elsewhere")
        result = self.run_install()
        self.assertNotEqual(result.returncode, 0)
        self.assertEqual((final / "keep").read_text(), "managed elsewhere")
        self.assertFalse(self.log.exists())

    def test_stale_shared_lock_refuses_and_preserves_it(self):
        lock = self.root / "var/opt/nbtpm-bootstrap.lock"
        lock.mkdir()
        (lock / "owner").write_text("previous")
        result = self.run_install()
        self.assertNotEqual(result.returncode, 0)
        self.assertEqual((lock / "owner").read_text(), "previous")
        self.assertFalse(self.log.exists())

    def test_copy_failure_never_publishes_final_directories(self):
        self.put_command("cp", f"case \"$2\" in */nbtpm-boot-guard) exit 1;; esac\nexec /usr/bin/cp \"$@\"")
        result = self.run_install()
        self.assertNotEqual(result.returncode, 0)
        self.assertFalse((self.root / "fs/sda0/opt/nbtpm").exists())
        self.assertFalse((self.root / "fs/sda0/opt/hmi/ID5/data/ro/Plugins/NpmManager").exists())
        self.assertFalse((self.root / "var/opt/nbtpm/device.conf").exists())
        self.assertFalse((self.root / "var/opt/nbtpm/volume-uncertain").exists())

    def test_existing_transaction_base_does_not_block_a_new_operation(self):
        base = self.root / "fs/sda0/opt/nbtpm-bootstrap"
        old = base / ("b" * 32)
        old.mkdir(parents=True)
        (old / "keep").write_text("previous attempt")
        result = self.run_install()
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertEqual((old / "keep").read_text(), "previous attempt")
        self.assertFalse((self.root / "fs/sda0/opt/hmi/ID5/data/ro/Plugins/NpmManager").exists())

    def test_existing_plugin_directory_refuses_before_remount(self):
        plugin = self.root / "fs/sda0/opt/hmi/ID5/data/ro/Plugins/NpmManager"
        plugin.mkdir()
        (plugin / "keep").write_text("already published")
        result = self.run_install()
        self.assertNotEqual(result.returncode, 0)
        self.assertEqual((plugin / "keep").read_text(), "already published")
        self.assertFalse((self.root / "fs/sda0/opt/nbtpm").exists())
        self.assertFalse(self.log.exists())

    def test_failed_readonly_remount_keeps_uncertainty_and_never_reports_success(self):
        result = self.run_install({"FAIL_RO": "1"})
        self.assertNotEqual(result.returncode, 0)
        self.assertNotIn("INSTALLED_HELPER_ONLY=", result.stdout)
        self.assertTrue((self.root / "var/opt/nbtpm/volume-uncertain").exists())
        self.assertTrue((self.root / "fs/sda0/opt/nbtpm").is_dir())
        self.assertFalse((self.root / "fs/sda0/opt/hmi/ID5/data/ro/Plugins/NpmManager").exists())
        self.assertTrue((self.root / "var/opt/nbtpm-bootstrap.lock").is_dir())

    def test_readonly_probe_is_not_required_for_success(self):
        probe=self.src/'nbtpm-inspect'
        probe.write_text(probe.read_text().replace('readonly) echo APP_VOLUME_READ_ONLY', 'readonly) exit 1; echo APP_VOLUME_READ_ONLY'))
        result=self.run_install()
        self.assertEqual(result.returncode,0,result.stderr)
        self.assertIn('INSTALLED_HELPER_ONLY=',result.stdout)
        self.assertFalse((self.root/'var/opt/nbtpm/volume-uncertain').exists())

    def test_old_kit_refused_before_mount_or_lock(self):
        probe=self.src/'nbtpm-inspect'
        probe.write_text(probe.read_text().replace('NBTPM-INSPECT-2 fingerprint readonly','OLD-INSPECTOR'))
        result=self.run_install()
        self.assertNotEqual(result.returncode,0)
        self.assertFalse(self.log.exists())
        self.assertFalse((self.root/'var/opt/nbtpm-bootstrap.lock').exists())
        self.assertFalse((self.root/'fs/sda0/opt/nbtpm').exists())

    def test_signal_after_helper_rename_rolls_back_owned_directory(self):
        self.put_command('mv', 'case "$2" in */nbtpm) /usr/bin/mv "$@" || exit 1; kill -TERM "$PPID"; exit 0;; esac\nexec /usr/bin/mv "$@"')
        result=self.run_install()
        self.assertNotEqual(result.returncode,0)
        self.assertFalse((self.root/'fs/sda0/opt/nbtpm').exists())
        self.assertFalse((self.root/'fs/sda0/opt/hmi/ID5/data/ro/Plugins/NpmManager').exists())
        self.assertFalse((self.root/'var/opt/nbtpm/device.conf').exists())
        self.assertTrue((self.root/'fs/sda0/opt/nbtpm-bootstrap'/OP/'quarantine-helper').is_dir())

    def test_signal_after_profile_rename_removes_only_own_profile(self):
        self.put_command('mv', 'case "$2" in */device.conf) /usr/bin/mv "$@" || exit 1; kill -TERM "$PPID"; exit 0;; esac\nexec /usr/bin/mv "$@"')
        result=self.run_install()
        self.assertNotEqual(result.returncode,0)
        self.assertFalse((self.root/'var/opt/nbtpm/device.conf').exists())
        self.assertFalse((self.root/'fs/sda0/opt/nbtpm').exists())


if __name__ == "__main__":
    unittest.main()
