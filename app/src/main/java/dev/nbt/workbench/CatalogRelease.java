package dev.nbt.workbench;

import java.util.Objects;

/** One validated stable release from the configured plugin catalog repository. */
public final class CatalogRelease {
    public final String id, name, version, tag, assetName, assetDigest, downloadUrl;
    public final long assetSize;
    final String repository;
    CatalogRelease(String repository, String id, String name, String version, String tag,
                   String assetName, long assetSize, String assetDigest, String downloadUrl) {
        this.repository=repository; this.id=id; this.name=name; this.version=version; this.tag=tag;
        this.assetName=assetName; this.assetSize=assetSize; this.assetDigest=assetDigest;
        this.downloadUrl=downloadUrl;
    }
    static int compareVersions(String left, String right) {
        String[] a=left.split("\\."), b=right.split("\\.");
        for(int i=0;i<3;i++) { int c=Integer.compare(Integer.parseInt(a[i]),Integer.parseInt(b[i])); if(c!=0)return c; }
        return 0;
    }
    @Override public boolean equals(Object o) {
        if(!(o instanceof CatalogRelease)) return false;
        CatalogRelease r=(CatalogRelease)o;
        return Objects.equals(repository,r.repository) && Objects.equals(tag,r.tag) && Objects.equals(assetDigest,r.assetDigest);
    }
    @Override public int hashCode() { return Objects.hash(repository,tag,assetDigest); }
}
