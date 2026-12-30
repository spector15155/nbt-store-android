package dev.nbt.workbench;

import java.io.*;
import java.nio.file.*;
import java.util.*;

public final class SystemPackageSmoke {
    static void check(boolean value){if(!value)throw new AssertionError();}
    static InputStream input(byte[] bytes){return new ByteArrayInputStream(bytes);}
    interface Operation {void run()throws IOException;}
    static void reject(Operation check)throws IOException{
        try{check.run();throw new AssertionError("Invalid input accepted");}
        catch(IOException expected){}
    }
    public static void main(String[] args)throws Exception{
        Path root=Path.of(args[0]);
        File dir=new File(args[1]);
        if(args.length>2){
            NativeRelease next=NativeRelease.restore(dir);
            check(next.independent && next.store.equals("0.1.30"));
            System.out.println("Cold restore passed");
            return;
        }
        byte[] core=Files.readAllBytes(root.resolve("nbt-core.nbtpkg"));
        byte[] hmi=Files.readAllBytes(root.resolve("nbt-store-hmi.nbtpkg"));
        reject(()->NativeRelease.components(dir,input(hmi),input(core),null));
        NativeRelease first=NativeRelease.components(dir,input(core),input(hmi),null);
        check(first.agent.equals("0.2.65") && NativeRelease.open("companion/legacy.sig").available()==256);
        check(first.independent && NativeRelease.open("companion/agent.bin").read()==127);
        check(NativeRelease.open("store/manager.zip").read()=='P');
        for(byte[] part:List.of(core,hmi)){
            BufferedInputStream stream=new BufferedInputStream(input(part));
            check(SystemPackage.system(stream));
            SystemPackage valid=NativeRelease.verifySystem(stream);
            NativeRelease saved=NativeRelease.components(dir,input(core),input(hmi),valid);
            check(saved.hash.equals(first.hash));
            for(int i:new int[]{50,300,part.length/2}){
                part[i]^=1;
                reject(()->NativeRelease.verifySystem(input(part)));
                part[i]^=1;
                check(NativeRelease.current()==saved);
            }
            reject(()->NativeRelease.verifySystem(input(Arrays.copyOf(part,part.length/2))));
            reject(()->NativeRelease.verifySystem(input(Arrays.copyOf(part,part.length+1))));
        }
        check(Files.exists(dir.toPath().resolve("native-release-2")));
        check(!SystemPackage.system(new BufferedInputStream(input(new byte[5]))));
        System.out.println("Independent packages, role separation, corruption and selection passed");
    }
}
