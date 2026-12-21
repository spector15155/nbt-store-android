package dev.nbt.workbench;

import java.io.*;
import java.nio.file.*;
import java.util.Arrays;

/** Exercise the production verifier with a real, locally signed release. */
public final class ReleaseSmoke {
    public static void main(String[] args) throws Exception {
        Path release=Paths.get(args[0]);
        File dir=Paths.get(args[1]).toFile();
        if(args.length==4){
            int current=Files.readAllBytes(dir.toPath().resolve("native-release-2"))[0]-'0';
            Files.write(dir.toPath().resolve("native-release-"+current),new byte[]{0});
            NativeRelease recovered=NativeRelease.restore(dir);
            if(!recovered.version.equals(args[2]))throw new AssertionError("Wrong recovery version");
            System.out.println("Recovered previous verified download after a cold start");
            return;
        }
        byte[] manifest=Files.readAllBytes(release.resolve("manifest.json"));
        byte[] signature=Files.readAllBytes(release.resolve("manifest.sig"));
        byte[] zip=Files.readAllBytes(release.resolve("components.zip"));
        byte[] kit=Files.readAllBytes(release.resolve("nbt-store-"+args[2]+".nbtkit"));
        NativeRelease first=NativeRelease.importKit(dir,new ByteArrayInputStream(kit));
        if(!Arrays.equals(first.hash.getBytes(),NativeRelease.current().hash.getBytes()))throw new AssertionError();
        for(int index:new int[]{0,2,2+manifest.length,kit.length-1}){
            kit[index]^=1;
            try{
                NativeRelease.importKit(dir,new ByteArrayInputStream(kit));
                throw new AssertionError("Corrupt local test kit accepted");
            }catch(IOException expected){
                if(NativeRelease.current()!=first)throw new AssertionError("Local import changed active kit");
            }finally{kit[index]^=1;}
        }
        if(!args[2].equals(first.version))throw new AssertionError("Wrong release");
        for(byte[] bytes:Arrays.asList(manifest,signature,zip)){
            bytes[0]^=1;
            try {
                NativeRelease.save(dir,manifest,signature,zip);
                throw new AssertionError("Corruption accepted");
            } catch(IOException expected) {
                if(NativeRelease.current()!=first)throw new AssertionError("Active release changed");
            } finally {bytes[0]^=1;}
        }
        NativeRelease.save(dir,manifest,signature,zip);
        if(!NativeRelease.previous(dir).hash.equals(first.hash))throw new AssertionError("Wrong previous kit");
        try(InputStream agent=NativeRelease.open("companion/agent.bin")){
            if(agent.read()!=127)throw new AssertionError("Missing ELF");
        }
        System.out.println("Verified Store "+first.store+", agent "+first.agent+", corruption handling and cache switch");
    }
}
