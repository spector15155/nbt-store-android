package dev.nbt.workbench;

import android.content.Context;
import android.content.SharedPreferences;
import android.text.format.Formatter;
import java.io.*;
import java.nio.file.Files;
import java.util.*;
import java.util.zip.ZipFile;

/** Only app-owned downloads. An imported document is never a deletion target. */
final class DownloadStorage {
    static final class Item {
        final String group,key;
        String label;
        final List<File> files=new ArrayList<>();
        NativeRelease kit;
        Item(String group,String key,String label){this.group=group;this.key=key;this.label=label;}
        long bytes(){long sum=0;for(File f:files)sum+=f.length();return sum;}
        boolean selected(){return kit!=null && NativeRelease.isSelected(files.get(0));}
        String size(Context context){return Formatter.formatFileSize(context,bytes());}
        void delete(SharedPreferences prefs)throws IOException{
            for(File file:files){
                if(group.equals("Store and agent"))NativeRelease.remove(file);
                else Files.deleteIfExists(file.toPath());
            }
            if(kit!=null)Files.deleteIfExists(new File(files.get(0).getParentFile(),"keep-"+kit.hash).toPath());
            prefs.edit().remove("auto_"+key).apply();
        }
    }

    private static File[] matching(File dir,String regex){
        File[] files=dir.listFiles(f->f.isFile()&&f.getName().matches(regex));
        return files==null?new File[0]:files;
    }

    static List<Item> kits(File dir){
        List<Item> items=new ArrayList<>();
        for(File f:matching(dir,"native-release-[01]|kit-[0-9a-f]{64}\\.nbtkit")){
            Item item=new Item("Store and agent",f.getName(),"Damaged download");
            item.files.add(f);
            try{
                NativeRelease kit=NativeRelease.header(f);
                item.kit=kit;
                item.label=kit.version+" \u00b7 Store "+kit.store+" \u00b7 Agent "+kit.agent;
            }catch(IOException ignored){/* Keep damaged files removable. */}
            items.add(item);
        }
        items.sort((a,b)->Boolean.compare(b.selected(),a.selected()));
        return items;
    }

    private static String label(File file,String digest){
        try(ZipFile zip=new ZipFile(file)){
            java.util.zip.ZipEntry entry=zip.getEntry("manifest.json");
            if(entry!=null && entry.getSize()>0 && entry.getSize()<=65536){
                byte[] data=new byte[(int)entry.getSize()];
                try(DataInputStream in=new DataInputStream(zip.getInputStream(entry))){in.readFully(data);}
                NbtpkgManifest manifest=NbtpkgManifest.parse(data);
                return manifest.name+" "+manifest.version;
            }
        }catch(Exception ignored){/* A partial or unsupported package can still be removed. */}
        return "Package "+digest.substring(0,10);
    }

    static List<Item> scan(Context context){
        File dir=context.getFilesDir();
        Map<String,Item> packages=new LinkedHashMap<>();
        for(String sub:new String[]{"catalog-cache","nbtpkg-cache"}){
            String prefix=sub.equals("catalog-cache")?"":"nbtpkg-";
            for(File f:matching(new File(dir,sub),prefix+"[0-9a-f]{64}\\.nbtpkg")){
                String digest=f.getName().substring(prefix.length(),prefix.length()+64);
                packages.computeIfAbsent(digest,k->new Item("Plugins",k,label(f,k))).files.add(f);
            }
        }
        List<Item> result=new ArrayList<>(packages.values());
        result.sort(Comparator.comparing(i->i.label));
        result.addAll(kits(dir));
        File apk=UpdateProvider.apk(context);
        if(apk.isFile()){
            Item update=new Item("Android updates","apk","NBT Store APK");
            update.files.add(apk);result.add(update);
        }
        return result;
    }

    // Only prune downloads positively identified as automatic. Legacy and imported files stay.
    static void remember(SharedPreferences prefs,CatalogRelease release,boolean automatic,boolean existed){
        String key="auto_"+release.assetDigest;
        if(!automatic)prefs.edit().remove(key).apply();
        else if(!existed||prefs.contains(key))
            prefs.edit().putString(key,release.id+"|"+System.currentTimeMillis()).apply();
    }

    static List<String> prune(Context context,SharedPreferences prefs,String id,String selected){
        Map<String,String> dates=new HashMap<>();
        for(Map.Entry<String,?> entry:prefs.getAll().entrySet()){
            String value=String.valueOf(entry.getValue());
            if(entry.getKey().startsWith("auto_")&&value.startsWith(id+"|"))
                dates.put(entry.getKey().substring(5),value.substring(id.length()+1));
        }
        List<String> removed=new ArrayList<>();
        if(dates.size()<=2)return removed;
        List<Item> items=scan(context);
        items.removeIf(i->!dates.containsKey(i.key));
        items.sort((a,b)->dates.get(b.key).compareTo(dates.get(a.key)));
        for(int i=2;i<items.size();i++){
            Item item=items.get(i);
            if(item.key.equals(selected))continue;
            try{item.delete(prefs);removed.add(item.key);}catch(IOException ignored){/* Retry later. */}
        }
        return removed;
    }
}
