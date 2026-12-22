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

    private static byte[] cached;
    private static long checked;
    private static synchronized byte[] listing()throws IOException{
        long age=System.nanoTime()-checked;
        if(cached==null||age<0||age>=GitHubLimit.REFRESH_MS*1_000_000L){
            cached=NativeRelease.download(API,4*1024*1024);
            checked=System.nanoTime();
        }
        return cached;
    }

    static ReleaseChannel resolve(boolean unstable)throws IOException{
        if(!unstable)return new ReleaseChannel("latest",false);
        byte[] response=listing();
        try(JsonReader in=new JsonReader(new InputStreamReader(new ByteArrayInputStream(response),StandardCharsets.UTF_8))){
            return parse(in);
        }catch(IllegalStateException bad){
            throw new IOException("Invalid GitHub release list.",bad);
        }
    }

    static ReleaseChannel parse(JsonReader in)throws IOException{
        List<ReleaseChannel> all=readAll(in,true);
        if(all.isEmpty())throw new IOException("No complete public Store release found.");
        return all.get(0);
    }

    static List<ReleaseChannel> versions(boolean unstable)throws IOException{
        byte[] response=listing();
        try(JsonReader in=new JsonReader(new InputStreamReader(new ByteArrayInputStream(response),StandardCharsets.UTF_8))){
            return readAll(in,unstable);
        }catch(IllegalStateException bad){throw new IOException("Invalid GitHub release list.",bad);}
    }

    private static List<ReleaseChannel> readAll(JsonReader in,boolean unstable)throws IOException{
        List<ReleaseChannel> versions=new ArrayList<>();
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
            if(unstable||!preview)versions.add(new ReleaseChannel(tag,preview));
        }
        in.endArray();
        versions.sort((a,b)->NativeRelease.compare(b.tag.substring(1),a.tag.substring(1)));
        return versions;
    }
}
