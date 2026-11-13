package dev.nbt.workbench;

import java.io.EOFException;
import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** ELF32 little-endian ARM dynamic symbols. Section headers are required. */
final class ElfSymbols {
    static final int GLOBAL = 1, WEAK = 2;
    record Symbol(String name, int bind) {}
    record Table(List<Symbol> defined, List<Symbol> undefined) {
        Table {
            defined = List.copyOf(defined);
            undefined = List.copyOf(undefined);
        }
    }

    private ElfSymbols() {}

    static Table read(File file) throws IOException {
        try (RandomAccessFile in = new RandomAccessFile(file, "r")) {
            if (in.length() < 52 || in.length() > 128L * 1024 * 1024) throw new IOException("Unexpected ELF size");
            byte[] header = read(in, 0, 52);
            if (header[0] != 127 || header[1] != 'E' || header[2] != 'L' || header[3] != 'F' || header[4] != 1 || header[5] != 1)
                throw new IOException("ELF32 little-endian required");
            if (u16(header, 18) != 40) throw new IOException("ARM ELF required");
            long shoff = u32(header, 32);
            int shentsize = u16(header, 46), shnum = u16(header, 48);
            if (shoff == 0 || shnum == 0 || shentsize < 40 || shnum > 512) throw new IOException("ELF has no usable section headers");
            if (shoff > in.length() - (long) shentsize * shnum) throw new IOException("Section headers sit outside the file");
            int dynsym = -1;
            for (int i = 0; i < shnum; i++) {
                byte[] section = read(in, shoff + (long) i * shentsize, 40);
                if (u32(section, 4) == 11) dynsym = i;
            }
            if (dynsym < 0) throw new IOException("Dynamic symbol table is absent");
            byte[] symbolSection = read(in, shoff + (long) dynsym * shentsize, 40);
            long offset = u32(symbolSection, 16), size = u32(symbolSection, 20), entsize = u32(symbolSection, 36);
            int link = (int) u32(symbolSection, 24);
            if (entsize != 16 || size == 0 || size > 8L * 1024 * 1024 || size % 16 != 0 || link < 0 || link >= shnum)
                throw new IOException("Dynamic symbol table is unusable");
            byte[] stringsHeader = read(in, shoff + (long) link * shentsize, 40);
            if (u32(stringsHeader, 4) != 3) throw new IOException("Symbol names are not in a string table");
            long stringOffset = u32(stringsHeader, 16), stringSize = u32(stringsHeader, 20);
            if (stringSize == 0 || stringSize > 8L * 1024 * 1024) throw new IOException("Symbol string table is unusable");
            byte[] symbols = read(in, offset, (int) size);
            byte[] strings = read(in, stringOffset, (int) stringSize);
            List<Symbol> defined = new ArrayList<>(), undefined = new ArrayList<>();
            for (int at = 0; at < symbols.length; at += 16) {
                long nameAt = u32(symbols, at);
                int info = symbols[at + 12] & 255;
                int bind = info >> 4;
                int shndx = u16(symbols, at + 14);
                if (nameAt == 0 || nameAt >= strings.length) continue;
                String name = name(strings, (int) nameAt);
                if (name.isEmpty()) continue;
                Symbol symbol = new Symbol(name, bind);
                if (shndx == 0) undefined.add(symbol);
                else defined.add(symbol);
            }
            return new Table(defined, undefined);
        }
    }

    private static String name(byte[] strings, int offset) throws IOException {
        StringBuilder text = new StringBuilder();
        for (int i = offset; i < strings.length && text.length() < 512; i++) {
            int value = strings[i] & 255;
            if (value == 0) return text.toString();
            if (value < 33 || value > 126) throw new IOException("Symbol name is not printable");
            text.append((char) value);
        }
        throw new IOException("Symbol name is not terminated");
    }

    private static byte[] read(RandomAccessFile in, long offset, int length) throws IOException {
        if (offset < 0 || length < 0 || offset > in.length() - length) throw new EOFException("ELF range is outside the file");
        in.seek(offset);
        byte[] data = new byte[length];
        in.readFully(data);
        return data;
    }

    private static int u16(byte[] data, int offset) {
        return (data[offset] & 255) | ((data[offset + 1] & 255) << 8);
    }

    private static long u32(byte[] data, int offset) {
        return (data[offset] & 255L) | ((data[offset + 1] & 255L) << 8) | ((data[offset + 2] & 255L) << 16) | ((data[offset + 3] & 255L) << 24);
    }

    static List<Symbol> globalUndefined(Table table) {
        List<Symbol> required = new ArrayList<>();
        for (Symbol symbol : table.undefined()) if (symbol.bind() == GLOBAL) required.add(symbol);
        return Collections.unmodifiableList(required);
    }
}
