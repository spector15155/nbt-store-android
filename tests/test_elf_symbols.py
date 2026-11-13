"""Build a tiny ELF32 ARM shared object and check the dynamic-symbol reader."""
import subprocess
import tempfile
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
SOURCE = ROOT / "app/src/main/java/dev/nbt/workbench/ElfSymbols.java"
DRIVER = r'''
package dev.nbt.workbench;
import java.io.File;
public final class ElfDriver {
    public static void main(String[] args) throws Exception {
        ElfSymbols.Table table = ElfSymbols.read(new File(args[0]));
        for (ElfSymbols.Symbol symbol : table.defined()) System.out.println("defined " + symbol.bind() + " " + symbol.name());
        for (ElfSymbols.Symbol symbol : ElfSymbols.globalUndefined(table)) System.out.println("required " + symbol.name());
    }
}
'''


def u16(value):
    return bytes((value & 255, (value >> 8) & 255))


def u32(value):
    return bytes((value & 255, (value >> 8) & 255, (value >> 16) & 255, (value >> 24) & 255))


def elf():
    strings = b"\0foo\0bar\0"
    symbols = b"\0" * 16
    symbols += u32(1) + u32(0) + u32(0) + bytes((1 << 4, 0)) + u16(0)
    symbols += u32(5) + u32(0) + u32(0) + bytes((1 << 4, 0)) + u16(1)
    dynsym_off = 52
    str_off = dynsym_off + len(symbols)
    shoff = str_off + len(strings)
    header = bytearray(52)
    header[0:4] = b"\x7fELF"
    header[4] = 1
    header[5] = 1
    header[18:20] = u16(40)
    header[32:36] = u32(shoff)
    header[46:48] = u16(40)
    header[48:50] = u16(3)
    null = bytes(40)
    dynsym = bytearray(40)
    dynsym[4:8] = u32(11)
    dynsym[16:20] = u32(dynsym_off)
    dynsym[20:24] = u32(len(symbols))
    dynsym[24:28] = u32(2)
    dynsym[36:40] = u32(16)
    strtab = bytearray(40)
    strtab[4:8] = u32(3)
    strtab[16:20] = u32(str_off)
    strtab[20:24] = u32(len(strings))
    return bytes(header) + symbols + strings + null + bytes(dynsym) + bytes(strtab)


class ElfSymbolTests(unittest.TestCase):
    def test_defined_and_global_undefined_symbols(self):
        with tempfile.TemporaryDirectory() as tmp:
            classes = Path(tmp)
            blob = classes / "sample.elf"
            blob.write_bytes(elf())
            driver = classes / "ElfDriver.java"
            driver.write_text(DRIVER, encoding="utf-8")
            subprocess.run(["javac", "-encoding", "UTF-8", "-d", tmp, str(driver), str(SOURCE)], check=True, capture_output=True)
            result = subprocess.run(["java", "-cp", tmp, "dev.nbt.workbench.ElfDriver", str(blob)], check=True, capture_output=True, text=True)
        lines = result.stdout.splitlines()
        self.assertIn("defined 1 bar", lines)
        self.assertIn("required foo", lines)
        self.assertNotIn("required bar", lines)


if __name__ == "__main__":
    unittest.main()
