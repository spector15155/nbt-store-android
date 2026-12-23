package dev.nbt.workbench;
import java.util.*;
/** Exact approved predecessors, paired with native store_baseline.hpp. Never accepts generic files. */
final class StoreBaseline {
    static final Map<String,String> HASHES, RECENT, RELEASE_018, RELEASE_019, RELEASE_0110, RELEASE_0111, RELEASE_0112, RELEASE_0113, RELEASE_0114, RELEASE_0115, RELEASE_0116, RELEASE_0117, RELEASE_0119, RELEASE_0120;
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
        Map<String,String> t=new LinkedHashMap<>();
        t.put("libNpmManager.so","32ff93f43df0a1dbe8cf5ec10721c4a31f346f953feaa3a5a5553d4aed23ffa0");
        t.put("NpmManager.manifest","f1ebeb58de1442dd86a4735d73453e51e8d9025b00c01db23de772efa9c10094");
        t.put("NpmManager.xml","2a1bc0174b83647e3b13ba7373d180a76e9aef7f566a46e455f343127ba950d2");
        t.put("NpmManager_ALL_Texts.zip","ab00f10a71d3499160990f22a0afaf1842bc8f7e4db39c222f72bb50b69c4d0f");
        t.put("NpmManager_ALL_Images.zip","e596ad148c8dbd9143283739ed74b2e68397564e9367885f4e1d0dbfc2ea5945");
        t.put("nbtpm","31c278b2fc9725cbacaa27d2ae14b605f86db1d05c5a81556d526d5ea71d9cbc");
        t.put("nbtpm-inspect","668ea13e150e98ed49396f6f524935e5958077243d71f2ea60d25c44942455bd");
        t.put("nbtpm-boot-guard","50ddb8224c964aacee770907e50e99ba8d4336c51ffd2c2d2b1d007c3070cfc4");
        t.put("bootstrap.npm","00543784ed2a3dc521899723e0e6edbd70b9223086a21d48440870ca3d9d85cb");
        RELEASE_0110=Collections.unmodifiableMap(t);
        Map<String,String> u=new LinkedHashMap<>();
        u.put("libNpmManager.so","b7f41651aa111ced18e5ed20055397af3b4c09cb3cd5e847edc82c969ce050ff");
        u.put("NpmManager.manifest","f1ebeb58de1442dd86a4735d73453e51e8d9025b00c01db23de772efa9c10094");
        u.put("NpmManager.xml","2a1bc0174b83647e3b13ba7373d180a76e9aef7f566a46e455f343127ba950d2");
        u.put("NpmManager_ALL_Texts.zip","ab00f10a71d3499160990f22a0afaf1842bc8f7e4db39c222f72bb50b69c4d0f");
        u.put("NpmManager_ALL_Images.zip","e596ad148c8dbd9143283739ed74b2e68397564e9367885f4e1d0dbfc2ea5945");
        u.put("nbtpm","31c278b2fc9725cbacaa27d2ae14b605f86db1d05c5a81556d526d5ea71d9cbc");
        u.put("nbtpm-inspect","668ea13e150e98ed49396f6f524935e5958077243d71f2ea60d25c44942455bd");
        u.put("nbtpm-boot-guard","50ddb8224c964aacee770907e50e99ba8d4336c51ffd2c2d2b1d007c3070cfc4");
        u.put("bootstrap.npm","2450fcb597afa3050a61b4ffbb7e0c653428005c3e48014d360da5f7e2baa66e");
        RELEASE_0111=Collections.unmodifiableMap(u);
        Map<String,String> v=new LinkedHashMap<>();
        v.put("libNpmManager.so","b7f41651aa111ced18e5ed20055397af3b4c09cb3cd5e847edc82c969ce050ff");
        v.put("NpmManager.manifest","f1ebeb58de1442dd86a4735d73453e51e8d9025b00c01db23de772efa9c10094");
        v.put("NpmManager.xml","ba411792f12bd4175d9d3a584b9aa72d970bc485b4f906113224d8620976f860");
        v.put("NpmManager_ALL_Texts.zip","0354dd384828d93415e61aad1c602ad95224078f9f71bef527b5e1d86586f7ae");
        v.put("NpmManager_ALL_Images.zip","e596ad148c8dbd9143283739ed74b2e68397564e9367885f4e1d0dbfc2ea5945");
        v.put("nbtpm","31c278b2fc9725cbacaa27d2ae14b605f86db1d05c5a81556d526d5ea71d9cbc");
        v.put("nbtpm-inspect","668ea13e150e98ed49396f6f524935e5958077243d71f2ea60d25c44942455bd");
        v.put("nbtpm-boot-guard","50ddb8224c964aacee770907e50e99ba8d4336c51ffd2c2d2b1d007c3070cfc4");
        v.put("bootstrap.npm","fbbc098126b4e8b67dcdc4cd7d9d5acfbb23f3ad8d452b78102ebd9d8a8e9690");
        RELEASE_0112=Collections.unmodifiableMap(v);
        RELEASE_0113=Map.of(
            "libNpmManager.so","9818a073c698aae59e3f58127aaa8b4086ebe36186c52fb7a3548f4a3fcc24c9",
            "NpmManager.manifest","f1ebeb58de1442dd86a4735d73453e51e8d9025b00c01db23de772efa9c10094",
            "NpmManager.xml","25b54b9e47e877e54739827f581046d4f44a8447f53c7a4809055e9425f9a608",
            "NpmManager_ALL_Texts.zip","b506b0a9d964559443fa66698d6e135ef7ace1c7406522942fb867b6b2a7b166",
            "NpmManager_ALL_Images.zip","e596ad148c8dbd9143283739ed74b2e68397564e9367885f4e1d0dbfc2ea5945",
            "nbtpm","31c278b2fc9725cbacaa27d2ae14b605f86db1d05c5a81556d526d5ea71d9cbc",
            "nbtpm-inspect","668ea13e150e98ed49396f6f524935e5958077243d71f2ea60d25c44942455bd",
            "nbtpm-boot-guard","50ddb8224c964aacee770907e50e99ba8d4336c51ffd2c2d2b1d007c3070cfc4",
            "bootstrap.npm","60a6343207d59b117701de8dc0e1c917a46f4620761e121284ce2ff83e361aeb");
        RELEASE_0114=Map.of(
            "libNpmManager.so","cc04da01f386a7fb134f3dc3ea911359599ab6a13dbb4f891e61db6cda3aaafe",
            "NpmManager.manifest","f1ebeb58de1442dd86a4735d73453e51e8d9025b00c01db23de772efa9c10094",
            "NpmManager.xml","25b54b9e47e877e54739827f581046d4f44a8447f53c7a4809055e9425f9a608",
            "NpmManager_ALL_Texts.zip","b506b0a9d964559443fa66698d6e135ef7ace1c7406522942fb867b6b2a7b166",
            "NpmManager_ALL_Images.zip","e596ad148c8dbd9143283739ed74b2e68397564e9367885f4e1d0dbfc2ea5945",
            "nbtpm","14c041caf38574b4c2ae3b726b067b546ec207162a029754a1554afb23b35a2a",
            "nbtpm-inspect","668ea13e150e98ed49396f6f524935e5958077243d71f2ea60d25c44942455bd",
            "nbtpm-boot-guard","50ddb8224c964aacee770907e50e99ba8d4336c51ffd2c2d2b1d007c3070cfc4",
            "bootstrap.npm","8e614a16765e0b6a757d41a48362bdf82842de3ffe62b787303e788838486ac2");
        RELEASE_0115=Map.of(
            "libNpmManager.so","46e2167e91e6cd5b1d66b3f535f6a91c15262ac04c2c4cbdc241b33640bfba2b",
            "NpmManager.manifest","f1ebeb58de1442dd86a4735d73453e51e8d9025b00c01db23de772efa9c10094",
            "NpmManager.xml","25b54b9e47e877e54739827f581046d4f44a8447f53c7a4809055e9425f9a608",
            "NpmManager_ALL_Texts.zip","b506b0a9d964559443fa66698d6e135ef7ace1c7406522942fb867b6b2a7b166",
            "NpmManager_ALL_Images.zip","e596ad148c8dbd9143283739ed74b2e68397564e9367885f4e1d0dbfc2ea5945",
            "nbtpm","0349a697ea8638d149ef59b6c0ebea5d63ccbc17ea5e53b62234e7dbd3ab782e",
            "nbtpm-inspect","668ea13e150e98ed49396f6f524935e5958077243d71f2ea60d25c44942455bd",
            "nbtpm-boot-guard","71086be71701aca0bee6723fd8b105a08c0efb7d6d7eb48d7bf2eab8620704ea",
            "bootstrap.npm","d6b240ac518dc7d4ca831daed53f69c7bfe759abaaeedde886d1ef19d830c0dc");
        RELEASE_0116=Map.of(
            "libNpmManager.so","eb4486b5529bff54735a633df3675e3138d9c2aad6f8800311688ed10e0d0eee",
            "NpmManager.manifest","f1ebeb58de1442dd86a4735d73453e51e8d9025b00c01db23de772efa9c10094",
            "NpmManager.xml","25b54b9e47e877e54739827f581046d4f44a8447f53c7a4809055e9425f9a608",
            "NpmManager_ALL_Texts.zip","b506b0a9d964559443fa66698d6e135ef7ace1c7406522942fb867b6b2a7b166",
            "NpmManager_ALL_Images.zip","e596ad148c8dbd9143283739ed74b2e68397564e9367885f4e1d0dbfc2ea5945",
            "nbtpm","5a695e09726b711b68d09e76f94fc3f35b781e053b9b72a125bbc41544073945",
            "nbtpm-inspect","668ea13e150e98ed49396f6f524935e5958077243d71f2ea60d25c44942455bd",
            "nbtpm-boot-guard","83acc5b2f641bb3c9b9a10dc1ae9abff08f5d60bcc8a7d133d0a5e699ecbb107",
            "bootstrap.npm","9b9dce9d368ed034ae069286794d4bfdeac605e4224e0d43fddbb1c32447ec99");
        RELEASE_0117=Map.of(
            "libNpmManager.so","eb4486b5529bff54735a633df3675e3138d9c2aad6f8800311688ed10e0d0eee",
            "NpmManager.manifest","f1ebeb58de1442dd86a4735d73453e51e8d9025b00c01db23de772efa9c10094",
            "NpmManager.xml","25b54b9e47e877e54739827f581046d4f44a8447f53c7a4809055e9425f9a608",
            "NpmManager_ALL_Texts.zip","b506b0a9d964559443fa66698d6e135ef7ace1c7406522942fb867b6b2a7b166",
            "NpmManager_ALL_Images.zip","e596ad148c8dbd9143283739ed74b2e68397564e9367885f4e1d0dbfc2ea5945",
            "nbtpm","23b8dbe9c4f5fe6fd855583376ba893688d3f0291fd6331420dfb1e55ea091b3",
            "nbtpm-inspect","668ea13e150e98ed49396f6f524935e5958077243d71f2ea60d25c44942455bd",
            "nbtpm-boot-guard","83acc5b2f641bb3c9b9a10dc1ae9abff08f5d60bcc8a7d133d0a5e699ecbb107",
            "bootstrap.npm","521ab89f8f61ab01f381fe0cb3c1d98c0ebcc5da6156ed599b475e961c1fca63");
        RELEASE_0119=Map.of(
            "libNpmManager.so","68b0eb058402718ce324cdec695867a79941486050590d284126cc244f2591f4",
            "NpmManager.manifest","f1ebeb58de1442dd86a4735d73453e51e8d9025b00c01db23de772efa9c10094",
            "NpmManager.xml","25b54b9e47e877e54739827f581046d4f44a8447f53c7a4809055e9425f9a608",
            "NpmManager_ALL_Texts.zip","b506b0a9d964559443fa66698d6e135ef7ace1c7406522942fb867b6b2a7b166",
            "NpmManager_ALL_Images.zip","e596ad148c8dbd9143283739ed74b2e68397564e9367885f4e1d0dbfc2ea5945",
            "nbtpm","23b8dbe9c4f5fe6fd855583376ba893688d3f0291fd6331420dfb1e55ea091b3",
            "nbtpm-inspect","668ea13e150e98ed49396f6f524935e5958077243d71f2ea60d25c44942455bd",
            "nbtpm-boot-guard","83acc5b2f641bb3c9b9a10dc1ae9abff08f5d60bcc8a7d133d0a5e699ecbb107",
            "bootstrap.npm","aa198a3dc788fea9337014021898f58c1107829f0c65e2a799cffdbd76816fd0");
        RELEASE_0120=Map.of(
            "libNpmManager.so","8144083a7739bafb5db2e9fc507bc15e008d38785c0fd1ccf24f79b7bd40e3d6",
            "NpmManager.manifest","f1ebeb58de1442dd86a4735d73453e51e8d9025b00c01db23de772efa9c10094",
            "NpmManager.xml","25b54b9e47e877e54739827f581046d4f44a8447f53c7a4809055e9425f9a608",
            "NpmManager_ALL_Texts.zip","b506b0a9d964559443fa66698d6e135ef7ace1c7406522942fb867b6b2a7b166",
            "NpmManager_ALL_Images.zip","e596ad148c8dbd9143283739ed74b2e68397564e9367885f4e1d0dbfc2ea5945",
            "nbtpm","ec03cd9e1748cc653a615e05b4bba3e53e8f8e2779ed8a25520270b10ec52287",
            "nbtpm-inspect","668ea13e150e98ed49396f6f524935e5958077243d71f2ea60d25c44942455bd",
            "nbtpm-boot-guard","83acc5b2f641bb3c9b9a10dc1ae9abff08f5d60bcc8a7d133d0a5e699ecbb107",
            "bootstrap.npm","936312201f7ccff9d790e487665bee65a186a14acdd523ee494dbc0912a11724");
        PREDECESSORS=List.of(HASHES,RECENT,RELEASE_018,RELEASE_019,RELEASE_0110,RELEASE_0111,RELEASE_0112,RELEASE_0113,RELEASE_0114,RELEASE_0115,RELEASE_0116,RELEASE_0117,RELEASE_0119,RELEASE_0120);
    }
    static boolean containsKit(String kit){return PREDECESSORS.stream().anyMatch(candidate->candidate.get("bootstrap.npm").equals(kit));}
    static Map<String,String> forTrial(String trial,String fp){
        for(Map<String,String> candidate:PREDECESSORS)
            if((fp+"\n"+candidate.get("NpmManager.manifest")+"\n"+candidate.get("libNpmManager.so")+"\n").equals(trial))return candidate;
        return Map.of();
    }
}
