package dev.nbt.workbench;

import java.io.File;
import java.util.Collections;
import java.util.List;

/** Verified catalog archive. Bytes remain the release asset; this model never installs it. */
public final class CatalogPackage {
    public enum Kind { ANDROID_AUTO, AA_TILE_PROGRAM, PLUGIN_APP }
    public static final class FileRecord {
        public final String name, sha256;
        public final long size;
        FileRecord(String name, long size, String sha256) { this.name=name; this.size=size; this.sha256=sha256; }
    }
    public final CatalogRelease release;
    public final Kind kind;
    public final String packageId, packageVersion, firmware;
    public final File verifiedFile;
    public final List<FileRecord> files;
    CatalogPackage(CatalogRelease release, Kind kind, String packageId, String packageVersion,
                   String firmware, File verifiedFile, List<FileRecord> files) {
        this.release=release; this.kind=kind; this.packageId=packageId; this.packageVersion=packageVersion;
        this.firmware=firmware; this.verifiedFile=verifiedFile;
        this.files=Collections.unmodifiableList(files);
    }
}
