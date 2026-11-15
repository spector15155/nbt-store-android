package dev.nbt.workbench;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

/** APK-pinned, separate-process DSI discovery executable. Never accepts a selected ZIP binary. */
final class TransportProbeBinary {
    static final int MAX_BYTES=1024*1024;
    record Verified(byte[] bytes,String sha256){
        Verified{bytes=bytes.clone();}
        @Override public byte[] bytes(){return bytes.clone();}
    }
    static Verified load(InputStream binary,InputStream metadata)throws Exception{
        byte[] bytes=read(binary,MAX_BYTES);
        String pin=new String(read(metadata,512),StandardCharsets.US_ASCII);
        if(!pin.matches("NBTPM-TRANSPORT-ASSET-1\\nsha256=[0-9a-f]{64}\\nsize=[0-9]{1,7}\\n"))throw new IOException("Invalid probe metadata");
        String[] lines=pin.split("\n");String sha=hex(MessageDigest.getInstance("SHA-256").digest(bytes));
        if(!sha.equals(lines[1].substring(7)) || bytes.length!=Integer.parseInt(lines[2].substring(5)))throw new IOException("Diagnostic probe asset hash/size mismatch");
        validate(bytes);return new Verified(bytes,sha);
    }
    static void validate(byte[] bytes)throws IOException{
        if(bytes.length<52 || bytes.length>MAX_BYTES || bytes[0]!=127 || bytes[1]!='E' || bytes[2]!='L' || bytes[3]!='F' || bytes[4]!=1 || bytes[5]!=1 || bytes[6]!=1)throw new IOException("Expected bounded ARM ELF32 transport probe");
        ByteBuffer elf=ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
        if(Short.toUnsignedInt(elf.getShort(16))!=2 || Short.toUnsignedInt(elf.getShort(18))!=40)throw new IOException("Probe must be an ARM executable");
        long entry=Integer.toUnsignedLong(elf.getInt(24)),offset=Integer.toUnsignedLong(elf.getInt(28));
        int size=Short.toUnsignedInt(elf.getShort(42)),count=Short.toUnsignedInt(elf.getShort(44));
        if(size!=32 || count<1 || count>64 || offset<52 || offset+(long)size*count>bytes.length)throw new IOException("Invalid probe ELF headers");
        boolean executable=false,dynamic=false,interpreter=false;
        for(int i=0;i<count;i++){
            int at=(int)offset+i*size,kind=elf.getInt(at);
            if(kind==2)dynamic=true;
            if(kind==3){
                long file=Integer.toUnsignedLong(elf.getInt(at+4)),length=Integer.toUnsignedLong(elf.getInt(at+16));
                byte[] expected="/usr/lib/ldqnx.so.2\0".getBytes(StandardCharsets.US_ASCII);
                if(length!=expected.length || file>bytes.length-length)throw new IOException("Unexpected QNX interpreter");
                for(int j=0;j<expected.length;j++)if(bytes[(int)file+j]!=expected[j])throw new IOException("Unexpected QNX interpreter");
                interpreter=true;
            }
            if(kind==1){
                long file=Integer.toUnsignedLong(elf.getInt(at+4)),address=Integer.toUnsignedLong(elf.getInt(at+8)),fileSize=Integer.toUnsignedLong(elf.getInt(at+16)),memorySize=Integer.toUnsignedLong(elf.getInt(at+20));
                if(fileSize>memorySize || file+fileSize>bytes.length || address+memorySize>0x100000000L)throw new IOException("Invalid probe ELF load range");
                if((elf.getInt(at+24)&1)!=0 && entry>=address && entry<address+fileSize)executable=true;
            }
        }
        if(!executable || !dynamic || !interpreter)throw new IOException("Expected dynamic QNX discovery executable");
    }
    private static byte[] read(InputStream source,int limit)throws IOException{
        try(InputStream input=source;ByteArrayOutputStream out=new ByteArrayOutputStream()){
            byte[] buffer=new byte[4096];int count;
            while((count=input.read(buffer))!=-1){if(count>limit-out.size())throw new IOException("Probe asset exceeds limit");out.write(buffer,0,count);}
            return out.toByteArray();
        }
    }
    private static String hex(byte[] bytes){StringBuilder out=new StringBuilder();for(byte b:bytes)out.append(String.format(java.util.Locale.ROOT,"%02x",b&255));return out.toString();}
}
