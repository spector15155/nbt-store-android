package dev.nbt.workbench;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.util.*;
import java.util.zip.*;

/** Checks transport integrity only; firmware ABI and resource semantics need backend validation. */
public final class PackageInspector {
    static final long MAX_FILE=32L*1024*1024, MAX_TOTAL=128L*1024*1024;
    private record Blob(long size, String hash, byte[] header) { }
    public record Report(String id, String version, String firmware, int files, long bytes) {
        public String summary() {
            return "Package: "+id+"\nVersion: "+version+"\nFirmware: "+firmware+
                "\nFiles: "+files+"\nPayload bytes: "+bytes+
                "\n\nFile list, sizes, SHA-256 and basic ELF headers passed.\nXML/ZIP resources and firmware compatibility still need validation.\nNothing has been sent to the HU.";
        }
    }
    private static void require(boolean ok, String message) throws IOException { if(!ok) throw new IOException(message); }
    private static String hex(byte[] value) {
        StringBuilder out=new StringBuilder(); for(byte b:value) out.append(String.format(Locale.ROOT,"%02x",b&255)); return out.toString();
    }
    public static Report inspect(InputStream source) throws IOException {
        Map<String,Blob> blobs=new HashMap<>(); byte[] manifest=null; long total=0;
        try(ZipInputStream zip=new ZipInputStream(source)) {
            ZipEntry entry;
            while((entry=zip.getNextEntry())!=null) {
                if(Thread.currentThread().isInterrupted()) throw new InterruptedIOException("Import cancelled");
                String name=entry.getName();
                require(!entry.isDirectory() && name.matches("[A-Za-z0-9][A-Za-z0-9._-]{0,79}") && !name.contains(".."),"Only flat package files are accepted");
                require(!blobs.containsKey(name) && blobs.size()<7,"Duplicate or excess package files");
                long limit=name.equals("package.npm")?16384:MAX_FILE;
                require(entry.getSize()<=limit,"File exceeds size limit");
                MessageDigest digest;
                try { digest=MessageDigest.getInstance("SHA-256"); } catch(NoSuchAlgorithmException e) { throw new IOException(e); }
                ByteArrayOutputStream small=new ByteArrayOutputStream(); byte[] buffer=new byte[16384]; long size=0; int n;
                while((n=zip.read(buffer))!=-1) {
                    if(Thread.currentThread().isInterrupted()) throw new InterruptedIOException("Import cancelled");
                    size+=n; total+=n;
                    require(size<=limit && total<=MAX_TOTAL+16384,"Uncompressed size limit exceeded");
                    digest.update(buffer,0,n);
                    int keep=name.equals("package.npm")?n:Math.min(n,Math.max(0,52-small.size()));
                    small.write(buffer,0,keep);
                }
                require(size>0,"Empty package file");
                blobs.put(name,new Blob(size,hex(digest.digest()),small.toByteArray()));
                if(name.equals("package.npm")) manifest=small.toByteArray();
                zip.closeEntry(); // verifies ZIP CRC, including entries with data descriptors
            }
        }
        require(manifest!=null,"Missing package.npm");
        for(byte b:manifest) require(b==9 || b==10 || b==13 || (b>=32 && b<=126),"Manifest must be ASCII text");
        String[] lines=new String(manifest,StandardCharsets.US_ASCII).trim().split("\\r?\\n");
        require(lines.length>=4 && lines[0].equals("NBTPM-PACKAGE-1"),"Unsupported package manifest");
        String[] identity=lines[1].trim().split(" +"); require(identity.length==3,"Invalid package identity");
        String id=identity[0], version=identity[1], firmware=lines[2];
        require(id.length()<=40 && !id.equals("NpmManager") && (id.equals("NbtAad") || id.matches("Npm[A-Za-z0-9]+")),"Unmanaged or reserved plugin ID");
        require(version.matches("[0-9]{1,3}[.][0-9]{1,3}[.][0-9]{1,3}"),"Invalid version");
        require(identity[2].equals(id.equals("NbtAad")?"android-auto":"pluginapp"),"Wrong package type");
        require(firmware.matches("[a-f0-9]{64}") && lines[3].equals("requires 0"),"Firmware fingerprint or dependency declaration invalid");
        List<String> names=new ArrayList<>(); if(id.equals("NbtAad")) names.add("nbt-aad");
        names.addAll(Arrays.asList("lib"+id+".so",id+".manifest",id+".xml",id+"_ALL_Texts.zip",id+"_ALL_Images.zip"));
        require(lines.length==4+names.size() && blobs.size()==names.size()+1,"Incomplete or unexpected package contents");
        long payload=0;
        for(int i=0;i<names.size();i++) {
            String name=names.get(i); String[] fields=lines[i+4].trim().split(" +");
            require(fields.length==3 && fields[2].equals(name) && fields[0].matches("[a-f0-9]{64}") && fields[1].matches("[0-9]{1,9}"),"Invalid file record");
            Blob b=blobs.get(name);
            require(b!=null && b.size==Long.parseLong(fields[1]) && b.hash.equals(fields[0]),"Hash/size mismatch: "+name);
            payload+=b.size;
            if(name.endsWith(".so") || name.equals("nbt-aad")) {
                byte[] h=b.header; int type=name.equals("nbt-aad")?2:3;
                require(h.length>=52 && h[0]==127 && h[1]==69 && h[2]==76 && h[3]==70 && h[4]==1 && h[5]==1 && h[6]==1 && h[16]==type && h[17]==0 && h[18]==40 && h[19]==0,"Expected ARM ELF32 LE: "+name);
            }
        }
        require(payload<=MAX_TOTAL,"Package exceeds 128 MiB");
        return new Report(id,version,firmware,names.size(),payload);
    }
}
