package dev.nbt.workbench;
import java.io.*;
import java.nio.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Properties;

/** The APK-pinned agent used by temporary and installed ENET enrollment. */
final class CompanionAgentAsset {
    static final int MAX_SIZE=8*1024*1024;
    record Verified(byte[] bytes,String sha256){}
    static Verified load(InputStream source,InputStream metadata)throws Exception{
        byte[] data=read(source,MAX_SIZE),text=read(metadata,2048);String header=new String(text,StandardCharsets.US_ASCII);
        if(!header.startsWith("NBTPM-COMPANION-ASSET-1\n"))throw new IOException("Unknown companion asset format");
        Properties values=new Properties();values.load(new StringReader(header.substring(header.indexOf('\n')+1)));
        String sha=hex(MessageDigest.getInstance("SHA-256").digest(data));
        if(!sha.equals(values.getProperty("sha256")) || !Integer.toString(data.length).equals(values.getProperty("size")) || !BluetoothCompanion.SERVICE.toString().equals(values.getProperty("service.uuid")))throw new IOException("Companion asset differs from the signed release metadata");
        if(data.length<52 || data[0]!=127 || data[1]!='E' || data[2]!='L' || data[3]!='F' || data[4]!=1 || data[5]!=1)throw new IOException("Agent must be ARM ELF32");
        ByteBuffer elf=ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN);
        if(elf.getShort(16)!=2 || elf.getShort(18)!=40)throw new IOException("Agent architecture differs");
        long offset=Integer.toUnsignedLong(elf.getInt(28));int size=Short.toUnsignedInt(elf.getShort(42)),count=Short.toUnsignedInt(elf.getShort(44));
        if(size!=32 || count<1 || count>64 || offset<52 || offset+size*(long)count>data.length)throw new IOException("Agent program headers invalid");
        boolean entry=false;long address=Integer.toUnsignedLong(elf.getInt(24));
        for(int i=0;i<count;i++){
            int at=(int)offset+i*size;long kind=Integer.toUnsignedLong(elf.getInt(at)),file=Integer.toUnsignedLong(elf.getInt(at+4)),start=Integer.toUnsignedLong(elf.getInt(at+8)),length=Integer.toUnsignedLong(elf.getInt(at+16)),memory=Integer.toUnsignedLong(elf.getInt(at+20));
            if(kind==1){if(file+length>data.length || length>memory)throw new IOException("Agent segment invalid");if((elf.getInt(at+24)&1)!=0 && address>=start && address-start<length)entry=true;}
            if(kind==3){if(length<1 || length>128 || file+length>data.length || !new String(data,(int)file,(int)length,StandardCharsets.US_ASCII).equals("/usr/lib/ldqnx.so.2\0"))throw new IOException("Unexpected agent interpreter");}
        }
        if(!entry)throw new IOException("Agent entry invalid");return new Verified(data,sha);
    }
    static String hex(byte[] bytes){StringBuilder out=new StringBuilder();for(byte b:bytes)out.append(String.format(java.util.Locale.ROOT,"%02x",b&255));return out.toString();}
    static byte[] read(InputStream input,int limit)throws IOException{try(InputStream in=input;ByteArrayOutputStream out=new ByteArrayOutputStream()){byte[] data=new byte[8192];int n;while((n=in.read(data))!=-1){if(n>limit-out.size())throw new IOException("Asset size limit");out.write(data,0,n);}return out.toByteArray();}}
}
