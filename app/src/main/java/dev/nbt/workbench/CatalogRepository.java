package dev.nbt.workbench;

import java.io.*;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.function.*;
import java.util.zip.*;
import okhttp3.*;
import org.json.*;

final class CatalogRepository {
    private static final long MAX_ASSET=32L*1024*1024;
    private static final int PAGE_LIMIT=8*1024*1024;
    private static final Set<String> HOSTS=Set.of("github.com","api.github.com","raw.githubusercontent.com",
            "objects.githubusercontent.com","release-assets.githubusercontent.com","github-releases.githubusercontent.com");
    private final OkHttpClient client=new OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
            .callTimeout(90,TimeUnit.SECONDS).build();
    private volatile Call downloadCall;
    private final Map<String,String> states=new java.util.concurrent.ConcurrentHashMap<>();
    private final Map<String,String> apiAssets=new java.util.concurrent.ConcurrentHashMap<>();
    private boolean missing,offline;
    private int rejected;
    String status(CatalogSource s){return states.getOrDefault(s.location,"Not checked");}
    String refreshSummary(){return (offline?"Offline cache: ":"")+states+"; skipped: "+rejected;}
    boolean missingSource(){return missing;}
    boolean hasRejectedReleases(){return rejected>0;}
    void closeConnections(){client.connectionPool().evictAll();client.dispatcher().executorService().shutdown();}
    void cancelDownload(){Call c=downloadCall;if(c!=null)c.cancel();}
    private static IOException bad(String message){return new IOException(message);}
    private static String hex(byte[] b){
        StringBuilder out=new StringBuilder();
        for(byte v:b)out.append(String.format(Locale.ROOT,"%02x",v&255));
        return out.toString();
    }
    static String sha256(byte[] b){
        try{return hex(MessageDigest.getInstance("SHA-256").digest(b));}
        catch(NoSuchAlgorithmException e){throw new AssertionError(e);}
    }
    private static String hash(String value){return sha256(value.getBytes(StandardCharsets.UTF_8));}

    private Response get(String url,String etag,BooleanSupplier cancel,boolean preview)throws IOException{
        try{return request(url,etag,cancel,preview);}
        catch(IOException first){
            if(!url.startsWith("https://github.com/") || !url.contains("/releases/download/") ||
                    cancel!=null&&cancel.getAsBoolean())throw first;
            // Some networks can reach the public releases API but reset github.com downloads.
            String api=apiAssets.get(url);
            if(api==null){
                String path=URI.create(url).getPath();
                int at=path.indexOf("/releases/download/");
                if(at<0)throw first;
                String repo=path.substring(1,at);
                if(path.lastIndexOf('/')<=at+"/releases/download/".length())throw first;
                String tag=path.substring(at+"/releases/download/".length(),path.lastIndexOf('/'));
                if(!repo.matches("[A-Za-z0-9-]+/[A-Za-z0-9_.-]+") || !tag.matches("[A-Za-z0-9_./-]+"))throw first;
                String lookup="https://api.github.com/repos/"+repo+"/releases/tags/"+tag.replace("/","%2F");
                try(Response r=request(lookup,"",cancel,false)){
                    JSONArray assets=new JSONObject(new String(read(r.body().byteStream(),PAGE_LIMIT),StandardCharsets.UTF_8)).getJSONArray("assets");
                    for(int i=0;i<assets.length();i++){
                        JSONObject a=assets.getJSONObject(i);
                        if(url.equals(a.getString("browser_download_url")))api=assetApi(repo,a);
                    }
                }catch(JSONException invalid){throw first;}
                if(api==null)throw first;
                apiAssets.put(url,api);
            }
            return request(api,etag,cancel,preview);
        }
    }

    private static String assetApi(String repo,JSONObject asset)throws JSONException{
        return "https://api.github.com/repos/"+repo+"/releases/assets/"+asset.getLong("id");
    }

