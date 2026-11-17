package dev.nbt.workbench;
import java.util.*;
/** Exact approved predecessor, paired with native store_baseline.hpp. Never accepts generic files. */
final class StoreBaseline {
    static final Map<String,String> HASHES;
    static {Map<String,String> m=new LinkedHashMap<>();
        m.put("libNpmManager.so","404a6939f90acd3e57aa27887cc71cd46205afbc4fdf164395aeb401b0f21abd");
        m.put("NpmManager.manifest","f1ebeb58de1442dd86a4735d73453e51e8d9025b00c01db23de772efa9c10094");
        m.put("NpmManager.xml","70e0afc8c96079e7258db2bb152c37a4d3eabe1210134021a8c6e5f8c1284b47");
        m.put("NpmManager_ALL_Texts.zip","7c56b4137ef49dedcf090bae245f67cd1c6c2eb1a5f50ebabf42369daf2886f9");
        m.put("NpmManager_ALL_Images.zip","e596ad148c8dbd9143283739ed74b2e68397564e9367885f4e1d0dbfc2ea5945");
        m.put("nbtpm","778d21bd739daab647d7b7a668c1fa9e8e91fa6765cc298d86b6cfbe99899364");
        m.put("nbtpm-inspect","9944a35072fb8014ff6f99bf06d78d257a11267297622c643d9530c8a4fb2dc4");
        m.put("nbtpm-boot-guard","fbe45b572c0b09aa44898bde29dbd6f34ff02cac19f8f9dbb5639b647cf9f00b");
        m.put("bootstrap.npm","40dc2a49ba6145e8f928514d3b5b56ce407ede15f38924f7dbb1f2c38424e8e9");
        HASHES=Collections.unmodifiableMap(m);
    }
}
