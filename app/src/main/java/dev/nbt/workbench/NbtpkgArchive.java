package dev.nbt.workbench;

import java.io.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.zip.*;

/** Strict zip reader for .nbtpkg. Signature bytes are accepted and ignored. */
final class NbtpkgArchive {
    static final long MAX_PACKAGE=32L*1024*1024;
    static final class Verified {
        final File file;
        final String sha256;
        final long size;
        final NbtpkgManifest manifest;
        final byte[] manifestBytes;
        Verified(File file,String sha256,long size,NbtpkgManifest manifest,byte[] manifestBytes){
            this.file=file;this.sha256=sha256;this.size=size;this.manifest=manifest;this.manifestBytes=manifestBytes;
        }
        String summary(){
            StringBuilder out=new StringBuilder();
            out.append(manifest.name).append('\n').append(manifest.id).append(' ').append(manifest.version).append('\n');
            out.append("Files: ").append(manifest.placements.size()).append('\n');
            out.append("Reboot: ").append(manifest.reboot).append('\n');
            if(!manifest.riskFlags.isEmpty()) out.append("Flags: ").append(String.join(", ",manifest.riskFlags)).append('\n');
            out.append("SHA-256: ").append(sha256).append('\n');
            out.append("Bytes: ").append(size);
            return out.toString();
        }
    }

    private NbtpkgArchive(){}

    static Verified verify(InputStream input, File directory) throws Exception {
        if(!directory.isDirectory() && !directory.mkdirs()) throw new IOException("Cannot create package cache");
        File temp=File.createTempFile("nbtpkg-",".part",directory);
        MessageDigest digest=MessageDigest.getInstance("SHA-256");
        long total=0;
        try(InputStream in=input; OutputStream out=new BufferedOutputStream(new FileOutputStream(temp))){
            byte[] buf=new byte[16384]; int n;
            while((n=in.read(buf))!=-1){
                total+=n; if(total>MAX_PACKAGE) throw new NbtpkgFormatException("bad-archive","package exceeds 32 MiB");
                digest.update(buf,0,n); out.write(buf,0,n);
            }
        }
        if(total<22) { temp.delete(); throw new NbtpkgFormatException("bad-archive","package too short"); }
        String sha=hex(digest.digest());
        File target=new File(directory,"nbtpkg-"+sha+".nbtpkg");
        try{
            rejectSymlinksAndProfile(temp);
            NbtpkgManifest manifest; byte[] manifestBytes;
            Map<String,Long> sizes=new LinkedHashMap<>();
            try(ZipFile zip=new ZipFile(temp)){
                Enumeration<? extends ZipEntry> entries=zip.entries();
                if(!entries.hasMoreElements()) throw new NbtpkgFormatException("bad-archive","empty archive");
                ZipEntry first=entries.nextElement();
                if(!"manifest.json".equals(first.getName()) || first.isDirectory()) throw new NbtpkgFormatException("bad-archive","manifest.json must be first");
                manifestBytes=readBounded(zip,first,1<<20);
                if(entries.hasMoreElements()){
                    ZipEntry second=entries.nextElement();
                    if("manifest.sig".equals(second.getName())){
                        if(second.getSize()!=64) throw new NbtpkgFormatException("bad-archive","manifest.sig must be 64 bytes");
                        readBounded(zip,second,64); // ignored
                    } else {
                        sizes.put(second.getName(),second.getSize());
                    }
                }
                while(entries.hasMoreElements()){
                    ZipEntry e=entries.nextElement();
                    if(e.isDirectory()) throw new NbtpkgFormatException("bad-archive","directory entries refused");
                    if(e.getName().equals("manifest.json") || e.getName().equals("manifest.sig")) throw new NbtpkgFormatException("bad-archive","duplicate reserved name");
                    if(!NbtpkgManifest.safeArchivePath(e.getName())) throw new NbtpkgFormatException("bad-archive","unsafe name "+e.getName());
                    if(sizes.put(e.getName(),e.getSize())!=null) throw new NbtpkgFormatException("bad-archive","duplicate name");
                }
                manifest=NbtpkgManifest.parse(manifestBytes);
                if(sizes.size()!=manifest.contents.size()) throw new NbtpkgFormatException("bad-archive","member count differs from contents");
                for(NbtpkgManifest.Content content:manifest.contents){
                    Long declared=sizes.get(content.path);
                    if(declared==null || declared!=content.size) throw new NbtpkgFormatException("bad-archive","missing or wrong size "+content.path);
                    ZipEntry entry=zip.getEntry(content.path);
                    if(entry==null) throw new NbtpkgFormatException("bad-archive","missing "+content.path);
                    MessageDigest md=MessageDigest.getInstance("SHA-256");
                    long got=0;
                    try(InputStream stream=zip.getInputStream(entry)){
                        byte[] buf=new byte[16384]; int n;
                        while((n=stream.read(buf))!=-1){ got+=n; if(got>content.size) throw new NbtpkgFormatException("bad-archive","member grew "+content.path); md.update(buf,0,n); }
                    }
                    if(got!=content.size || !hex(md.digest()).equals(content.sha256)) throw new NbtpkgFormatException("bad-archive","SHA-256 differs "+content.path);
                }
            }
            if(target.exists()){
                if(target.length()!=total || !sha256(target).equals(sha)){ temp.delete(); throw new IOException("Cached package identity differs"); }
                temp.delete();
            } else if(!temp.renameTo(target)){
                try(InputStream in=new FileInputStream(temp); OutputStream out=new FileOutputStream(target)){
                    byte[] buf=new byte[16384]; int n; while((n=in.read(buf))!=-1) out.write(buf,0,n);
                }
                temp.delete();
            }
            return new Verified(target,sha,total,manifest,manifestBytes);
        }catch(Exception e){ if(temp.exists()) temp.delete(); throw e; }
    }

