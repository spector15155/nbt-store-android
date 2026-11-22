package dev.nbt.workbench;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import java.util.zip.*;

/** Host checks for .nbtpkg verify rules; no Bluetooth or HU access. */
public final class NbtpkgArchiveTest {
    public static void main(String[] args) throws Exception {
        acceptsAaSampleWhenPresent();
        refusesHooksAndAbsoluteDest();
        refusesContentDigestMismatch();
        System.out.println("NbtpkgArchiveTest OK");
    }

    private static void acceptsAaSampleWhenPresent() throws Exception {
        File sample=aaSample();
        if(sample==null){ System.out.println("AA sample absent; skipping positive archive check"); return; }
        File dir=File.createTempFile("nbtpkg-cache",".dir"); dir.delete(); dir.mkdirs();
        try(InputStream in=new FileInputStream(sample)){
            NbtpkgArchive.Verified v=NbtpkgArchive.verify(in,dir);
            check(v.manifest.id.equals("com.github.sq00ky.android-auto"));
            check(v.manifest.version.equals("1.9.117"));
            check(v.manifest.reboot.equals("hmi-restart"));
            check(v.manifest.serialServices.size()==1);
            check(v.manifest.serialServices.get(0).name.equals("AndroidAuto"));
            check(!v.manifest.placements.isEmpty());
            check(!v.manifest.laterFormat);
        } finally { deleteTree(dir); }
    }

    private static void refusesHooksAndAbsoluteDest() throws Exception {
        byte[] payload="hello".getBytes(StandardCharsets.UTF_8);
        String digest=sha256(payload);
        String manifest="{\"manifestVersion\":1,\"id\":\"com.example.bad\",\"name\":\"Bad\",\"version\":\"1.0.0\","
                +"\"contents\":[{\"path\":\"payload/bin/x\",\"size\":"+payload.length+",\"sha256\":\""+digest+"\"}],"
                +"\"install\":{\"files\":[{\"src\":\"payload/bin/x\",\"dest\":\"/fs/sda0/opt/aa/x\",\"mode\":\"0755\"}],"
                +"\"hooks\":{\"postInstall\":{\"script\":\"scripts/x.sh\"}}}}";
        expectRefuse(build(manifest, Map.of("payload/bin/x",payload)),"runs-scripts","modifies-system");
    }

    private static void refusesContentDigestMismatch() throws Exception {
        byte[] payload="hello".getBytes(StandardCharsets.UTF_8);
        String wrong=sha256("other".getBytes(StandardCharsets.UTF_8));
        String manifest="{\"manifestVersion\":1,\"id\":\"com.example.mismatch\",\"name\":\"Mismatch\",\"version\":\"1.0.0\","
                +"\"contents\":[{\"path\":\"payload/bin/x\",\"size\":"+payload.length+",\"sha256\":\""+wrong+"\"}],"
                +"\"install\":{\"files\":[{\"src\":\"payload/bin/x\",\"dest\":\"${app}/bin/x\",\"mode\":\"0755\"}]}}";
        expectRefuse(build(manifest, Map.of("payload/bin/x",payload)),"bad-archive");
    }

    private static void expectRefuse(byte[] zip,String... codes) throws Exception {
        File dir=File.createTempFile("nbtpkg-neg",".dir"); dir.delete(); dir.mkdirs();
        try{
            NbtpkgArchive.verify(new ByteArrayInputStream(zip),dir);
            throw new AssertionError("expected refusal");
        }catch(NbtpkgFormatException e){
            boolean ok=false;
            for(String code:codes) if(code.equals(e.code)) ok=true;
            check(ok);
        } finally { deleteTree(dir); }
    }

    private static byte[] build(String manifestJson, Map<String,byte[]> members) throws Exception {
        ByteArrayOutputStream raw=new ByteArrayOutputStream();
        try(ZipOutputStream zip=new ZipOutputStream(raw)){
            zip.setMethod(ZipOutputStream.STORED);
            putStored(zip,"manifest.json",manifestJson.getBytes(StandardCharsets.UTF_8));
            List<String> names=new ArrayList<>(members.keySet());
            Collections.sort(names);
            for(String name:names) putStored(zip,name,members.get(name));
        }
        return raw.toByteArray();
    }

    private static void putStored(ZipOutputStream zip,String name,byte[] data) throws Exception {
        ZipEntry e=new ZipEntry(name);
        e.setMethod(ZipEntry.STORED);
        e.setSize(data.length);
        e.setCompressedSize(data.length);
        CRC32 crc=new CRC32(); crc.update(data); e.setCrc(crc.getValue());
        zip.putNextEntry(e); zip.write(data); zip.closeEntry();
    }

    private static File aaSample(){
        String[] candidates={
            System.getenv("NBTPKG_AA_SAMPLE"),
            ".." + File.separator + ".." + File.separator + ".." + File.separator + ".." + File.separator + ".." + File.separator + "nbt-plugin-manager" + File.separator + "tests" + File.separator + "fixtures" + File.separator + "aa-1.9.117.nbtpkg",
            System.getProperty("java.io.tmpdir")+File.separator+"nbtpkg-sample"+File.separator+"aa.nbtpkg",
            "C:"+File.separator+"Users"+File.separator+"SPC"+File.separator+"AppData"+File.separator+"Local"+File.separator+"Temp"+File.separator+"nbtpkg-sample"+File.separator+"aa.nbtpkg"
        };
        for(String path:candidates){
            if(path==null) continue;
            File f=new File(path);
            if(f.isFile() && f.length()>1000) return f;
        }
        return null;
    }

    private static String sha256(byte[] data) throws Exception {
        byte[] d=MessageDigest.getInstance("SHA-256").digest(data);
        StringBuilder s=new StringBuilder();
        for(byte b:d) s.append(String.format(Locale.ROOT,"%02x",b&255));
        return s.toString();
    }

    private static void deleteTree(File root){
        File[] kids=root.listFiles();
        if(kids!=null) for(File kid:kids) deleteTree(kid);
        root.delete();
    }

    private static void check(boolean ok){ if(!ok) throw new AssertionError("check failed"); }
}
