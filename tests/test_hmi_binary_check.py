"""The optional zipped copy must not hide successfully read required firmware files."""
from pathlib import Path
import subprocess
import tempfile
import unittest
from test_elf_symbols import elf

ROOT = Path(__file__).resolve().parents[1]
JAVA = ROOT / "app/src/main/java/dev/nbt/workbench"
DRIVER = r'''
package dev.nbt.workbench;
import java.io.*;
import java.nio.file.*;
final class BootstrapPreflight {
    static final String NODE_PROBE="probe";
    static String omapCommand(String output){return "/bin/sh -s";}
}
final class SshClient {
    record Result(int exitCode,String output,String stderr){}
    Path root; String mode;
    SshClient(Path root,String mode){this.root=root;this.mode=mode;}
    long generation(){return 1;}
    Result execute(String command,Object input,int timeout){
        if(!command.equals("probe"))throw new AssertionError("Unexpected exec");
        return new Result(0,"QNX\nhu-omap","");
    }
    Result streamRead(String command,OutputStream out,long limit,int timeout)throws Exception {
        for(int i=0;i<5;i++)if(command.equals(QnxReadCommands.command(false,QnxReadCommands.Kind.COMPARE,i))){
            if(i==0 || mode.equals("missing-required")&&i==2)return new Result(71,"","");
            byte[] bytes=mode.equals("stripped")&&i==2?new byte[]{1,2,3}:Files.readAllBytes(root.resolve(i+".elf"));
            out.write(bytes);return new Result(0,"","");
        }
        throw new AssertionError("Unexpected stream");
    }
}
public final class HmiCheckDriver {
    public static void main(String[] args)throws Exception {
        Path root=Paths.get(args[0]);
        System.out.print(HmiBinaryCheck.compare(new SshClient(root,args[1]),root.resolve("plugin.elf").toFile(),ignored->{}));
    }
}
'''


class HmiCheckTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.storage = tempfile.TemporaryDirectory()
        cls.addClassCleanup(cls.storage.cleanup)
        cls.root = Path(cls.storage.name)
        driver = cls.root / "HmiCheckDriver.java"
        driver.write_text(DRIVER, encoding="utf-8")
        subprocess.run(["javac", "-encoding", "UTF-8", "-d", str(cls.root), str(driver),
                        *[str(JAVA / name) for name in ("QnxReadCommands.java", "HmiBinaryCheck.java", "ElfSymbols.java")]],
                       check=True, capture_output=True)
        (cls.root / "1.elf").write_bytes(elf().replace(b"bar\0", b"bmw\0"))
        for i in (2, 3, 4):
            (cls.root / f"{i}.elf").write_bytes(elf().replace(b"bar\0", b"xyz\0"))
        (cls.root / "plugin.elf").write_bytes(elf().replace(b"foo\0", b"bmw\0"))

    def run_check(self, mode):
        return subprocess.run(["java", "-cp", str(self.root), "dev.nbt.workbench.HmiCheckDriver", str(self.root), mode],
                              check=True, capture_output=True, text=True).stdout

    def test_optional_copy_absent_and_symbols_only_in_required_hmi(self):
        text = self.run_check("normal")
        self.assertTrue(text.startswith("HMI_REQUIRED_FILES_READ\n"))
        self.assertIn("bmw symbols missing from the compared binaries 0", text)
        self.assertIn("Optional bin/zipped/HmiMain3D copy unavailable", text)
        self.assertIn("not proof", text)
        self.assertIn("Runtime-path candidate and ID5 file hashes differ",text)
        self.assertNotIn("running file", text)

    def test_required_file_absent(self):
        self.assertTrue(self.run_check("missing-required").startswith("HMI_REQUIRED_FILES_INCOMPLETE\n"))

    def test_unavailable_symbol_table_does_not_discard_other_file_hashes(self):
        text = self.run_check("stripped")
        self.assertIn("symbol table unavailable; ABI coverage incomplete", text)
        self.assertIn("bmw symbols missing from the compared binaries 0", text)


if __name__ == "__main__":
    unittest.main()