    Response request(String url,String etag,BooleanSupplier cancel,boolean preview)throws IOException{
        URI uri=URI.create(url);
        for(int i=0;i<6;i++){
            if(!"https".equals(uri.getScheme()) || uri.getUserInfo()!=null || uri.getPort()!=-1 ||
                    uri.getHost()==null || !HOSTS.contains(uri.getHost()))throw bad("Unexpected GitHub redirect");
            Request.Builder request=new Request.Builder().url(uri.toString()).header("User-Agent","NBT-Store-Android");
            if("api.github.com".equals(uri.getHost()) && uri.getPath().contains("/releases/assets/"))
                request.header("Accept","application/octet-stream");
            if(!etag.isEmpty())request.header("If-None-Match",etag);
            if(preview)request.header("Range","bytes=0-262143");
            Call call=InternetProxy.client(client).newCall(request.build());
            if(cancel!=null){
                downloadCall=call;
                if(cancel.getAsBoolean())throw bad("Download cancelled");
            }else call.timeout().timeout(15,TimeUnit.SECONDS);
            GitHubLimit.check(uri.getHost());
            Response response=call.execute();
            try{GitHubLimit.observe(response);}
            catch(IOException limit){response.close();throw limit;}
            if(response.code()==304 && !etag.isEmpty())return response;
            if(response.isRedirect()){
                String next=response.header("Location");response.close();
                if(next==null)throw bad("Missing redirect location");
                uri=uri.resolve(next);continue;
            }
            if(response.isSuccessful())return response;
            int code=response.code();response.close();throw bad("GitHub HTTP "+code);
        }
        throw bad("Too many redirects");
    }

    static byte[] read(InputStream input,int limit)throws IOException{
        ByteArrayOutputStream bytes=new ByteArrayOutputStream();
        byte[] buffer=new byte[16384];
        for(int n;(n=input.read(buffer))!=-1;){
            if(bytes.size()+n>limit)throw bad("Metadata exceeds size limit");
            bytes.write(buffer,0,n);
        }
        return bytes.toByteArray();
    }
    private static void save(File target,byte[] bytes)throws IOException{
        File part=File.createTempFile("metadata-",".part",target.getParentFile());
        try{
            Files.write(part.toPath(),bytes);
            Files.move(part.toPath(),target.toPath(),StandardCopyOption.REPLACE_EXISTING,StandardCopyOption.ATOMIC_MOVE);
        }finally{part.delete();}
    }
    private static String cached(File f)throws IOException{
        if(f.length()>PAGE_LIMIT)throw bad("Invalid metadata cache");
        return new String(Files.readAllBytes(f.toPath()),StandardCharsets.UTF_8);
    }

    private String page(File dir,String url,boolean force,boolean index,boolean[] stale)throws Exception{
        File file=new File(dir,hash(url)+".json"),tag=new File(dir,file.getName()+".etag");
        long age=System.currentTimeMillis()-file.lastModified();
        if(file.isFile() && (age>=0 && age<(force?GitHubLimit.REFRESH_MS:3600000) || stale[0]))return cached(file);
        String etag=file.isFile()&&tag.isFile()?cached(tag):"";
        try(Response r=get(url,etag,null,false)){
            if(r.code()==304){file.setLastModified(System.currentTimeMillis());return cached(file);}
            byte[] data=read(r.body().byteStream(),PAGE_LIMIT);
            String text=new String(data,StandardCharsets.UTF_8);
            if(index){
                JSONObject obj=new JSONObject(text);
                if(obj.getInt("format")!=1)throw bad("Unsupported index format");
                obj.getJSONArray("packages");
            }else new JSONArray(text);
            tag.delete();
            save(file,data);
            if(r.header("ETag")!=null)save(tag,r.header("ETag").getBytes(StandardCharsets.UTF_8));
            return text;
        }catch(IOException|JSONException e){
            if(!file.isFile())throw e;
            stale[0]=true;return cached(file);
        }
    }

