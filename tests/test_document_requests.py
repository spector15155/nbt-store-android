import re
import unittest
from pathlib import Path


class DocumentRequests(unittest.TestCase):
    def test_owner_backup_cannot_select_a_release(self):
        source = (Path(__file__).resolve().parents[1] /
                  "app/src/main/java/dev/nbt/workbench/CompanionActivity.java").read_text(encoding="utf-8")
        codes = re.findall(r"\b([A-Z_]+)\s*=\s*(5[0-9]{2})\b", source)
        self.assertIn("EXPORT_OWNER", dict(codes))
        self.assertIn("PICK_RELEASE", dict(codes))
        self.assertEqual(len(codes), len(set(value for _, value in codes)), codes)
