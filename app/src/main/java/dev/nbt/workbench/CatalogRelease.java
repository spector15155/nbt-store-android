package dev.nbt.workbench;

import java.util.*;

public final class CatalogRelease {
    static final String AA_ID="com.github.sq00ky.android-auto";
    final String repository,sourceName,id,name,version,tag,assetDigest,downloadUrl,notes,huId;
    String icon="",date="";
    final long assetSize;
    final boolean prerelease;

    CatalogRelease(CatalogSource source,String id,String name,String version,String tag,long size,
                   String digest,String url,String notes,boolean prerelease,String huId){
        this.repository=source.location;sourceName=source.name;
        this.id=id;this.name=name;this.version=version;this.tag=tag;assetSize=size;
        assetDigest=digest;downloadUrl=url;this.prerelease=prerelease;
        this.notes=notes.substring(0,Math.min(4000,notes.length())).trim();
        this.huId=id.equals(AA_ID)?"NbtAad":huId;
    }
    String key(){return repository+"|"+id+"|"+version+"|"+assetDigest;}
    String cacheName(){return assetDigest+".nbtpkg";}

    static int compareVersions(String a,String b){
        String[] x=a.split("[-+]",2),y=b.split("[-+]",2);
        String[] l=x[0].split("\\."),r=y[0].split("\\.");
        for(int i=0;i<Math.max(l.length,r.length);i++){
            String left=i<l.length?l[i]:"0",right=i<r.length?r[i]:"0";
            int n=left.matches("[0-9]+")&&right.matches("[0-9]+")?
                    new java.math.BigInteger(left).compareTo(new java.math.BigInteger(right)):left.compareToIgnoreCase(right);
            if(n!=0)return n;
        }
        if(a.contains("-")!=b.contains("-"))return a.contains("-")?-1:1;
        return a.contains("-")?x[1].compareToIgnoreCase(y[1]):0;
    }
}