    List<CatalogRelease> load(File dir,List<CatalogSource> sources,String refresh)throws IOException{
        if(!dir.isDirectory()&&!dir.mkdirs())throw bad("Cannot create catalog cache");
        missing=offline=false;rejected=0;states.clear();apiAssets.clear();
        Map<String,CatalogRelease> result=new LinkedHashMap<>();
        for(CatalogSource s:sources){
            if(!s.enabled)continue;
            // System packages use their own signed manifest and component picker.
            if(s.isHmi()){states.put(s.location,"Signed Store packages");continue;}
            boolean force="*".equals(refresh)||s.location.equals(refresh);
            boolean[] stale={false};
            int before=result.size(),errors=rejected;
            states.put(s.location,"Refreshing\u2026");
            try{
                for(int n=1;n<=10;n++){
                    String url=s.index?s.location:"https://api.github.com/repos/"+s.location+"/releases?per_page=100&page="+n;
                    String data=page(dir,url,force,s.index,stale);
                    JSONArray rows=s.index?new JSONObject(data).getJSONArray("packages"):new JSONArray(data);
                    if(rows.length()>1000)throw bad("Too many entries");
                    for(int i=0;i<rows.length();i++){
                        try{
                            JSONObject row=rows.getJSONObject(i);
                            if(row.optBoolean("draft") || row.optBoolean("prerelease")&&!s.unstable)continue;
                            if(s.index){
                                add(result,s,row,row.getString("url"),row.getLong("size"),row.getString("sha256"),
                                    row.optString("tag"),row.optString("summary"),row.optBoolean("prerelease"));
                            }else{
                                JSONArray assets=row.getJSONArray("assets");
                                for(int k=0;k<assets.length();k++){
                                    JSONObject a=assets.getJSONObject(k);
                                    if(!a.optString("name").endsWith(".nbtpkg"))continue;
                                    try{githubAsset(dir,result,s,row,a);}
                                    catch(Exception e){rejected++;}
                                }
                            }
                        }catch(JSONException|IllegalArgumentException|IOException e){rejected++;}
                    }
                    if(s.index || rows.length()<100)break;
                }
                offline|=stale[0];
                int count=result.size()-before;
                states.put(s.location,count+(count==1?" version":" versions")+(stale[0]?" \u00b7 offline":"")+
                        (errors==rejected?"":" \u00b7 "+(rejected-errors)+" incompatible or missing metadata"));
            }catch(Exception failure){
                missing=true;
                states.put(s.location,"Unavailable \u00b7 "+(failure instanceof IOException?failure.getMessage():"Invalid release metadata"));
            }
        }
        List<CatalogRelease> sorted=new ArrayList<>(result.values());
        sorted.sort((a,b)->{
            int id=a.id.compareTo(b.id);
            if(id!=0)return id;
            int source=Integer.compare(priority(sources,a),priority(sources,b));
            if(source!=0)return source;
            return CatalogRelease.compareVersions(b.version,a.version);
        });
        return sorted;
    }

    private int priority(List<CatalogSource> sources,CatalogRelease r){
        for(int i=0;i<sources.size();i++)if(sources.get(i).location.equals(r.repository))return i;
        return sources.size();
    }
    private void githubAsset(File dir,Map<String,CatalogRelease> result,CatalogSource s,JSONObject row,JSONObject asset)throws Exception{
        String tag=row.getString("tag_name"),url=asset.getString("browser_download_url"),name=asset.getString("name");
        String digest=asset.getString("digest");
        long size=asset.getLong("size");
        if(!digest.matches("sha256:[0-9a-f]{64}") || size<1 || size>MAX_ASSET)throw bad("Missing digest or invalid size");
        digest=digest.substring(7);
        String expected="/"+s.location+"/releases/download/"+tag+"/"+name;
        if(!validAssetUrl(url)||!expected.equalsIgnoreCase(URI.create(url).getPath()))throw bad("Wrong repository");
        JSONObject metadata;
        apiAssets.put(url,assetApi(s.location,asset));
        if(s.location.equalsIgnoreCase(CatalogSource.AA) && name.startsWith(CatalogRelease.AA_ID+"-")){
            String version=name.substring(CatalogRelease.AA_ID.length()+1,name.length()-".nbtpkg".length());
            metadata=new JSONObject().put("id",CatalogRelease.AA_ID).put("version",version).put("name","Android Auto");
        }else{
            // Read only the first ZIP member. Cache by digest, independent of tag and repository.
            File meta=new File(dir,digest+".manifest");
            if(meta.isFile())metadata=new JSONObject(cached(meta));
            else{
                try(Response r=get(url,"",null,true);ZipInputStream zip=new ZipInputStream(r.body().byteStream())){
                    ZipEntry first=zip.getNextEntry();
                    if(first==null || !"manifest.json".equals(first.getName()))throw bad("Missing manifest");
                    NbtpkgManifest m=NbtpkgManifest.parse(read(zip,1<<20));
                    if(m.laterFormat)throw bad("Unsupported manifest version");
                    metadata=new JSONObject().put("id",m.id).put("version",m.version).put("name",m.name);
                    for(NbtpkgManifest.Placement placement:m.placements)
                        if(placement.dest.startsWith("${plugins}/")){metadata.put("huId",placement.dest.split("/")[1]);break;}
                    save(meta,metadata.toString().getBytes(StandardCharsets.UTF_8));
                }
            }
        }
        metadata.put("released",row.optString("published_at",""));
        add(result,s,metadata,url,size,digest,tag,row.optString("body",""),row.optBoolean("prerelease"));
    }

