package dev.nbt.workbench;

import java.io.*;
import java.nio.file.*;

/** Arguments: an empty scratch directory followed by three distinct signed kits. */
public final class OfflineKitsTest {
    public static void main(String[] args)throws Exception{
        File dir=new File(args[0]);
        if(!dir.mkdir())throw new IOException("Use a new scratch directory");
        NativeRelease first=null;
        for(int i=1;i<=3;i++){
            try(InputStream in=Files.newInputStream(Paths.get(args[i]))){
                NativeRelease kit=NativeRelease.importKit(dir,in);
                NativeRelease.pin(dir,kit);
                if(first==null)first=kit;
            }
        }
        File archived=new File(dir,"kit-"+first.hash+".nbtkit");
        assert NativeRelease.header(archived).hash.equals(first.hash);
        assert NativeRelease.choose(archived).version.equals(first.version);
        assert !archived.exists();
        File selected=new File(dir,"native-release-0");
        if(!NativeRelease.isSelected(selected))selected=new File(dir,"native-release-1");
        assert NativeRelease.isSelected(selected);
        NativeRelease.remove(selected);
        assert NativeRelease.restore(dir)==null;
        assert !selected.exists();
        System.out.println("Offline kit retention, selection and removal passed");
    }
}
