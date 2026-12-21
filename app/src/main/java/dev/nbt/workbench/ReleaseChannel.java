package dev.nbt.workbench;

import android.util.JsonReader;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** Only public releases with a complete set of assets are candidates. */
final class ReleaseChannel {
    private static final String API="https://api.github.com/repos/spector15155/nbt-plugin-manager/releases?per_page=100";
    final String tag;
    final boolean preview;

    private ReleaseChannel(String tag,boolean preview){
        this.tag=tag;
        this.preview=preview;
    }

    static ReleaseChannel resolve(boolean unstable)throws IOException{
        if(!unstable)return new ReleaseChannel("latest",false);
        byte[] response=NativeRelease.download(API,4*1024*1024);
        try(JsonReader in=new JsonReader(new InputStreamReader(new ByteArrayInputStream(response),StandardCharsets.UTF_8))){
            return parse(in);
        }catch(IllegalStateException bad){
            throw new IOException("Invalid GitHub release list.",bad);
        }
    }

    static ReleaseChannel parse(JsonReader in)throws IOException{
        ReleaseChannel best=null;
        in.beginArray();
        while(in.hasNext()){
            String tag="";
            boolean draft=true;
            Boolean preview=null;
            Set<String> files=new HashSet<>();
            in.beginObject();
            while(in.hasNext()){
                switch(in.nextName()){
                    case "tag_name": tag=in.nextString();break;
                    case "draft": draft=in.nextBoolean();break;
                    case "prerelease": preview=in.nextBoolean();break;
                    case "assets":
                        in.beginArray();
                        while(in.hasNext()){
                            String name="",state="";
                            in.beginObject();
                            while(in.hasNext()){
                                switch(in.nextName()){
                                    case "name": name=in.nextString();break;
                                    case "state": state=in.nextString();break;
                                    default: in.skipValue();
                                }
                            }
                            in.endObject();
                            if("uploaded".equals(state))files.add(name);
                        }
                        in.endArray();
                        break;
                    default: in.skipValue();
                }
            }
            in.endObject();
            if(draft || preview==null || !tag.matches("v(?:0|[1-9][0-9]{0,3})(?:\\.(?:0|[1-9][0-9]{0,3})){2}"))continue;
            if(!files.containsAll(Arrays.asList("manifest.json","manifest.sig","components.zip")))continue;
            if(best==null || NativeRelease.compare(tag.substring(1),best.tag.substring(1))>0)
                best=new ReleaseChannel(tag,preview);
        }
        in.endArray();
        if(best==null)throw new IOException("No complete public Store release found.");
        return best;
    }
}
