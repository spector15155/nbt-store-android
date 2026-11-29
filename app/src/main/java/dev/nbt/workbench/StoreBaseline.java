package dev.nbt.workbench;
import java.util.*;
/** Exact approved predecessors, paired with native store_baseline.hpp. Never accepts generic files. */
final class StoreBaseline {
    static final Map<String,String> HASHES, RECENT, RELEASE_018, RELEASE_019;
    static final List<Map<String,String>> PREDECESSORS;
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
        Map<String,String> r=new LinkedHashMap<>();
        r.put("libNpmManager.so","64d6efe0e9be17a0918492aca0893cb1dc7bb4dfb3d51d039bf2134126da092b");
        r.put("NpmManager.manifest","f1ebeb58de1442dd86a4735d73453e51e8d9025b00c01db23de772efa9c10094");
        r.put("NpmManager.xml","3314c5e130444f3f2525fce2df93a18a1e96c50c6a2c7e88f2c996f3ed9ed326");
        r.put("NpmManager_ALL_Texts.zip","353c8877dcb5fd83320a66499ea181dd2db8fb844f3bbca4be3c7493464cae4e");
        r.put("NpmManager_ALL_Images.zip","e596ad148c8dbd9143283739ed74b2e68397564e9367885f4e1d0dbfc2ea5945");
        r.put("nbtpm","2aefbf9f76106c9585245b20ceb1437cf7d46b7bd59f651e0a76008e31dccd1e");
        r.put("nbtpm-inspect","668ea13e150e98ed49396f6f524935e5958077243d71f2ea60d25c44942455bd");
        r.put("nbtpm-boot-guard","50ddb8224c964aacee770907e50e99ba8d4336c51ffd2c2d2b1d007c3070cfc4");
        r.put("bootstrap.npm","44769b7356ad5c9e2500e7a591bea981cdea8c18ff65ea54edd154082843d5d3");
        RECENT=Collections.unmodifiableMap(r);
        Map<String,String> p=new LinkedHashMap<>();
        p.put("libNpmManager.so","526d76069c88c25a06b0cdd44250a2d0d0363543f613380c8a958d4574b57453");
        p.put("NpmManager.manifest","f1ebeb58de1442dd86a4735d73453e51e8d9025b00c01db23de772efa9c10094");
        p.put("NpmManager.xml","3314c5e130444f3f2525fce2df93a18a1e96c50c6a2c7e88f2c996f3ed9ed326");
        p.put("NpmManager_ALL_Texts.zip","353c8877dcb5fd83320a66499ea181dd2db8fb844f3bbca4be3c7493464cae4e");
        p.put("NpmManager_ALL_Images.zip","e596ad148c8dbd9143283739ed74b2e68397564e9367885f4e1d0dbfc2ea5945");
        p.put("nbtpm","2aefbf9f76106c9585245b20ceb1437cf7d46b7bd59f651e0a76008e31dccd1e");
        p.put("nbtpm-inspect","668ea13e150e98ed49396f6f524935e5958077243d71f2ea60d25c44942455bd");
        p.put("nbtpm-boot-guard","50ddb8224c964aacee770907e50e99ba8d4336c51ffd2c2d2b1d007c3070cfc4");
        p.put("bootstrap.npm","5311f88a2a472405c78dff6a35c7742ff273b17e74ca21490acaa478bed8d572");
        RELEASE_018=Collections.unmodifiableMap(p);
        Map<String,String> q=new LinkedHashMap<>();
        q.put("libNpmManager.so","a5189f4a460a1128a7cf163f0e82990a98ba7be43b76f0a6baea4936fb76cf0d");
        q.put("NpmManager.manifest","f1ebeb58de1442dd86a4735d73453e51e8d9025b00c01db23de772efa9c10094");
        q.put("NpmManager.xml","3314c5e130444f3f2525fce2df93a18a1e96c50c6a2c7e88f2c996f3ed9ed326");
        q.put("NpmManager_ALL_Texts.zip","353c8877dcb5fd83320a66499ea181dd2db8fb844f3bbca4be3c7493464cae4e");
        q.put("NpmManager_ALL_Images.zip","e596ad148c8dbd9143283739ed74b2e68397564e9367885f4e1d0dbfc2ea5945");
        q.put("nbtpm","31c278b2fc9725cbacaa27d2ae14b605f86db1d05c5a81556d526d5ea71d9cbc");
        q.put("nbtpm-inspect","668ea13e150e98ed49396f6f524935e5958077243d71f2ea60d25c44942455bd");
        q.put("nbtpm-boot-guard","50ddb8224c964aacee770907e50e99ba8d4336c51ffd2c2d2b1d007c3070cfc4");
        q.put("bootstrap.npm","954227beec20008fad15dd02f1b5a46b7e2d99020637f94ce0654933fdb59347");
        RELEASE_019=Collections.unmodifiableMap(q);
        PREDECESSORS=List.of(HASHES,RECENT,RELEASE_018,RELEASE_019);
    }
    static boolean containsKit(String kit){return PREDECESSORS.stream().anyMatch(candidate->candidate.get("bootstrap.npm").equals(kit));}
    static Map<String,String> forTrial(String trial,String fp){
        for(Map<String,String> candidate:PREDECESSORS)
            if((fp+"\n"+candidate.get("NpmManager.manifest")+"\n"+candidate.get("libNpmManager.so")+"\n").equals(trial))return candidate;
        return Map.of();
    }
}
