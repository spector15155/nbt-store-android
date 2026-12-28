package dev.nbt.workbench;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.security.spec.X509EncodedKeySpec;
import java.util.*;
import java.util.regex.*;
import java.util.zip.*;

/** Privileged packages have a separate signature domain and never use plugin placements. */
final class SystemPackage {
    static final int LIMIT=16*1024*1024;
    private static final Pattern FORMAT=Pattern.compile(
        "\\{\"format\":\"nbt-system-1\",\"id\":\"(nbt-core|nbt-store-hmi)\",\"sha256\":\"([0-9a-f]{64})\",\"version\":\"([0-9]{1,3}\\.[0-9]{1,3}\\.[0-9]{1,3}(?:-dev)?)\"\\}");
    final String id,version,digest;
    final byte[] archive;
    final Map<String,byte[]> files=new HashMap<>();
    private SystemPackage(Matcher m,byte[] archive){
        this.archive=archive;id=m.group(1);digest=m.group(2);version=m.group(3);
    }
    static byte[] read(InputStream in,int max)throws IOException{
        ByteArrayOutputStream out=new ByteArrayOutputStream();
        byte[] buf=new byte[16384];
        for(int n;(n=in.read(buf))!=-1;){
            if(n>max-out.size())throw new IOException("Package exceeds size limit.");
            out.write(buf,0,n);
        }
        return out.toByteArray();
    }
    static String sha(byte[] data)throws IOException{
        try{
            StringBuilder hex=new StringBuilder();
            for(byte b:MessageDigest.getInstance("SHA-256").digest(data))hex.append(String.format(Locale.ROOT,"%02x",b&255));
            return hex.toString();
        }catch(NoSuchAlgorithmException e){throw new IOException(e);}
    }
    private static byte[] entry(ZipInputStream zip,String name,int max)throws IOException{
        ZipEntry next=zip.getNextEntry();
        if(next==null || !next.getName().equals(name) || next.getMethod()!=ZipEntry.STORED)
            throw new IOException("Missing system package entry "+name);
        return read(zip,max);
    }
    static boolean system(BufferedInputStream source)throws IOException{
        source.mark(131072);
        try{
            ZipInputStream in=new ZipInputStream(new FilterInputStream(source){public void close(){}});
            try(in){
                ZipEntry first=in.getNextEntry();
                if(first==null || !"manifest.json".equals(first.getName()) || first.getMethod()!=ZipEntry.STORED || first.getSize()>1024)return false;
                return new String(read(in,1024),StandardCharsets.US_ASCII).startsWith("{\"format\":\"nbt-system-1\",");
            }
        }finally{source.reset();}
    }
    static SystemPackage verify(InputStream input,String key)throws IOException{
        byte[] raw=read(input,LIMIT);
        // The exporter emits a single ZIP directory, exactly three entries and no comment.
        if(raw.length<22)throw new IOException("Incomplete system package.");
        java.nio.ByteBuffer end=java.nio.ByteBuffer.wrap(raw,raw.length-22,22).slice().order(java.nio.ByteOrder.LITTLE_ENDIAN);
        if(end.getInt()!=0x06054b50 || end.getInt()!=0 || end.getShort()!=3 || end.getShort()!=3 ||
                Integer.toUnsignedLong(end.getInt())+Integer.toUnsignedLong(end.getInt())!=raw.length-22 || end.getShort()!=0)
            throw new IOException("Invalid system package directory.");
        try(ZipInputStream zip=new ZipInputStream(new ByteArrayInputStream(raw))){
            byte[] manifest=entry(zip,"manifest.json",1024);
            byte[] signature=entry(zip,"signature.rsa",256);
            Signature verifier=Signature.getInstance("SHA256withRSA");
            verifier.initVerify(KeyFactory.getInstance("RSA").generatePublic(new X509EncodedKeySpec(Base64.getDecoder().decode(key))));
            verifier.update("NBT-SYSTEM-PACKAGE-1\n".getBytes(StandardCharsets.US_ASCII));
            verifier.update(manifest);
            if(!verifier.verify(signature))throw new IOException("Invalid system package signature.");
            Matcher m=FORMAT.matcher(new String(manifest,StandardCharsets.US_ASCII));
            if(!m.matches())throw new IOException("Unsupported system package.");
            SystemPackage part=new SystemPackage(m,raw);
            byte[] payload=entry(zip,"payload.zip",LIMIT);
            if(zip.getNextEntry()!=null || !sha(payload).equals(part.digest))throw new IOException("System package checksum mismatch.");
            try(ZipInputStream data=new ZipInputStream(new ByteArrayInputStream(payload))){
                int remaining=LIMIT;
                for(ZipEntry e;(e=data.getNextEntry())!=null;){
                    String name=e.getName();
                    if(e.getMethod()!=ZipEntry.STORED || !name.matches("(companion|store|store-install|store-unload|store-lifecycle|manual|recovery)/[A-Za-z0-9_.-]+")
                            || name.startsWith("companion/")!=part.id.equals("nbt-core") || part.files.size()>=48 || part.files.containsKey(name))
                        throw new IOException("Invalid system component path.");
                    byte[] content=read(data,remaining);
                    if(content.length==0)throw new IOException("Empty system component.");
                    remaining-=content.length;
                    part.files.put(name,content);
                }
            }
            return part;
        }catch(GeneralSecurityException e){throw new IOException("Cannot verify system package.",e);}
    }
}
