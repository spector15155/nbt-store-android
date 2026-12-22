package dev.nbt.workbench;

import java.io.*;
import java.nio.file.*;

public final class CatalogInstallTest {
    public static void main(String[] args)throws Exception{
        File file=new File(args[0]);
        String id=args[1], version=args[2];
        CatalogRelease release=new CatalogRelease(CatalogRepository.DEFAULT_REPOSITORY,id,id,version,
                id+"/v"+version,id+".zip",file.length(),CatalogRepository.sha256(Files.readAllBytes(file.toPath())),"");
        CatalogPackage pkg=CatalogRepository.inspect(release,file);
        byte[] supplement=null;
        if(CatalogInstaller.needsPlayer(pkg)){
            supplement=Files.readAllBytes(Paths.get(args[4]));
            supplement[0]^=1;
            try{
                CatalogInstaller.write(pkg,supplement,new File(args[3]));
                throw new AssertionError("Corrupt player accepted");
            }catch(IOException expected){supplement[0]^=1;}
        }
        CatalogInstaller.write(pkg,supplement,new File(args[3]));
    }
}
