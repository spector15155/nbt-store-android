"""Parse the store-readiness frame without contacting a vehicle."""
import json
import subprocess
import tempfile
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
DRIVER = r'''
package dev.nbt.workbench;
public final class StoreReadinessDriver {
    public static void main(String[] args) throws Exception {
        String sample = new String(System.in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
        if ("plan".equals(args[0])) {
            StoreReadiness parsed = StoreReadiness.parse(sample);
            System.out.print(StoreReadiness.plan("test", "2026-11-13T00:00:00Z", "{\"schema\":\"hu\"}", parsed.json()));
        } else if ("error".equals(args[0])) {
            System.out.print(StoreReadiness.errorJson("failed at 10.1.2.3"));
        } else {
            StoreReadiness parsed = StoreReadiness.parse(sample);
            System.out.print(parsed.json());
            System.err.print(parsed.summary());
        }
    }
}
'''
SAMPLE = """NBTPM-STORE-READY-1
node=hu-omap
tool=mount /bin/mount
tool=pidin unavailable
path=/fs/sda0=present
ls_line=/opt lrwxrwxrwx 1 0 0 /opt -> /fs/sda0/opt
df_line=/fs/sda0 /dev/hd0t177 100 10 90 10% /fs/sda0
mount_line=/dev/hd0 on /fs/sda0 type qnx6 (ro)
usb=umass0
safe=umass0 present
package=umass0/Demo
usb_count=1
plugin=NbtAad
plugin_count=1
opt=hmi
opt_count=1
hook_path=/opt/conn/bin/start_webserver.sh
hook_status=present
hook_tile=yes
hook_casella=no
hook_manager=no
hook_lines=2
proc=12 HmiMain3D
mount_line=peer 10.1.2.3 aa:bb:cc:dd:ee:ff
END-NBTPM-STORE-READY
"""


class StoreReadinessTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.classes = tempfile.TemporaryDirectory()
        cls.addClassCleanup(cls.classes.cleanup)
        driver = Path(cls.classes.name) / "StoreReadinessDriver.java"
        driver.write_text(DRIVER, encoding="utf-8")
        subprocess.run(["javac", "-encoding", "UTF-8", "-d", cls.classes.name, str(driver),
                        str(ROOT / "app/src/main/java/dev/nbt/workbench/StoreReadiness.java")],
                       check=True, capture_output=True, text=True)

    def run_parser(self, mode, sample):
        return subprocess.run(["java", "-cp", self.classes.name, "dev.nbt.workbench.StoreReadinessDriver", mode],
                              input=sample, capture_output=True, text=True, check=True)

    def test_report_redacts_addresses_and_keeps_facts(self):
        result = self.run_parser("parse", SAMPLE)
        report = json.loads(result.stdout)
        self.assertEqual(report["schema"], "NBTPM-STORE-READY-1")
        self.assertTrue(report["collection_complete"])
        self.assertFalse(report["native_compatibility_verified"])
        self.assertFalse(report["boot_integration_verified"])
        self.assertEqual(report["tools"]["pidin"], "unavailable")
        self.assertEqual(report["paths"]["/fs/sda0"], "present")
        self.assertIn("umass0", report["usb"])
        self.assertEqual(report["plugins"], ["NbtAad"])
        self.assertIn("hook_status=present", report["hooks"])
        self.assertNotIn("10.1.2.3", result.stdout)
        self.assertNotIn("aa:bb:cc:dd:ee:ff", result.stdout.lower())
        self.assertIn("[ip]", result.stdout)
        self.assertIn("[mac]", result.stdout)
        self.assertIn("Missing tools: pidin", result.stderr)

    def test_plan_wraps_firmware_report_without_approving_it(self):
        result = self.run_parser("plan", SAMPLE)
        plan = json.loads(result.stdout)
        self.assertEqual(plan["schema"], "NBTPM-STORE-PLAN-1")
        self.assertEqual(plan["hu_report"]["schema"], "hu")
        self.assertFalse(plan["recovery_verified"])
        self.assertEqual(plan["readiness"]["node"], "hu-omap")

    def test_error_json_is_incomplete(self):
        result = self.run_parser("error", "")
        report = json.loads(result.stdout)
        self.assertFalse(report["collection_complete"])
        self.assertEqual(report["error"], "failed at [ip]")


if __name__ == "__main__":
    unittest.main()
