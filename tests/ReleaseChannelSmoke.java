package dev.nbt.workbench;

import android.util.JsonReader;
import java.io.*;

public class ReleaseChannelSmoke {
    static String item(String tag,boolean draft,boolean preview,boolean complete){
        return "{\"tag_name\":\""+tag+"\",\"draft\":"+draft+",\"prerelease\":"+preview+
            ",\"assets\":[{\"name\":\"manifest.json\",\"state\":\"uploaded\"},"+
            "{\"name\":\"manifest.sig\",\"state\":\"uploaded\"},"+
            "{\"name\":\"components.zip\",\"state\":\""+(complete?"uploaded":"open")+"\"}]}";
    }
    static ReleaseChannel parse(String... rows)throws Exception{
        return ReleaseChannel.parse(new JsonReader(new StringReader("["+String.join(",",rows)+"]")));
    }
    public static void main(String[] args)throws Exception{
        ReleaseChannel stable=ReleaseChannel.resolve(false);
        if(stable.preview||!"latest".equals(stable.tag))throw new AssertionError();
        String test=item("v0.1.10",false,true,true);
        ReleaseChannel result=parse(item("v0.1.9",false,false,true),test,
            item("v0.1.11",true,false,true),item("v0.1.12",false,true,false),item("unrelated",false,true,true));
        if(!result.preview||!"v0.1.10".equals(result.tag))throw new AssertionError();
        if(parse(test,item("v0.1.11",false,false,true)).preview)throw new AssertionError();
        try{parse(item("v0.1.12",true,false,true));throw new AssertionError();}
        catch(IOException expected){}
        System.out.println("Stable, preview, numeric ordering, draft and incomplete release checks passed");
    }
}
