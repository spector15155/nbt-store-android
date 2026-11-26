"""Check the agent, embedded installer, native kit and TLS notice as one APK unit."""
from pathlib import Path
import hashlib,struct,unittest
ROOT=Path(__file__).resolve().parents[1];ASSETS=ROOT/'app/src/main/assets'
class CompanionAssetTests(unittest.TestCase):
 def test_agent_and_embedded_installer_match_apk_pins(self):
  raw=(ASSETS/'companion/agent.bin').read_bytes();metadata=(ASSETS/'companion/metadata.properties').read_text();installer=(ASSETS/'store-install/installer.bin').read_bytes()
  self.assertEqual(raw[:7],b'\x7fELF\1\1\1');self.assertEqual(struct.unpack_from('<HH',raw,16),(2,40));self.assertLessEqual(len(raw),8*1024*1024)
  for row in ['sha256='+hashlib.sha256(raw).hexdigest(),'size='+str(len(raw)),'installer.sha256='+hashlib.sha256(installer).hexdigest(),'max.lease.seconds=1800']:self.assertIn(row,metadata)
  self.assertIn(installer,raw)
  for marker in [b'NBTPMB01',b'NbtStoreDebug',b'f861b20a-c7b1-4cf3-8908-59b049a1b8d0',b'bt-agent.lock',b'NBTPM-BT-LEASE-1',b'commit-intent']:
   self.assertIn(marker,raw)
  self.assertIn((ASSETS/'store-install/kit.sha256').read_text().strip().encode(),raw)
  self.assertGreater((ASSETS/'companion/MBEDTLS-LICENSE.txt').stat().st_size,500)
 def test_launcher_has_no_automatic_agent_service_or_boot_receiver(self):
  xml=(ROOT/'app/src/main/AndroidManifest.xml').read_text();self.assertNotIn('<service',xml);self.assertNotIn('<receiver',xml);self.assertNotIn('BOOT_COMPLETED',xml)
  self.assertRegex(xml,r'<activity android:name="\.CompanionActivity" android:exported="true">');self.assertIn('<activity android:name=".MainActivity" android:exported="false"/>',xml)
 def test_store_lifecycle_helper_matches_its_pin_and_current_kit(self):
  raw=(ASSETS/'store-lifecycle/lifecycle.bin').read_bytes();metadata=(ASSETS/'store-lifecycle/metadata.properties').read_text()
  self.assertEqual(raw[:7],b'\x7fELF\1\1\1');self.assertEqual(struct.unpack_from('<HH',raw,16),(2,40));self.assertLessEqual(len(raw),1024*1024)
  self.assertIn('sha256='+hashlib.sha256(raw).hexdigest(),metadata);self.assertIn('size='+str(len(raw)),metadata)
  for command in [b'enable-store-autostart',b'disable-store-autostart',b'remove-store',b'review-store-receipt']:
   self.assertIn(command,raw)
  self.assertIn((ASSETS/'store-install/kit.sha256').read_text().strip().encode(),raw)
if __name__=='__main__':unittest.main()