    static boolean validAssetUrl(String url){
        URI u=URI.create(url);
        return "https".equals(u.getScheme()) && "github.com".equals(u.getHost()) && u.getPort()==-1 &&
                u.getUserInfo()==null && u.getQuery()==null && u.getFragment()==null && u.normalize().equals(u) &&
                u.getPath().matches("/[A-Za-z0-9-]+/[A-Za-z0-9_.-]+/releases/download/.+/.+\\.nbtpkg") &&
                !u.getPath().contains("/../") && !u.getPath().contains("/./");
    }
    static void add(Map<String,CatalogRelease> out,CatalogSource source,JSONObject m,String url,long size,
                    String digest,String tag,String notes,boolean prerelease)throws JSONException,IOException{
        String id=m.getString("id"),version=m.getString("version"),name=m.getString("name").trim();
        if(!validAssetUrl(url)||size<1||size>MAX_ASSET||!digest.matches("[a-f0-9]{64}")||
                !id.matches("[a-z0-9][a-z0-9._-]{0,62}")|| !version.matches("[0-9A-Za-z][0-9A-Za-z._-]{0,39}")||
                name.isEmpty()||name.length()>100||name.matches("(?s).*\\p{Cntrl}.*"))throw bad("Invalid package metadata");
        CatalogRelease r=new CatalogRelease(source,id,name,version,tag,size,digest,url,notes,prerelease,m.optString("huId",id));
        String date=m.optString("released","");
        if(date.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}.*"))r.date=date.substring(0,10);
        String icon=m.optString("icon","");
        if(icon.startsWith("data:image/png;base64,") && icon.length()<=65536)r.icon=icon.substring(22);
        out.putIfAbsent(source.location+"|"+id+"|"+version,r);
    }

    File downloadAsset(CatalogRelease r,File dir,BooleanSupplier cancel,LongConsumer progress)throws IOException{
        if(!validAssetUrl(r.downloadUrl)||!r.assetDigest.matches("[a-f0-9]{64}"))throw bad("Invalid download");
        File target=new File(dir,r.cacheName());
        if(cancel.getAsBoolean())throw bad("Download cancelled");
        if(target.isFile() && target.length()==r.assetSize && sha256(Files.readAllBytes(target.toPath())).equals(r.assetDigest))return target;
        File part=File.createTempFile("plugin-",".part",dir);
        try(Response response=get(r.downloadUrl,"",cancel,false)){
            InputStream stream=new FilterInputStream(response.body().byteStream()){
                long count,last;
                public int read(byte[] b,int off,int len)throws IOException{
                    if(cancel.getAsBoolean())throw bad("Download cancelled");
                    int n=super.read(b,off,len);
                    if(n>0){count+=n;if(count-last>=65536||count==r.assetSize){progress.accept(count);last=count;}}
                    return n;
                }
            };
            verifyAsset(stream,part,r.assetSize,r.assetDigest);
            if(cancel.getAsBoolean())throw bad("Download cancelled");
            Files.move(part.toPath(),target.toPath(),StandardCopyOption.REPLACE_EXISTING,StandardCopyOption.ATOMIC_MOVE);
            return target;
        }finally{downloadCall=null;part.delete();}
    }
    static void verifyAsset(InputStream input, File destination, long expectedSize, String expectedDigest) throws IOException {
        if(expectedSize<1 || expectedSize>MAX_ASSET || expectedDigest==null || !expectedDigest.matches("[a-f0-9]{64}")) throw bad("Invalid GitHub asset metadata");
        MessageDigest digest; try{digest=MessageDigest.getInstance("SHA-256");}catch(NoSuchAlgorithmException e){throw new AssertionError(e);}
        long total=0;
        try(InputStream in=input; OutputStream out=new BufferedOutputStream(new FileOutputStream(destination))) {
            byte[] buf=new byte[16384]; int n; while((n=in.read(buf))!=-1) { total+=n; if(total>MAX_ASSET || total>expectedSize) throw bad("Release asset exceeds its declared size"); digest.update(buf,0,n); out.write(buf,0,n); }
        }
        if(total!=expectedSize || !hex(digest.digest()).equals(expectedDigest)) throw bad("Release asset size or SHA-256 mismatch");
    }

}
