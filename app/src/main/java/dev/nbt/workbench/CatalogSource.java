package dev.nbt.workbench;

import java.net.URI;
import java.util.*;
import org.json.*;

final class CatalogSource {
    static final String HMI="spector15155/nbt-store-hmi";
    static CatalogSource hmi(){return new CatalogSource("NBT Store",HMI,true,true);}
    boolean isHmi(){return location.equalsIgnoreCase(HMI);}
    static final String STORE="spector15155/nbt-store-plugins";
    static final String AA="Sq00ky/Supra-iDrive6-Android-Auto";
    final String name, location;
    final boolean enabled, unstable, index;

    CatalogSource(String label,String address,boolean enabled,boolean unstable){
        name=label.trim();
        if(name.isEmpty() || name.length()>60 || name.matches("(?s).*\\p{Cntrl}.*"))
            throw new IllegalArgumentException("Enter a short repository name.");
        String value=address.trim();
        index=value.endsWith("/index.json");
        if(index){
            URI u=URI.create(value);
            if(!"https".equals(u.getScheme()) || !("github.com".equals(u.getHost()) || "raw.githubusercontent.com".equals(u.getHost()))
                    || u.getUserInfo()!=null || u.getPort()!=-1 || u.getQuery()!=null || u.getFragment()!=null || !u.normalize().equals(u))
                throw new IllegalArgumentException("Use an HTTPS GitHub index.json URL.");
        }else{
            value=value.replaceFirst("(?i)^https://github\\.com/","").replaceFirst("/$","").replaceFirst("\\.git$","");
            if(!value.matches("[a-zA-Z0-9-]{1,39}/[a-zA-Z0-9_.-]{1,100}") || value.endsWith("/.") || value.endsWith("/.."))
                throw new IllegalArgumentException("Enter owner/repo or a GitHub repository URL.");
        }
        location=value;
        this.enabled=enabled;
        this.unstable=unstable;
    }

    static List<CatalogSource> read(String raw){
        ArrayList<CatalogSource> out=new ArrayList<>();
        if(raw!=null)try{
            JSONArray list=new JSONArray(raw);
            for(int i=0;i<list.length();i++){
                JSONObject o=list.getJSONObject(i);
                out.add(new CatalogSource(o.getString("name"),o.getString("location"),o.getBoolean("enabled"),o.getBoolean("unstable")));
            }
            return out;
        }catch(JSONException|IllegalArgumentException ignored){out.clear();}
        out.add(new CatalogSource("Android Auto",AA,true,false));
        out.add(new CatalogSource("NBT Store plugins",STORE,true,false));
        out.add(hmi());
        return out;
    }

    static boolean allUnstable(List<CatalogSource> sources){
        return !sources.isEmpty() && sources.stream().allMatch(s->s.unstable);
    }

    static List<CatalogSource> withChannel(List<CatalogSource> sources,boolean unstable){
        List<CatalogSource> next=new ArrayList<>();
        for(CatalogSource s:sources)next.add(new CatalogSource(s.name,s.location,s.enabled,unstable));
        return next;
    }

    static String encode(List<CatalogSource> sources){
        JSONArray list=new JSONArray();
        try{
            for(CatalogSource s:sources)list.put(new JSONObject().put("name",s.name).put("location",s.location)
                    .put("enabled",s.enabled).put("unstable",s.unstable));
        }catch(JSONException e){throw new IllegalStateException(e);}
        return list.toString();
    }
}