    private static byte[] readBounded(ZipFile zip,ZipEntry entry,int limit) throws Exception {
        if(entry.getSize()<0 || entry.getSize()>limit) throw new NbtpkgFormatException("bad-archive","entry too large "+entry.getName());
        ByteArrayOutputStream out=new ByteArrayOutputStream((int)entry.getSize());
        try(InputStream in=zip.getInputStream(entry)){
            byte[] buf=new byte[8192]; int n; long total=0;
            while((n=in.read(buf))!=-1){ total+=n; if(total>limit) throw new NbtpkgFormatException("bad-archive","entry too large "+entry.getName()); out.write(buf,0,n); }
            if(total!=entry.getSize()) throw new NbtpkgFormatException("bad-archive","truncated "+entry.getName());
        }
        return out.toByteArray();
    }

    private static int u16(RandomAccessFile f) throws IOException { return f.readUnsignedByte() | f.readUnsignedByte()<<8; }
    private static long u32(RandomAccessFile f) throws IOException { return (long)u16(f) | (long)u16(f)<<16; }
    private static void rejectSymlinksAndProfile(File zip) throws Exception {
        try(RandomAccessFile f=new RandomAccessFile(zip,"r")){
            long len=f.length(), start=Math.max(0,len-65557); long eocd=-1;
            for(long p=len-22;p>=start;p--){ f.seek(p); if(u32(f)==0x06054b50L){ eocd=p; break; } }
            if(eocd<0) throw new NbtpkgFormatException("bad-archive","invalid ZIP directory");
            f.seek(eocd+4); if(u16(f)!=0 || u16(f)!=0) throw new NbtpkgFormatException("bad-archive","multi-disk ZIP refused");
            f.seek(eocd+8); int entries=u16(f); if(entries==0 || entries==0xffff || entries>512) throw new NbtpkgFormatException("bad-archive","ZIP entry count refused");
            f.seek(eocd+20); if(u16(f)!=0) throw new NbtpkgFormatException("bad-archive","ZIP comment refused");
            f.seek(eocd+16); long offset=u32(f);             f.seek(offset);
            for(int i=0;i<entries;i++){
                if(u32(f)!=0x02014b50L) throw new NbtpkgFormatException("bad-archive","invalid directory entry");
                int madeBy=u16(f); // version made by
                f.seek(f.getFilePointer()+2); // version needed
                int flags=u16(f);
                f.seek(f.getFilePointer()+18); // method, time, date, crc, sizes
                int name=u16(f), extra=u16(f), comment=u16(f);
                f.seek(f.getFilePointer()+4); // disk start + internal attrs
                long attrs=u32(f);
                if((flags&0x1)!=0 || (flags&0x8)!=0) throw new NbtpkgFormatException("bad-archive","encrypted or data-descriptor ZIP refused");
                if((madeBy>>>8)==3 && (((attrs>>>16)&0xf000)==0xa000)) throw new NbtpkgFormatException("bad-archive","ZIP symlinks refused");
                if(name>255 || comment!=0) throw new NbtpkgFormatException("bad-archive","ZIP name/comment refused");
                f.seek(f.getFilePointer()+4+name+extra+comment); // local header offset + name/extra/comment
            }
        }
    }

    private static String hex(byte[] digest){ StringBuilder s=new StringBuilder(digest.length*2); for(byte b:digest) s.append(String.format(Locale.ROOT,"%02x",b)); return s.toString(); }
    private static String sha256(File file) throws Exception {
        MessageDigest md=MessageDigest.getInstance("SHA-256");
        try(InputStream in=new FileInputStream(file)){ byte[] buf=new byte[16384]; int n; while((n=in.read(buf))!=-1) md.update(buf,0,n); }
        return hex(md.digest());
    }
}
