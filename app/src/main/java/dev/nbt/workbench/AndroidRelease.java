package dev.nbt.workbench;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.regex.*;
import org.json.*;
import okhttp3.Response;

/** APK metadata comes only from the Android project's GitHub releases. */
final class AndroidRelease {
    static final String REPO="spector15155/nbt-store-android";
    static final String API="https://api.github.com/repos/"+REPO+"/releases";
    private static final Pattern VERSION=Pattern.compile("(\\d{1,6})\\.(\\d{1,6})\\.(\\d{1,6})(?:-(alpha|beta|rc)\\.(\\d{1,6}))?");
    final String version,digest,url;
    final long size;
    final boolean preview;

    private AndroidRelease(String version,boolean preview,JSONObject asset)throws JSONException{
        this.version=version;
        this.preview=preview;
        size=asset.getLong("size");
        digest=asset.getString("digest").substring(7);
        url=API+"/assets/"+asset.getLong("id");
    }

    private static int[] parts(String value){
        Matcher m=VERSION.matcher(value);
        if(!m.matches())throw new IllegalArgumentException("Invalid Android version");
        int channel=m.group(4)==null?3:"alpha".equals(m.group(4))?0:"beta".equals(m.group(4))?1:2;
        return new int[]{Integer.parseInt(m.group(1)),Integer.parseInt(m.group(2)),Integer.parseInt(m.group(3)),
                channel,channel==3?0:Integer.parseInt(m.group(5))};
    }

    static int compare(String a,String b){
        int[] left=parts(a),right=parts(b);
        for(int i=0;i<left.length;i++)if(left[i]!=right[i])return Integer.compare(left[i],right[i]);
        return 0;
    }

    static AndroidRelease select(JSONArray rows,boolean unstable)throws JSONException{
        AndroidRelease best=null;
        for(int i=0;i<rows.length();i++){
            JSONObject row=rows.optJSONObject(i);
            if(row==null || row.optBoolean("draft",true))continue;
            String tag=row.optString("tag_name");
            if(!tag.startsWith("v") || !VERSION.matcher(tag.substring(1)).matches())continue;
            String version=tag.substring(1);
            boolean preview=row.optBoolean("prerelease",true)||version.contains("-");
            if(preview&&!unstable || best!=null&&compare(version,best.version)<=0)continue;
            JSONArray assets=row.optJSONArray("assets");
            if(assets==null)continue;
            String name="nbt-store-"+version+".apk";
            String expected="https://github.com/"+REPO+"/releases/download/"+tag+"/"+name;
            for(int k=0;k<assets.length();k++){
                JSONObject a=assets.optJSONObject(k);
                if(a!=null && name.equals(a.optString("name")) && expected.equals(a.optString("browser_download_url"))
                        && a.optLong("id")>0 && a.optLong("size")>0 && a.optLong("size")<=32L*1024*1024
                        && a.optString("digest").matches("sha256:[a-f0-9]{64}")){
                    best=new AndroidRelease(version,preview,a);
                    break;
                }
            }
        }
        return best;
    }

    static AndroidRelease check(CatalogRepository github,boolean unstable)throws Exception{
        AndroidRelease best=null;
        for(int page=1;page<=10;page++){
            JSONArray rows;
            try(Response response=github.request(API+"?per_page=50&page="+page,"",null,false)){
                rows=new JSONArray(new String(CatalogRepository.read(response.body().byteStream(),8*1024*1024),StandardCharsets.UTF_8));
            }
            AndroidRelease candidate=select(rows,unstable);
            if(candidate!=null && (best==null || compare(candidate.version,best.version)>0))best=candidate;
            if(rows.length()<50)break;
        }
        return best;
    }

    void download(CatalogRepository github,File file)throws IOException{
        try(Response r=github.request(url,"",null,false)){
            CatalogRepository.verifyAsset(r.body().byteStream(),file,size,digest);
        }
    }
}
