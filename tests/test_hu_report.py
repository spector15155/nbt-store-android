import hashlib
import json
import subprocess
import tempfile
import unittest
from pathlib import Path


REPO = Path(__file__).resolve().parents[1]
JAVA_MODEL = REPO / "app/src/main/java/dev/nbt/workbench/HuDiagnosticReport.java"

DRIVER = r'''import dev.nbt.workbench.HuDiagnosticReport;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class HuReportDriver {
    private static final String[] PATHS = {
        "/fs/sda0/opt/hmi/ID5/bin/HmiMain3D",
        "/fs/sda0/opt/hmi/ID5/lib/libAppFramework.A.so",
        "/fs/sda0/opt/hmi/ID5/lib/libCoreFramework.A.so"
    };
    private static final String SHA = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";

    private static List<HuDiagnosticReport.FirmwareFile> files(int count) {
        List<HuDiagnosticReport.FirmwareFile> result = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            result.add(new HuDiagnosticReport.FirmwareFile(PATHS[i], "ok", 100 + i,
                    SHA, 10, 20, 0755, "7f454c46"));
        }
        return result;
    }

    private static void write(HuDiagnosticReport report) throws Exception {
        System.out.write(report.jsonBytes());
        System.out.write('\n');
    }

    public static void main(String[] args) throws Exception {
        if ("full".equals(args[0])) {
            write(new HuDiagnosticReport("1.2", "2026-11-13T00:00:00Z", "QNX", "6.0", "arm",
                    files(3), new LinkedHashMap<>(), new ArrayList<>(), true));
        } else if ("partial".equals(args[0])) {
            write(new HuDiagnosticReport("1", "now", "QNX", "6", "arm", files(1),
                    new LinkedHashMap<>(), new ArrayList<>(List.of("Second file unavailable")), false));
        } else if ("escape".equals(args[0])) {
            String odd = new String(new char[] {'x', (char) 0xd800, 'y'});
            List<String> issues = new ArrayList<>();
            issues.add("quote: \" line\n snowman: \u2603 face: \ud83d\ude42 lone: " + odd);
            write(new HuDiagnosticReport("app\n\"\ud83d\ude42", "now", "QNX", "6", "arm",
                    files(0), new LinkedHashMap<>(), issues, false));
        } else if ("snapshot".equals(args[0])) {
            List<HuDiagnosticReport.FirmwareFile> firmware = files(3);
            Map<String, String> states = new LinkedHashMap<>();
            states.put("ssh", "connected");
            List<String> issues = new ArrayList<>();
            issues.add("initial issue");
            HuDiagnosticReport report = new HuDiagnosticReport("before", "now", "QNX", "6", "arm",
                    firmware, states, issues, true);
            firmware.clear();
            states.put("ssh", "changed");
            issues.set(0, "changed issue");
            write(report);
        }
    }
}'''


class HuReportTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.temp = tempfile.TemporaryDirectory()
        root = Path(cls.temp.name)
        cls.classes = root / "classes"
        cls.classes.mkdir()
        driver = root / "HuReportDriver.java"
        driver.write_text(DRIVER, encoding="utf-8")
        subprocess.run(
            ["javac", "-encoding", "UTF-8", "-d", str(cls.classes), str(JAVA_MODEL), str(driver)],
            check=True,
            capture_output=True,
            text=True,
        )

    @classmethod
    def tearDownClass(cls):
        cls.temp.cleanup()

    @classmethod
    def report(cls, mode):
        result = subprocess.run(
            ["java", "-cp", str(cls.classes), "HuReportDriver", mode],
            check=True,
            capture_output=True,
            text=True,
            encoding="utf-8",
        )
        return json.loads(result.stdout)

    def test_schema_fingerprint_and_compatibility_flags(self):
        report = self.report("full")
        hashes = ["0123456789abcdef" * 4] * 3
        expected = hashlib.sha256(("\n".join(hashes) + "\n").encode("ascii")).hexdigest()
        self.assertEqual(report["schema"], "NBTPM-HU-REPORT-1")
        self.assertEqual(report["fingerprint"], expected)
        self.assertTrue(report["collection_complete"])
        self.assertIs(report["native_compatibility_verified"], False)
        self.assertIs(report["recovery_verified"], False)
        self.assertEqual([f["path"] for f in report["firmware"]], [
            "/fs/sda0/opt/hmi/ID5/bin/HmiMain3D",
            "/fs/sda0/opt/hmi/ID5/lib/libAppFramework.A.so",
            "/fs/sda0/opt/hmi/ID5/lib/libCoreFramework.A.so",
        ])
        for forbidden in ("vin", "mac", "ssh_endpoint", "host_key", "password", "credentials", "raw_remote_output"):
            self.assertNotIn(forbidden, report)

    def test_partial_report_has_no_fingerprint(self):
        report = self.report("partial")
        self.assertFalse(report["collection_complete"])
        self.assertIsNone(report["fingerprint"])
        self.assertIn("Second file unavailable", report["issues"])

    def test_escaping_is_valid_json_with_unicode_and_surrogates(self):
        report = self.report("escape")
        self.assertEqual(report["app_version"], 'app\n"🙂')
        issue = report["issues"][0]
        self.assertIn('quote: " line\n', issue)
        self.assertIn("☃ face: 🙂", issue)
        self.assertIn("\ud800", issue)

    def test_inputs_are_defensively_copied(self):
        report = self.report("snapshot")
        self.assertEqual(report["app_version"], "before")
        self.assertEqual(report["states"], {"ssh": "connected"})
        self.assertEqual(report["issues"], ["initial issue"])
        self.assertEqual(len(report["firmware"]), 3)


if __name__ == "__main__":
    unittest.main()
