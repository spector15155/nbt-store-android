"""Run the discovery-specific RAM commands against a temporary filesystem."""
import test_recovery_ram_scripts as shared
import hashlib
import unittest

class TransportRamTests(shared.RamScriptTests):
    target_class="TransportRamTarget"
    ram_prefix="nbtpm-transport-"

    @classmethod
    def setUpClass(cls):
        original=shared.DRIVER
        try:
            shared.DRIVER=original.replace('case "run"->', 'case "review"->t.runStoreReview(123);case "after"->t.runStoreAfterReview(123);case "run"->')
            super().setUpClass()
        finally:shared.DRIVER=original

    def test_review_then_install_uses_same_verified_executable(self):
        self.payload=b'#!/bin/sh\n# production fixed argument fixture, no actual installation\necho "$@"\n'
        self.sha=hashlib.sha256(self.payload).hexdigest()
        self.assertEqual(self.invoke("create").returncode,0)
        self.assertEqual(self.invoke("upload",self.payload).returncode,0)
        result=self.invoke("review");self.assertEqual(result.returncode,0,result.stderr)
        self.assertEqual(result.stdout.strip(),b'review-store '+b'a'*32+b' 123')
        result=self.invoke("after");self.assertEqual(result.returncode,0,result.stderr)
        self.assertEqual(result.stdout.strip(),b'install-store '+b'a'*32+b' 123')
        self.assertEqual(self.invoke("cleanup").returncode,0)

    def test_loader_environment_is_fixed_and_trace_stays_in_stderr(self):
        self.payload=b'''#!/bin/sh
[ "$LD_LIBRARY_PATH" = '/boot/lib:/lib:/usr/lib:/fs/sda0/opt/sys/lib' ] || exit 81
[ "$DL_DEBUG" = libs ] || exit 82
[ "${LD_DEBUG_OUTPUT+x}" != x ] || exit 83
echo ENVIRONMENT-CHECKED
'''
        self.sha=hashlib.sha256(self.payload).hexdigest()
        self.assertEqual(self.invoke("create").returncode,0)
        self.assertEqual(self.invoke("upload",self.payload).returncode,0)
        destination=self.root/"must-not-be-written"
        result=self.invoke("run",LD_LIBRARY_PATH=".:/untrusted",LD_DEBUG_OUTPUT=str(destination))
        self.assertEqual(result.returncode,0,result.stderr)
        self.assertEqual(result.stdout.strip(),b"ENVIRONMENT-CHECKED")
        self.assertIn(b"NBTPM-TRANSPORT-LOADER-1",result.stderr)
        self.assertFalse(destination.exists())
        self.assertEqual(self.invoke("cleanup").returncode,0)

    def test_readonly_trace_destination_blocks_execution(self):
        self.assertEqual(self.invoke("create").returncode,0)
        self.assertEqual(self.invoke("upload",self.payload).returncode,0)
        result=self.invoke("run",PROBE_DEBUG_OUTPUT_REFUSE=True)
        self.assertNotEqual(result.returncode,0)
        self.assertNotIn(b"SIMULATED-DIAGNOSTIC-ONLY",result.stdout)
        self.assertIn(b"phase=loader_environment",result.stderr)
        self.assertEqual(self.invoke("cleanup").returncode,0)

class RegistrationRamTests(TransportRamTests):
    target_class="TransportRamTarget"
    ram_prefix="nbtpm-transport-"

    @classmethod
    def setUpClass(cls):
        # Exercise the same ownership/readback/cleanup boundaries with the other fixed argv.
        original=shared.DRIVER
        try:
            shared.DRIVER=original.replace('t.run()','t.runRegistration()')
            super().setUpClass()
        finally:shared.DRIVER=original

    def test_registration_uses_only_fixed_argument(self):
        self.payload=b'''#!/bin/sh
[ "$#" = 1 ] && [ "$1" = register-check ] || exit 81
echo REGISTRATION-ARGV-CHECKED
'''
        self.sha=hashlib.sha256(self.payload).hexdigest()
        self.assertEqual(self.invoke("create").returncode,0)
        self.assertEqual(self.invoke("upload",self.payload).returncode,0)
        result=self.invoke("run");self.assertEqual(result.returncode,0,result.stderr)
        self.assertEqual(result.stdout.strip(),b"REGISTRATION-ARGV-CHECKED")
        self.assertEqual(self.invoke("cleanup").returncode,0)

class VersionRamTests(TransportRamTests):
    target_class="TransportRamTarget"
    ram_prefix="nbtpm-transport-"

    @classmethod
    def setUpClass(cls):
        original=shared.DRIVER
        try:
            shared.DRIVER=original.replace('t.run()','t.runVersion()')
            super().setUpClass()
        finally:shared.DRIVER=original

    def test_version_uses_only_fixed_argument(self):
        self.payload=b'''#!/bin/sh
[ "$#" = 1 ] && [ "$1" = version-check ] || exit 81
echo VERSION-ARGV-CHECKED
'''
        self.sha=hashlib.sha256(self.payload).hexdigest()
        self.assertEqual(self.invoke("create").returncode,0)
        self.assertEqual(self.invoke("upload",self.payload).returncode,0)
        result=self.invoke("run");self.assertEqual(result.returncode,0,result.stderr)
        self.assertEqual(result.stdout.strip(),b"VERSION-ARGV-CHECKED")
        self.assertEqual(self.invoke("cleanup").returncode,0)

if __name__=="__main__":unittest.main()
