"""Validate the real pinned APK asset and reject corrupt metadata/ELF without a HU."""
from pathlib import Path
import subprocess
import tempfile
import unittest

ROOT = Path(__file__).resolve().parents[1]
DRIVER = r'''
package dev.nbt.workbench;
import java.io.*;
import java.nio.*;
import java.nio.file.*;
import java.security.*;
public final class AssetDriver {
 static String hex(byte[] b){StringBuilder s=new StringBuilder();for(byte v:b)s.append(String.format("%02x",v&255));return s.toString();}
 public static void main(String[] args)throws Exception{
  byte[] binary=Files.readAllBytes(Path.of(args[0],"probe.bin"));
  String metadata=Files.readString(Path.of(args[0],"metadata.properties"));
  String mode=args[1];ByteBuffer elf=ByteBuffer.wrap(binary).order(ByteOrder.LITTLE_ENDIAN);
  if(mode.equals("corrupt"))binary[binary.length-1]^=1;
  if(mode.equals("wrong-size"))metadata=metadata.replace("size=", "size=9");
  if(mode.equals("duplicate"))metadata+="size="+binary.length+"\n";
  if(mode.equals("large-metadata"))metadata="x".repeat(513);
  if(mode.equals("oversize"))binary=new byte[1024*1024+1];
  if(mode.startsWith("elf-")){
   int at=elf.getInt(28);
   switch(mode){
    case "elf-dynamic" -> elf.putInt(at,2);
    case "elf-interpreter" -> elf.putInt(at,3);
    case "elf-range" -> {
     int count=Short.toUnsignedInt(elf.getShort(44));
     for(int i=0;i<count;i++)if(elf.getInt(at+i*32)==1){elf.putInt(at+i*32+16,0x7fffffff);break;}
    }
    case "elf-entry" -> elf.putInt(24,0);
    case "elf-headers" -> elf.putInt(28,-4);
    case "elf-machine" -> elf.putShort(18,(short)3);
   }
   metadata="NBTPM-PROBE-ASSET-1\nsha256="+hex(MessageDigest.getInstance("SHA-256").digest(binary))+"\nsize="+binary.length+"\n";
  }
  try{
   var asset=RecoveryProbeBinary.load(new ByteArrayInputStream(binary),new ByteArrayInputStream(metadata.getBytes(java.nio.charset.StandardCharsets.US_ASCII)));
   byte[] copy=asset.bytes();copy[0]=0;
   if(asset.bytes()[0]!=127)throw new AssertionError("Mutable verified payload");
   System.out.print("VERIFIED "+asset.sha256());
  }catch(IOException expected){System.out.print("REJECTED "+expected.getMessage());}
 }
}
'''


class AssetTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.temp = tempfile.TemporaryDirectory()
        cls.addClassCleanup(cls.temp.cleanup)
        cls.directory = Path(cls.temp.name)
        source = cls.directory / "AssetDriver.java"
        source.write_text(DRIVER, encoding="utf-8")
        production = ROOT / "app/src/main/java/dev/nbt/workbench/RecoveryProbeBinary.java"
        subprocess.run(["javac", "-encoding", "UTF-8", "-d", str(cls.directory), str(source), str(production)], check=True, capture_output=True)

    def invoke(self, mode):
        return subprocess.run(["java", "-cp", str(self.directory), "dev.nbt.workbench.AssetDriver",
                               str(ROOT / "app/src/main/assets/recovery"), mode], check=True, capture_output=True, text=True).stdout

    def test_real_bundled_executable_matches_pin_and_is_immutable(self):
        self.assertTrue(self.invoke("normal").startswith("VERIFIED "))

    def test_asset_or_pin_corruption_is_refused(self):
        for mode in ("corrupt", "wrong-size", "duplicate", "large-metadata", "oversize"):
            with self.subTest(mode=mode):
                self.assertTrue(self.invoke(mode).startswith("REJECTED "))

    def test_matching_hash_cannot_bypass_static_arm_layout(self):
        for mode in ("elf-dynamic", "elf-interpreter", "elf-range", "elf-entry", "elf-headers", "elf-machine"):
            with self.subTest(mode=mode):
                self.assertTrue(self.invoke(mode).startswith("REJECTED "))


if __name__ == "__main__":
    unittest.main()
