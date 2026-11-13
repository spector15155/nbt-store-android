package dev.nbt.workbench;

import java.io.*;
import java.nio.charset.StandardCharsets;

/** Offline protocol codec. This class never opens sockets or forwards vehicle commands. */
public final class RelayCodec {
    public static final int MAX_FRAME = 65536;
    public record Event(int tag, int kind, byte[] payload) { }
    private static void field(DataOutputStream out, byte[] bytes) throws IOException {
        if (bytes.length > MAX_FRAME) throw new IOException("Relay field too large");
        out.writeInt(bytes.length); out.write(bytes);
    }
    public static byte[] tagged(int tag, byte[] bytes) throws IOException {
        if (tag != 2 && tag != 3 && tag != 6) throw new IOException("Invalid client tag");
        ByteArrayOutputStream buffer=new ByteArrayOutputStream(); DataOutputStream out=new DataOutputStream(buffer);
        out.writeByte(tag); field(out, bytes); return buffer.toByteArray();
    }
    public static byte[] identity(String diag, String mac, String vin) throws IOException {
        if (!diag.matches("[A-Fa-f0-9]{2}") || !mac.matches("[A-Fa-f0-9]{12}") || !vin.matches("[A-HJ-NPR-Z0-9]{17}")) throw new IOException("Incomplete vehicle identity");
        ByteArrayOutputStream buffer=new ByteArrayOutputStream(); DataOutputStream out=new DataOutputStream(buffer);
        out.writeByte(1);
        for (String s : new String[]{diag,mac,vin}) field(out,s.getBytes(StandardCharsets.US_ASCII));
        return buffer.toByteArray();
    }
    public static Event read(InputStream input) throws IOException {
        DataInputStream in=new DataInputStream(input); int tag=in.readUnsignedByte();
        if (tag==0x83) return new Event(tag,in.readUnsignedByte(),new byte[0]);
        if (tag!=0x81 && tag!=0x82) throw new IOException(String.format(java.util.Locale.ROOT,"Unknown server tag 0x%02X",tag));
        int kind=tag==0x82 ? in.readUnsignedByte() : 0;
        int size=in.readInt(); if(size<0 || size>MAX_FRAME) throw new IOException("Relay frame too large");
        byte[] payload=new byte[size]; in.readFully(payload); return new Event(tag,kind,payload);
    }
}
