package dev.nbt.workbench;

import java.io.File;
import java.io.IOException;

public final class CatalogRepositoryTest {
    public static void main(String[] args) throws Exception {
        String mode=args[1];
        if(mode.equals("version")) {
            try(var input=CatalogRepository.boundedCatalog(new java.io.ByteArrayInputStream(new byte[2*1024*1024+1]))){input.readAllBytes();throw new AssertionError("Unbounded catalog page");}catch(IOException expected){}
            if(CatalogRelease.compareVersions("5.0.0","4.99.999")<=0 || CatalogRelease.compareVersions("1.2.3","1.2.3")!=0) throw new AssertionError("numeric catalog version ordering failed");
            return;
        }
        if(mode.equals("cancel")) {
            File folder=new File(args[0]);if(!folder.mkdir())throw new AssertionError("Cannot create cancel cache");
            CatalogRepository repo=new CatalogRepository("owner/nbt-store-plugins");
            CatalogRelease release=new CatalogRelease("owner/nbt-store-plugins","demo","Demo","1.2.3","demo/v1.2.3","demo.zip",1,"0".repeat(64),"https://github.com/owner/nbt-store-plugins/releases/download/demo/v1.2.3/demo.zip");
            try{repo.download(release,folder,()->true,n->{});throw new AssertionError("Cancelled download proceeded");}
            catch(IOException expected){if(!expected.getMessage().contains("cancelled"))throw expected;}
            if(folder.list().length!=0)throw new AssertionError("Cancelled download leaked a temporary file");return;
        }
        if(mode.equals("tag")) { if(CatalogRepository.validTag(args[2])!=Boolean.parseBoolean(args[3])) throw new AssertionError("wrong release tag acceptance: "+args[2]); return; }
        if(mode.equals("asset")) {
            try { CatalogRepository.verifyAsset(new java.io.FileInputStream(args[0]),new File(args[2]),Long.parseLong(args[3]),args[4]); if(args[5].equals("reject")) throw new AssertionError("corrupt asset accepted"); }
            catch(IOException e) { if(args[5].equals("accept")) throw e; }
            return;
        }
        CatalogRelease release=new CatalogRelease("owner/nbt-store-plugins","demo","Demo","1.2.3","demo/v1.2.3","demo.zip",1,"0".repeat(64),"https://github.com/owner/nbt-store-plugins/releases/download/demo/v1.2.3/demo.zip");
        try {
            CatalogPackage result=CatalogRepository.inspect(release,new File(args[0]));
            if(mode.equals("reject")) throw new AssertionError("unsafe package accepted");
            if(result.kind!=CatalogPackage.Kind.PLUGIN_APP || !result.packageId.equals("NpmDemo") || result.files.size()!=5) throw new AssertionError("wrong package classification or file list");
        } catch(IOException e) { if(mode.equals("accept")) throw e; }
    }
}
