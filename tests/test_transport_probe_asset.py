"""Verify the APK-pinned dynamic discovery asset and its loader; never execute it."""
import hashlib
import importlib.util
from pathlib import Path
import subprocess
import tempfile
import unittest

ROOT=Path(__file__).resolve().parents[1]
ASSET=ROOT/"app/src/main/assets/manual"
spec=importlib.util.spec_from_file_location("build_transport_probe",ROOT/"tools/build_transport_probe_asset.py")
builder=importlib.util.module_from_spec(spec);spec.loader.exec_module(builder)
DRIVER=r'''
package dev.nbt.workbench;
import java.io.*;import java.nio.*;import java.nio.file.*;import java.security.*;
public class AssetDriver {
 public static void main(String[] args)throws Exception {
  byte[] bytes=Files.readAllBytes(Path.of(args[0]));String metadata=Files.readString(Path.of(args[1]));
  String mode=args[2];
  if(mode.equals("hash"))bytes[bytes.length-1]^=1;
  if(mode.equals("interpreter")){
   ByteBuffer b=ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);int ph=b.getInt(28),count=Short.toUnsignedInt(b.getShort(44));
   for(int i=0;i<count;i++)if(b.getInt(ph+i*32)==3)bytes[b.getInt(ph+i*32+4)]='X';
   StringBuilder sha=new StringBuilder();for(byte v:MessageDigest.getInstance("SHA-256").digest(bytes))sha.append(String.format("%02x",v&255));
   metadata="NBTPM-TRANSPORT-ASSET-1\nsha256="+sha+"\nsize="+bytes.length+"\n";
  }
  try{var verified=TransportProbeBinary.load(new ByteArrayInputStream(bytes),new ByteArrayInputStream(metadata.getBytes(java.nio.charset.StandardCharsets.US_ASCII)));
   byte[] copy=verified.bytes();copy[0]=0;if(verified.bytes()[0]!=127)throw new AssertionError("Mutable verified asset");
   System.out.println("OK");
  }catch(IOException refused){System.out.println("REFUSED");}
 }
}
'''


class TransportAssetTests(unittest.TestCase):
    def test_registered_asset_is_separate_pinned_and_not_a_generic_unloader(self):
        raw=(ASSET/'registered.bin').read_bytes();source=self.folder/'nbtpm-registered-start';source.write_bytes(raw)
        out=self.folder/'registered';builder.build(source,out,registered=True)
        self.assertEqual((out/'registered.bin').read_bytes(),raw)
        self.assertFalse((out/'load.bin').exists())
        for marker in (b'fbf96a078cfb92ba1dccdd0e1ac98565651a40890ee45450e3fea74df82408f2',b'NBTPM-REGISTERED-ATTEMPT-1\n'):
            source.write_bytes(raw.replace(marker,b'X'*len(marker)))
            with self.assertRaisesRegex(ValueError,'missing'):builder.build(source,self.folder/'refused-registered',registered=True)
        source.write_bytes(raw+b'registerDevCtrls')
        with self.assertRaisesRegex(ValueError,'Forbidden'):builder.build(source,self.folder/'refused-registered',registered=True)

    @classmethod
    def setUpClass(cls):
        cls.temp=tempfile.TemporaryDirectory();cls.addClassCleanup(cls.temp.cleanup);cls.folder=Path(cls.temp.name)
        source=cls.folder/"AssetDriver.java";source.write_text(DRIVER)
        subprocess.run(["javac","-encoding","UTF-8","-d",str(cls.folder),str(source),
                        str(ROOT/"app/src/main/java/dev/nbt/workbench/TransportProbeBinary.java")],check=True,capture_output=True)

    def test_pinned_asset_metadata_and_builder_agree(self):
        raw=(ASSET/"discovery.bin").read_bytes()
        expected=f"NBTPM-TRANSPORT-ASSET-1\nsha256={hashlib.sha256(raw).hexdigest()}\nsize={len(raw)}\n"
        self.assertEqual((ASSET/"metadata.properties").read_text(),expected)
        source=self.folder/"nbtpm-manual-discovery";source.write_bytes(raw)
        out=self.folder/"rebuilt";builder.build(source,out)
        self.assertEqual((out/"discovery.bin").read_bytes(),raw)
        self.assertEqual((out/"metadata.properties").read_text(),expected)

    def test_loader_refuses_hash_changes_and_wrong_interpreter_even_with_new_hash(self):
        for mode,expected in (("normal","OK"),("hash","REFUSED"),("interpreter","REFUSED")):
            output=subprocess.run(["java","-cp",str(self.folder),"dev.nbt.workbench.AssetDriver",
                                   str(ASSET/"discovery.bin"),str(ASSET/"metadata.properties"),mode],check=True,capture_output=True,text=True).stdout.strip()
            self.assertEqual(output,expected)

    def test_sender_marker_in_wrong_build_is_refused(self):
        source=self.folder/"nbtpm-manual-discovery"
        source.write_bytes((ASSET/"discovery.bin").read_bytes()+b"requestProcessMessage")
        with self.assertRaisesRegex(ValueError,"Forbidden"):builder.build(source,self.folder/"refused")

    def test_registration_asset_is_separate_and_rejects_most_sender_markers(self):
        raw=(ASSET/"registration.bin").read_bytes();source=self.folder/"nbtpm-manual-registration";source.write_bytes(raw)
        out=self.folder/"registration";builder.build(source,out,True)
        self.assertEqual((out/"registration.bin").read_bytes(),raw)
        self.assertFalse((out/"discovery.bin").exists())
        self.assertIn(hashlib.sha256(raw).hexdigest(),(out/"registration.properties").read_text())
        for marker in (b"requestProcessMessage",b"registerDevCtrls",b"TRIAL_ALLOWED"):
            source.write_bytes(raw+marker)
            with self.assertRaisesRegex(ValueError,"Forbidden"):builder.build(source,self.folder/"refused-registration",True)

    def test_version_asset_is_separate_and_rejects_loader_symbols(self):
        raw=(ASSET/"version.bin").read_bytes();source=self.folder/"nbtpm-manual-version";source.write_bytes(raw)
        out=self.folder/"version";builder.build(source,out,False,True)
        self.assertEqual((out/"version.bin").read_bytes(),raw)
        self.assertFalse((out/"registration.bin").exists())
        self.assertIn(hashlib.sha256(raw).hexdigest(),(out/"version.properties").read_text())
        for marker in (b"requestProcessMessage",b"registerDevCtrls",b"registerMOSTClient",b"TRIAL_ALLOWED"):
            source.write_bytes(raw+marker)
            with self.assertRaisesRegex(ValueError,"Forbidden"):builder.build(source,self.folder/"refused-version",False,True)

    def test_discovery_cannot_be_used_as_registration_asset(self):
        source=self.folder/"nbtpm-manual-registration";source.write_bytes((ASSET/"discovery.bin").read_bytes())
        with self.assertRaisesRegex(ValueError,"markers"):builder.build(source,self.folder/"wrong-variant",True)


    def test_load_asset_requires_the_native_permission_check(self):
        source=self.folder/"nbtpm-manual-load";raw=(ASSET/"load.bin").read_bytes();source.write_bytes(raw)
        builder.build(source,self.folder/"load",load=True)
        source.write_bytes(raw.replace(b"permission-check\0",b"permission-broke\0"))
        with self.assertRaisesRegex(ValueError,"permission check"):builder.build(source,self.folder/"old-load",load=True)

if __name__=="__main__":unittest.main()
