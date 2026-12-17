"""Check shipped bytes, native/ZIP pins and startup policy as one release unit."""
from pathlib import Path
import hashlib, re, unittest, zipfile

ROOT=Path(__file__).resolve().parents[1]
ASSETS=ROOT/'app/src/main/assets'
class StoreInstallerAssetTests(unittest.TestCase):
 def test_native_installer_and_zip_have_the_same_exact_kit_identity(self):
    digest=(ASSETS/'store-install/kit.sha256').read_text().strip()
    binary=(ASSETS/'store-install/installer.bin').read_bytes()
    with zipfile.ZipFile(ASSETS/'store/manager.zip') as z:
        self.assertEqual(hashlib.sha256(z.read('bootstrap.npm')).hexdigest(),digest)
        self.assertIn(b'<autoStart>no</autoStart>',z.read('NpmManager.manifest'))
        header=(ROOT.parent/'nbt-plugin-manager/src/store_install_pins.hpp').read_text()
        names=re.search(r'storeNames\[\]=\{(.*?)\}',header).group(1)
        hashes=re.search(r'storeHashes\[\]=\{(.*?)\}',header).group(1)
        for name,sha in zip(re.findall(r'"([^"]+)"',names),re.findall(r'"([^"]+)"',hashes)):
            self.assertEqual(hashlib.sha256(z.read(name)).hexdigest(),sha)
    self.assertIn(digest.encode(),binary)
    for marker in [b'NBTPM-STORE-INSTALL-1',b'/proc/%u/as',b'store-install-attempt',b'load-intent']:
        self.assertIn(marker,binary)
    metadata=(ASSETS/'store-install/metadata.properties').read_text()
    self.assertIn('sha256='+hashlib.sha256(binary).hexdigest(),metadata)
    self.assertIn('size='+str(len(binary)),metadata)
 def test_shipped_store_contains_the_browser_not_the_old_button_screen(self):
    with zipfile.ZipFile(ASSETS/'store/manager.zip') as z:
        self.assertIn(b'ui-catalog',z.read('nbtpm'))
        from xml.etree import ElementTree
        root=ElementTree.fromstring(z.read('NpmManager.xml'))
        rows=root.findall(".//hmiState[@id='10']/components/button[@imageModel]")
        self.assertEqual(len(rows),32)

if __name__=='__main__':unittest.main()
