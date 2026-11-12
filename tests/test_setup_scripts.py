"""Exercise the emitted production publish script in temporary POSIX trees only.

Usage: python3 tests/test_setup_scripts.py build/setup-tests/publish.sh
Generate that script using ManagerSetupTest first. No mount/reboot/network calls.
"""
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest

script = Path(sys.argv.pop(1)).read_text()
PAYLOAD = ['bootstrap.npm','nbtpm-inspect','nbtpm','nbtpm-boot-guard','libNpmManager.so',
           'NpmManager.manifest','NpmManager.xml','NpmManager_ALL_Texts.zip','NpmManager_ALL_Images.zip']


class PublishTests(unittest.TestCase):
    def setUp(self):
        self.temp=tempfile.TemporaryDirectory(prefix='nbt-setup-fixture-')
        self.addCleanup(self.temp.cleanup)
        self.root=Path(self.temp.name)
        self.ram=self.root/'dev/shmem'/('nbtpm-setup-'+'a'*32)
        self.ram.mkdir(parents=True)
        (self.root/'var/opt').mkdir(parents=True)
        self.dest=self.root/'var/opt'/('nbtpm-stage-'+'a'*32)
        for name in PAYLOAD:(self.ram/name).write_text('fixture '+name)

    def run_publish(self):
        # Root only these fixed filesystem literals; fixtures never use live HU paths.
        body=script.replace('/var',str(self.root)+'/var').replace('/dev',str(self.root)+'/dev')
        prefix='uname() { if [ "$1" = -s ]; then echo QNX; else echo hu-omap; fi; }\nsync() { :; }\n'
        return subprocess.run(['sh','-c',prefix+body],text=True,capture_output=True)

    def test_stages_all_files_inactive_and_nonexecutable(self):
        result=self.run_publish()
        self.assertEqual(result.returncode,0,result.stderr)
        self.assertEqual(result.stdout.strip(),'STAGED_INACTIVE='+'a'*32)
        for name in PAYLOAD:
            self.assertEqual((self.dest/name).read_bytes(),(self.ram/name).read_bytes())
            self.assertEqual((self.dest/name).stat().st_mode & 0o777,0o600)
        self.assertIn('activation=blocked',(self.dest/'state.txt').read_text())

    def test_never_replaces_existing_destination(self):
        self.dest.mkdir();(self.dest/'keep').write_text('keep')
        self.assertNotEqual(self.run_publish().returncode,0)
        self.assertEqual((self.dest/'keep').read_text(),'keep')

    def test_missing_or_symlink_input_does_not_publish(self):
        (self.ram/'nbtpm').unlink()
        self.assertNotEqual(self.run_publish().returncode,0)
        self.assertFalse(self.dest.exists())
        (self.ram/'nbtpm').symlink_to(self.ram/'nbtpm-inspect')
        self.assertNotEqual(self.run_publish().returncode,0)
        self.assertFalse(self.dest.exists())

    def test_interrupted_previous_staging_is_not_reused(self):
        incoming=Path(str(self.dest)+'.incoming');incoming.mkdir()
        (incoming/'keep').write_text('evidence')
        self.assertNotEqual(self.run_publish().returncode,0)
        self.assertEqual((incoming/'keep').read_text(),'evidence')
        self.assertFalse(self.dest.exists())


if __name__=='__main__':unittest.main()
