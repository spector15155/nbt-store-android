package dev.nbt.workbench;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import org.json.*;

/** Repository and asset identity are fixed locally. Only signed payloads can be selected. */
record ComponentRelease(String repo,String tag,long asset,boolean preview) {
    private static String base(String repo)throws IOException{
        if(!repo.equals("nbt-core") && !repo.equals("nbt-store-hmi"))throw new IOException("Unknown component");
        return "https://api.github.com/repos/spector15155/"+repo+"/releases";
    }
    static List<ComponentRelease> list(String repo,boolean previews)throws IOException{
        byte[] raw=NativeRelease.download(base(repo)+"?per_page=100",4*1024*1024);
        List<ComponentRelease> out=new ArrayList<>();
        try{
            JSONArray releases=new JSONArray(new String(raw,StandardCharsets.UTF_8));
            for(int i=0;i<releases.length();i++){
                JSONObject r=releases.getJSONObject(i);
                boolean preview=r.getBoolean("prerelease");
                String tag=r.getString("tag_name");
                if(r.getBoolean("draft") || preview&&!previews || !tag.matches("v[0-9]{1,3}(\\.[0-9]{1,3}){2}(-[A-Za-z0-9.]+)?"))continue;
                JSONArray assets=r.getJSONArray("assets");
                for(int n=0;n<assets.length();n++){
                    JSONObject file=assets.getJSONObject(n);
                    if(!file.getString("name").equals(repo+".nbtpkg") || !file.getString("state").equals("uploaded")
                            || file.getLong("size")>SystemPackage.LIMIT || file.getLong("id")<=0)continue;
                    out.add(new ComponentRelease(repo,tag,file.getLong("id"),preview));
                    break;
                }
            }
        }catch(JSONException bad){throw new IOException("Invalid component release list.",bad);}
        return out;
    }
    SystemPackage fetch()throws IOException{
        byte[] bytes=NativeRelease.componentAsset(base(repo)+"/assets/"+asset);
        SystemPackage p=NativeRelease.verifySystem(new ByteArrayInputStream(bytes));
        if(!repo.equals(p.id) || !tag.substring(1).split("-",2)[0].equals(p.version.split("-",2)[0]))
            throw new IOException("Signed component differs from the selected version.");
        return p;
    }
}
