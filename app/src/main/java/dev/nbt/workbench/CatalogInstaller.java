package dev.nbt.workbench;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.zip.*;

/** Convert the catalog's flat ZIP to the same constrained install plan as a local nbtpkg. */
final class CatalogInstaller {
    private CatalogInstaller(){}

    static boolean needsPlayer(CatalogPackage pkg){
        if(pkg.kind!=CatalogPackage.Kind.ANDROID_AUTO)return false;
        for(CatalogPackage.FileRecord row:pkg.files)if(row.name.equals("kombi-player"))return false;
        return CatalogRelease.compareVersions(pkg.packageVersion,"1.9.133")>=0;
    }

    private static void entry(ZipOutputStream out,String name,long size,long crc,InputStream input)throws IOException{
        ZipEntry member=new ZipEntry(name);
        member.setMethod(ZipEntry.STORED);
        member.setSize(size);
        member.setCompressedSize(size);
        member.setCrc(crc);
        member.setTime(946684800000L);
        out.putNextEntry(member);
        byte[] buffer=new byte[32768];
        long count=0;
        for(int n;(n=input.read(buffer))!=-1;){
            count+=n;
            if(count>size)throw new IOException("Unexpected size for "+name);
            out.write(buffer,0,n);
        }
        out.closeEntry();
    }

    static void write(CatalogPackage pkg,byte[] supplement,File output)throws IOException{
        boolean aa=pkg.kind==CatalogPackage.Kind.ANDROID_AUTO;
        boolean tile=pkg.kind==CatalogPackage.Kind.AA_TILE_PROGRAM;
        if(!aa && !tile && !pkg.packageId.matches("Npm(?!Manager)[A-Za-z0-9]{1,37}"))
            throw new IOException("Unsupported PluginApp identity");
        String id=aa?"com.github.sq00ky.android-auto":tile?"aa-tile":"store."+pkg.packageId.toLowerCase(Locale.ROOT);
        String label=aa?"Android Auto":tile?"Android Auto tile":pkg.packageId;
        if(!pkg.packageVersion.matches("[0-9]{1,3}([.][0-9]{1,3}){2}"))throw new IOException("Invalid catalog version");
        List<CatalogPackage.FileRecord> rows=new ArrayList<>(pkg.files);
        if(needsPlayer(pkg)){
            if(supplement==null || !pkg.packageVersion.equals("1.9.133") ||
                    !CatalogRepository.sha256(supplement).equals(CatalogRepository.PLAYER_133))
                throw new IOException("Missing or invalid matching kombi-player");
            rows.add(new CatalogPackage.FileRecord("kombi-player",supplement.length,CatalogRepository.PLAYER_133));
        }
        List<String> contents=new ArrayList<>(), files=new ArrayList<>();
        for(CatalogPackage.FileRecord row:rows){
            String name=row.name;
            if(!name.matches("[A-Za-z0-9_-][A-Za-z0-9_.-]*") || !row.sha256.matches("[a-f0-9]{64}"))
                throw new IOException("Invalid catalog member");
            boolean executable=(aa && (name.equals("nbt-aad")||name.equals("kombi-player"))) || (tile && name.equals("aa-tile"));
            String target=executable?"${app}/"+name:"${plugins}/"+pkg.packageId+"/"+name;
            contents.add("{\"path\":\""+name+"\",\"size\":"+row.size+",\"sha256\":\""+row.sha256+"\"}");
            files.add("{\"src\":\""+name+"\",\"dest\":\""+target+"\",\"mode\":\""+(executable?"0755":"0644")+"\"}");
        }
        String services=aa?",\"serialServices\":[{\"name\":\"AndroidAuto\",\"program\":\"nbt-aad\"}]":"";
        String json="{\"manifestVersion\":1,\"id\":\""+id+"\",\"name\":\""+label+"\",\"version\":\""+pkg.packageVersion+
                "\",\"contents\":["+String.join(",",contents)+"],\"install\":{\"files\":["+String.join(",",files)+"]"+
                services+",\"reboot\":\""+(tile?"none":"hmi-restart")+"\"}}";
        byte[] manifest=json.getBytes(StandardCharsets.UTF_8);
        try(ZipFile zip=new ZipFile(pkg.verifiedFile);
            ZipOutputStream out=new ZipOutputStream(new BufferedOutputStream(new FileOutputStream(output)))){
            CRC32 crc=new CRC32();
            crc.update(manifest);
            entry(out,"manifest.json",manifest.length,crc.getValue(),new ByteArrayInputStream(manifest));
            for(CatalogPackage.FileRecord row:rows){
                if(supplement!=null && row.name.equals("kombi-player")){
                    crc.reset();crc.update(supplement);
                    entry(out,row.name,row.size,crc.getValue(),new ByteArrayInputStream(supplement));
                }else{
                    ZipEntry src=zip.getEntry(row.name);
                    if(src==null || src.getSize()!=row.size)throw new IOException("Catalog archive changed");
                    try(InputStream input=zip.getInputStream(src)){entry(out,row.name,row.size,src.getCrc(),input);}
                }
            }
        }
    }
}
