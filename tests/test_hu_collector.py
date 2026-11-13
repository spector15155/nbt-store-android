import hashlib
import json
import os
import subprocess
import tempfile
import unittest
from pathlib import Path


ANDROID = Path(__file__).resolve().parents[1]
JAVA = ANDROID / "app/src/main/java/dev/nbt/workbench"
FIXTURES = Path(__file__).resolve().parent / "report-fixtures"


def find_jsch_jar():
    cache = ANDROID / ".gradle-user/caches/modules-2/files-2.1/com.github.mwiede/jsch/0.2.26"
    matches = list(cache.rglob("jsch-0.2.26.jar"))
    if not matches:
        raise unittest.SkipTest("cached JSch 0.2.26 jar is unavailable")
    return matches[0]


def expected_payload(index):
    data = bytearray(64)
    data[0:6] = b"\x7fELF\x01\x01"
    data[18] = 40
    marker = f"SYNTHETIC-FIRMWARE-CONTENT-{index}".encode("ascii")
    data[24 : 24 + min(len(marker), len(data) - 24)] = marker[: len(data) - 24]
    return bytes(data)


class HuCollectorTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.temp = tempfile.TemporaryDirectory()
        cls.classes = Path(cls.temp.name) / "classes"
        cls.classes.mkdir()
        jsch = find_jsch_jar()
        sources = [
            JAVA / "HuReportCollector.java",
            JAVA / "HuDiagnosticReport.java",
            JAVA / "BootstrapPreflight.java",
            *FIXTURES.rglob("*.java"),
        ]
        subprocess.run(
            ["javac", "-encoding", "UTF-8", "-cp", str(jsch), "-d", str(cls.classes), *map(str, sources)],
            check=True,
            capture_output=True,
            text=True,
        )
        cls.classpath = os.pathsep.join((str(cls.classes), str(jsch)))

    @classmethod
    def tearDownClass(cls):
        cls.temp.cleanup()

    @classmethod
    def invoke(cls, scenario="normal", node="hu-omap"):
        result = subprocess.run(
            ["java", "-cp", cls.classpath, "dev.nbt.workbench.HuReportCollectorDriver", scenario, node],
            check=True,
            capture_output=True,
            text=True,
            encoding="utf-8",
            timeout=15,
        )
        output = {"meta": {}}
        for line in result.stdout.splitlines():
            parts = line.split("\t", 2)
            if parts[0] == "REPORT":
                output["report"] = json.loads(parts[1])
            elif parts[0] == "ERROR":
                output["error"] = parts[1:]
            elif parts[0] == "META":
                output["meta"][parts[1]] = __import__("base64").b64decode(parts[2]).decode("utf-8")
        return output

    def test_hashes_exact_files_and_runs_only_read_only_probe_commands(self):
        result = self.invoke()
        report = result["report"]
        expected_paths = [
            "/fs/sda0/opt/hmi/ID5/bin/HmiMain3D",
            "/fs/sda0/opt/hmi/ID5/lib/libAppFramework.A.so",
            "/fs/sda0/opt/hmi/ID5/lib/libCoreFramework.A.so",
        ]
        hashes = [hashlib.sha256(expected_payload(i)).hexdigest() for i in range(3)]
        fingerprint = hashlib.sha256(("\n".join(hashes) + "\n").encode("ascii")).hexdigest()
        self.assertEqual([f["path"] for f in report["firmware"]], expected_paths)
        self.assertEqual([f["sha256"] for f in report["firmware"]], hashes)
        self.assertTrue(all(f["status"] == "ok" for f in report["firmware"]))
        self.assertEqual(report["fingerprint"], fingerprint)
        self.assertEqual(result["meta"]["commands"].split("\x1f"), ["uname -s; uname -n", "/bin/sh -s"])
        self.assertEqual(result["meta"]["inputs"].split("\x1e"), ["", "uname -s\nuname -r\nuname -m\n"])
        self.assertEqual(result["meta"]["gets"].split("\x1f"), expected_paths)
        self.assertEqual(result["meta"]["disconnected"], "true")
        self.assertNotIn("SYNTHETIC-FIRMWARE-CONTENT", json.dumps(report))
        self.assertEqual(report["target_node"], "hu-omap")
        self.assertTrue(report["read_only_collection"])
        self.assertFalse(report["writes_performed_by_collector"])

    def test_symlink_firmware_is_refused_before_content_read(self):
        result = self.invoke("symlink")
        report = result["report"]
        self.assertIsNone(report["fingerprint"])
        self.assertEqual(report["firmware"][1]["status"], "unavailable")
        gets = result["meta"]["gets"].split("\x1f")
        self.assertNotIn("/fs/sda0/opt/hmi/ID5/lib/libAppFramework.A.so", gets)

    def test_changed_metadata_invalidates_firmware_hash_set(self):
        report = self.invoke("changed")["report"]
        self.assertIsNone(report["fingerprint"])
        self.assertEqual(report["firmware"][0]["status"], "unavailable")
        self.assertEqual(report["firmware"][1]["status"], "ok")

    def test_generation_change_discards_report(self):
        result = self.invoke("cancel")
        self.assertNotIn("report", result)
        self.assertEqual(result["error"][0], "InterruptedIOException")
        self.assertEqual(result["meta"]["disconnected"], "true")

    def test_unavailable_sftp_is_partial_and_raw_errors_are_not_exported(self):
        result = self.invoke("sftpUnavailable")
        report = result["report"]
        serialized = json.dumps(report)
        self.assertIsNone(report["fingerprint"])
        self.assertFalse(report["collection_complete"])
        self.assertIn("sftp_collection_unavailable_or_timed_out", report["issues"])
        self.assertNotIn("PRIVATE-SFTP-ERROR-MARKER", serialized)

    def test_unrecognized_runtime_output_is_not_copied_into_report(self):
        report = self.invoke("runtimeSecret")["report"]
        serialized = json.dumps(report)
        self.assertEqual(report["release"], "unavailable")
        self.assertIn("runtime_identification_unavailable_or_unrecognized", report["issues"])
        self.assertNotIn("VIN-9f8180", serialized)
        self.assertNotIn("PRIVATE-MARKER", serialized)

    def test_jacinto_routes_shell_and_sftp_through_omap(self):
        result = self.invoke("normal", "hu-jacinto")
        self.assertEqual(result["meta"]["commands"].split("\x1f"), [
            "uname -s; uname -n", "on -f /net/hu-omap/ /bin/sh -s"
        ])
        report = result["report"]
        self.assertEqual(len(report["firmware"]), 3)
        self.assertIsNotNone(report["fingerprint"])
        self.assertTrue(all(path.startswith("/net/hu-omap/") for path in result["meta"]["lstats"].split("\x1f")))
        self.assertTrue(all(path.startswith("/net/hu-omap/") for path in result["meta"]["gets"].split("\x1f")))


if __name__ == "__main__":
    unittest.main()
