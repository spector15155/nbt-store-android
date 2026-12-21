"""Exercise the actual Android-independent backup codec with synthetic identities."""
from pathlib import Path
import tempfile
import subprocess
import unittest

SOURCE=Path(__file__).resolve().parents[1]/'app/src/main/java/dev/nbt/workbench/OwnerKeyBackup.java'

DRIVER="""
package dev.nbt.workbench;
import java.io.*;
import java.util.Arrays;
class KeyTest {
    static final String id="b".repeat(32),pin="c".repeat(64),password="example test passphrase";
    static void refuse(byte[] data,String pwd,String hu,String session)throws Exception {
        try{OwnerKeyBackup.decode(new ByteArrayInputStream(data),pwd.toCharArray(),session,hu);}
        catch(IOException expected){return;}
        throw new AssertionError("Invalid backup accepted");
    }
    public static void main(String[] args)throws Exception {
        String key=OwnerKeyBackup.randomKey();
        byte[] file=OwnerKeyBackup.encode(password.toCharArray(),id,pin,key);
        assert !new String(file,java.nio.charset.StandardCharsets.ISO_8859_1).contains(key);
        assert !Arrays.equals(file,OwnerKeyBackup.encode(password.toCharArray(),id,pin,key));
        assert key.equals(OwnerKeyBackup.decode(new ByteArrayInputStream(file),password.toCharArray(),id,pin));
        refuse(file,"incorrect password",pin,id);
        refuse(file,password,"a".repeat(64),id);
        refuse(file,password,pin,"a".repeat(32));
        refuse(Arrays.copyOf(file,file.length-1),password,pin,id);
        refuse(Arrays.copyOf(file,file.length+1),password,pin,id);
        file[file.length-1]^=1;
        refuse(file,password,pin,id);
    }
}
"""

class OwnerKeyBackupTest(unittest.TestCase):
    def test_round_trip_and_rejections(self):
        with tempfile.TemporaryDirectory() as work:
            driver=Path(work)/'KeyTest.java'
            driver.write_text(DRIVER,encoding="utf-8")
            subprocess.run(['javac','-d',work,str(SOURCE),str(driver)],check=True,timeout=60)
            subprocess.run(['java','-ea','-cp',work,'dev.nbt.workbench.KeyTest'],check=True,timeout=60)

if __name__=="__main__":
    unittest.main()
