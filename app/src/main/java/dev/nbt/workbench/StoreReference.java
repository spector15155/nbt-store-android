package dev.nbt.workbench;
import java.security.MessageDigest;

/** A bootstrap reference identifies a kit, not the integrity or health of all installed files. */
final class StoreReference {
    record Result(String state,String label) {}
    static Result identify(int code,byte[] bytes,String selected)throws Exception{
        if(code==71)return new Result("NONE","On HU: no readable store kit reference");
        if(code!=0||bytes.length==0||bytes.length>32768)return new Result("UNKNOWN","On HU: kit reference unavailable");
        StringBuilder hex=new StringBuilder();for(byte b:MessageDigest.getInstance("SHA-256").digest(bytes))hex.append(String.format(java.util.Locale.ROOT,"%02x",b&255));String digest=hex.toString();
        if(digest.equals(selected))return new Result("CURRENT","On HU: bundled kit reference · files not yet verified");
        if(digest.equals(StoreBaseline.HASHES.get("bootstrap.npm")))return new Result("BASELINE","On HU: previous 0.1.4 kit reference · update available");
        return new Result("OTHER","On HU: a different kit reference · check before changing files");
    }
}
