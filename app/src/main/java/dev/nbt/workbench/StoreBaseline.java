package dev.nbt.workbench;
import java.util.*;
/** Exact approved predecessor, paired with native store_baseline.hpp. Never accepts generic files. */
final class StoreBaseline {
    static final Map<String,String> HASHES;
    static {Map<String,String> m=new LinkedHashMap<>();
        m.put("libNpmManager.so","5e1c76788e4d2ed76b9178e43d1a778e653ad9efd908d127c657de98ee7593d0");
        m.put("NpmManager.manifest","f1ebeb58de1442dd86a4735d73453e51e8d9025b00c01db23de772efa9c10094");
        m.put("NpmManager.xml","bb61afd73102eaaa311066d851938ea3de08a12783d6aee01dc74349d2ea1218");
        m.put("NpmManager_ALL_Texts.zip","f5a7b7f512914b4e2ae3875a0239bd1c13a1fe5921ff124944435cfa5f0d18fe");
        m.put("NpmManager_ALL_Images.zip","e596ad148c8dbd9143283739ed74b2e68397564e9367885f4e1d0dbfc2ea5945");
        m.put("nbtpm","778d21bd739daab647d7b7a668c1fa9e8e91fa6765cc298d86b6cfbe99899364");
        m.put("nbtpm-inspect","9944a35072fb8014ff6f99bf06d78d257a11267297622c643d9530c8a4fb2dc4");
        m.put("nbtpm-boot-guard","fbe45b572c0b09aa44898bde29dbd6f34ff02cac19f8f9dbb5639b647cf9f00b");
        m.put("bootstrap.npm","23c486a6458ed0463fc752df8f4d71fa60b3d72fd19c866743ce7388bcf34617");
        HASHES=Collections.unmodifiableMap(m);
    }
}
