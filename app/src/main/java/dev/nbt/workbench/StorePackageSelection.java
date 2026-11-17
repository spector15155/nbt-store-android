package dev.nbt.workbench;

import java.io.*;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;

/** Bounded private staging. Original ZIP bytes are retained; existing selections are never overwritten. */
final class StorePackageSelection {
    record Selected(File archive,ManagerBundle.ImportedBundle bundle,String archiveDigest) {}
    static synchronized Selected importZip(InputStream source,File folder,String pinned)throws Exception{
        if(Files.isSymbolicLink(folder.toPath())||!folder.isDirectory())throw new IOException("Private package folder is unavailable");
        File raw=File.createTempFile("pick-",".part",folder),staging=new File(folder,"pick-"+UUID.randomUUID());
        ManagerBundle.ImportedBundle imported=null;
        try{
            MessageDigest digest=MessageDigest.getInstance("SHA-256");long total=0;
            try(InputStream in=source;OutputStream out=new FileOutputStream(raw)){byte[] b=new byte[16384];int n;while((n=in.read(b))!=-1){if(Thread.currentThread().isInterrupted())throw new InterruptedIOException("Selection cancelled");total+=n;if(total>65L*1024*1024)throw new IOException("Store ZIP exceeds size limit");digest.update(b,0,n);out.write(b,0,n);}}
            String hash=hex(digest.digest());
            try(InputStream in=new FileInputStream(raw)){imported=ManagerBundle.importZip(in,staging);}
            StoreKitSupport.require(imported.digest(),pinned);
            File stable=new File(folder,"selected-kit-"+pinned),archive=new File(folder,"selected-"+hash+".zip");
            if(!archive.exists()){
                long used=0;File[] candidates=folder.listFiles();if(candidates==null)throw new IOException("Cannot inspect private package storage");
                for(File file:candidates)if(file.getName().matches("selected-[0-9a-f]{64}\\.zip"))used+=file.length();
                if(used+raw.length()>64L*1024*1024)throw new IOException("Private ZIP storage limit reached. The previous package is kept; the bundled version remains available.");
            }
            if(!stable.exists()){Files.move(staging.toPath(),stable.toPath());imported=null;}
            ManagerBundle.ImportedBundle result=ManagerBundle.restore(stable,pinned);
            if(Files.isSymbolicLink(archive.toPath()))throw new IOException("Private archive is a link");
            if(!archive.exists())Files.move(raw.toPath(),archive.toPath());
            else{MessageDigest existing=MessageDigest.getInstance("SHA-256");try(InputStream in=new FileInputStream(archive)){byte[] b=new byte[16384];int n;while((n=in.read(b))!=-1)existing.update(b,0,n);}if(!hash.equals(hex(existing.digest())))throw new IOException("Saved ZIP changed");}
            return new Selected(archive,result,hash);
        }finally{
            Files.deleteIfExists(raw.toPath());
            if(imported!=null){for(File f:imported.files())Files.deleteIfExists(f.toPath());Files.deleteIfExists(staging.toPath());}
        }
    }
    private static String hex(byte[] b){StringBuilder out=new StringBuilder();for(byte v:b)out.append(String.format(Locale.ROOT,"%02x",v&255));return out.toString();}
}
