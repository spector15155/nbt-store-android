package dev.nbt.workbench;

import java.io.*;
import java.util.*;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import org.json.*;

public class CatalogRepositoryTest {
    static final String URL="https://github.com/demo/apps/releases/download/v2/demo-2.0.0.nbtpkg";
    static final String SHA="a".repeat(64);

    static void cache(File dir,String url,String value)throws Exception{
        Files.writeString(new File(dir,CatalogRepository.sha256(url.getBytes(StandardCharsets.UTF_8))+".json").toPath(),value);
    }
    static JSONObject entry(String version)throws Exception{
        return new JSONObject().put("id","demo").put("name","Demo").put("version",version)
            .put("url",URL).put("size",100).put("sha256",SHA);
    }

    private static JSONObject apk(String version,boolean preview)throws Exception{
        String name="nbt-store-"+version+".apk";
        JSONObject asset=new JSONObject().put("name",name).put("size",123).put("id",42)
                .put("digest","sha256:"+SHA).put("browser_download_url","https://github.com/"+AndroidRelease.REPO+
                        "/releases/download/v"+version+"/"+name);
        return new JSONObject().put("tag_name","v"+version).put("draft",false).put("prerelease",preview)
                .put("assets",new JSONArray().put(asset));
    }

    private static void androidChannels()throws Exception{
        JSONArray rows=new JSONArray().put(apk("0.1.0-beta.2",true)).put(apk("0.1.0-beta.10",false));
        assert AndroidRelease.select(rows,false)==null;
        assert AndroidRelease.select(rows,true).version.equals("0.1.0-beta.10");
        rows.put(apk("0.1.0",false)).put(apk("0.2.0",true)).put(apk("0.3.0",false).put("draft",true));
        JSONObject bad=apk("1.0.0",false);
        bad.getJSONArray("assets").getJSONObject(0).put("digest","invalid");
        rows.put(bad);
        assert AndroidRelease.select(rows,false).version.equals("0.1.0");
        assert AndroidRelease.select(rows,true).version.equals("0.2.0");
        assert AndroidRelease.compare("0.1.0","0.1.0-rc.2")>0;
        assert AndroidRelease.compare("0.1.0-beta.2","0.1.0-beta.2")==0;
        System.out.println("Android update channel and version tests passed");
    }

    private static void proxyRouting()throws Exception{
        okhttp3.OkHttpClient base=new okhttp3.OkHttpClient();
        java.net.ProxySelector original=java.net.ProxySelector.getDefault();
        try(java.net.ServerSocket local=new java.net.ServerSocket(0,1,java.net.InetAddress.getByName("127.0.0.1"))){
            local.setSoTimeout(4000);
            InternetProxy.configure("127.0.0.1",Integer.toString(local.getLocalPort()),true);
            assert java.net.ProxySelector.getDefault()==original;
            assert base.proxy()==null;
            for(String host:new String[]{"api.github.com","github.com","release-assets.githubusercontent.com"}){
                okhttp3.Request request=new okhttp3.Request.Builder().url("https://"+host+"/").build();
                okhttp3.Call call=InternetProxy.client(base).newCall(request);
                java.util.concurrent.CompletableFuture<Void> task=java.util.concurrent.CompletableFuture.runAsync(()->{
                    try(okhttp3.Response ignored=call.execute()){throw new AssertionError();}
                    catch(IOException expected){}
                });
                try(java.net.Socket socket=local.accept()){
                    socket.setSoTimeout(3000);
                    BufferedReader input=new BufferedReader(new InputStreamReader(socket.getInputStream(),StandardCharsets.US_ASCII));
                    assert ("CONNECT "+host+":443 HTTP/1.1").equals(input.readLine());
                    socket.getOutputStream().write("HTTP/1.1 403 Forbidden\r\nContent-Length: 0\r\n\r\n".getBytes(StandardCharsets.US_ASCII));
                }
                task.get(5,java.util.concurrent.TimeUnit.SECONDS);
            }
            for(String bad:new String[]{"0","65536","-1","abc"}){
                try{InternetProxy.validate("localhost",bad);throw new AssertionError(bad);}
                catch(IllegalArgumentException expected){}
            }
        }finally{
            InternetProxy.configure("","",false);
            base.connectionPool().evictAll();
        }
        assert InternetProxy.client(base)==base;
        System.out.println("HTTP proxy routing, validation and direct-mode tests passed");
    }

    private static okhttp3.Response response(String host,int status,String reason,String... headers){
        return new okhttp3.Response.Builder().request(new okhttp3.Request.Builder().url("https://"+host+"/").build())
                .protocol(okhttp3.Protocol.HTTP_1_1).code(status).message("test").headers(okhttp3.Headers.of(headers))
                .body(okhttp3.ResponseBody.create(null,reason)).build();
    }

    private static void limits()throws Exception{
        try(var r=response("permissions.test",403,"Forbidden")){GitHubLimit.observe(r);}
        GitHubLimit.check("permissions.test");
        for(var r:List.of(response("primary.test",403,"","X-RateLimit-Remaining","0","X-RateLimit-Reset",Long.toString(System.currentTimeMillis()/1000+3600)),
                response("secondary.test",403,"Secondary rate limit"),response("retry.test",429,"","Retry-After","120"))){
            try(r){GitHubLimit.observe(r);throw new AssertionError("Limit missed");}
            catch(IOException expected){assert expected.getMessage().contains("Try again after");}
            try{GitHubLimit.check(r.request().url().host());throw new AssertionError("Request sent during pause");}
            catch(IOException expected){assert expected.getMessage().contains("Try again after");}
        }
        GitHubLimit.check("github.com");
        System.out.println("GitHub 403, 429 and host isolation tests passed");
    }

    public static void main(String[] args)throws Exception{
        limits();
        proxyRouting();
        androidChannels();
        File dir=new File(args[0]);
        CatalogRepository repo=new CatalogRepository();
        try{
        assert CatalogSource.read(null).size()==2;
        assert CatalogSource.read("[]").isEmpty();
        assert new CatalogSource("Demo","https://github.com/demo/apps.git",true,false).location.equals("demo/apps");
        for(String url:List.of("http://github.com/a/b","../a","a/..","https://github.com.evil/a/index.json","https://other.invalid/demo/repo")){
            try{new CatalogSource("Test",url,true,false);throw new AssertionError(url);}catch(IllegalArgumentException expected){}
        }
        assert CatalogRepository.validAssetUrl(URL);
        assert !CatalogRepository.validAssetUrl(URL.replace("github.com","github.com.invalid"));
        assert !CatalogRepository.validAssetUrl(URL.replace("nbtpkg","zip"));
        assert !CatalogRepository.validAssetUrl(URL.replace("v2",".."));
        assert CatalogRelease.compareVersions("1.10.0","1.9.9")>0;
        assert CatalogRelease.compareVersions("1.0.0","1.0.0-rc1")>0;
        String link="https://raw.githubusercontent.com/demo/apps/main/index.json";
        CatalogSource source=new CatalogSource("Demo",link,true,false);
        CatalogSource beta=new CatalogSource("Beta",link,true,true);
        CatalogSource other=new CatalogSource("Other",link.replace("demo","other"),true,false);
        assert CatalogSource.read(CatalogSource.encode(List.of(beta))).get(0).unstable;
        JSONArray list=new JSONArray().put(entry("1.0.0")).put(entry("2.0.0")).put(entry("3.0.0").put("prerelease",true))
                .put(entry("4.0.0").put("draft",true)).put(entry("5.0.0").put("sha256","bad")).put(entry("2.0.0"));
        String json=new JSONObject().put("format",1).put("packages",list).toString();
        cache(dir,link,json);cache(dir,other.location,json);
        var results=repo.load(dir,List.of(source,other),"*");
        assert !repo.refreshSummary().startsWith("Offline cache:");
        assert results.size()==4 && results.get(0).version.equals("2.0.0");
        assert !results.get(0).key().equals(results.get(2).key());
        assert repo.hasRejectedReleases();
        assert repo.load(dir,List.of(beta),"").size()==3;
        var mixed=List.of(beta,other);
        assert !CatalogSource.allUnstable(mixed);
        var previews=CatalogSource.read(CatalogSource.encode(CatalogSource.withChannel(mixed,true)));
        assert CatalogSource.allUnstable(previews);
        var visible=repo.load(dir,previews,"");
        assert visible.size()==6 && visible.get(0).prerelease && visible.get(0).version.equals("3.0.0");
        var stable=CatalogSource.withChannel(previews,false);
        assert repo.load(dir,stable,"").size()==4 && stable.stream().noneMatch(s->s.unstable);
        assert !CatalogSource.withChannel(List.of(new CatalogSource("Off",link,false,false)),true).get(0).enabled;
        assert !CatalogSource.allUnstable(CatalogSource.read(null));
        assert repo.load(dir,List.of(new CatalogSource("Off",link,false,true)),"").isEmpty();
        File file=new File(dir,"asset");
        byte[] data={1,2,3};
        CatalogRepository.verifyAsset(new ByteArrayInputStream(data),file,3,CatalogRepository.sha256(data));
        for(int size:new int[]{2,3,4}){
            try{CatalogRepository.verifyAsset(new ByteArrayInputStream(data),file,size,SHA);throw new AssertionError();}
            catch(IOException expected){}
        }
        try{repo.downloadAsset(results.get(0),dir,()->true,n->{});throw new AssertionError();}
        catch(IOException expected){assert expected.getMessage().contains("cancelled");}
        System.out.println("Source, index, version, isolation, cache and integrity tests passed");
        if(args.length>1 && args[1].equals("--live")){
            var sources=CatalogSource.read(null);
            var releases=repo.load(dir,sources,"*");
            System.out.println(repo.refreshSummary());
            var ids=new HashSet<String>();
            for(var release:releases)if(ids.add(release.id)){
                File asset=repo.downloadAsset(release,dir,()->false,n->{});
                var verified=NbtpkgArchive.verify(new FileInputStream(asset),dir);
                assert verified.manifest.id.equals(release.id) && verified.manifest.version.equals(release.version);
                assert verified.sha256.equals(release.assetDigest);
                System.out.println(release.id+" "+release.version+" "+verified.manifest.placements.size()+" files");
            }
            assert ids.contains("aa-tile") && ids.contains(CatalogRelease.AA_ID);
            assert releases.stream().filter(r->r.id.equals(CatalogRelease.AA_ID)).count()>1;
            var index=new CatalogSource("Tile","https://github.com/spector15155/nbt-store-plugins/releases/download/aa-tile/v5.0.0/index.json",true,false);
            var snapshot=repo.load(dir,List.of(index),"*");
            assert snapshot.size()==1 && snapshot.get(0).id.equals("aa-tile");
            assert repo.load(dir,sources,"").size()==releases.size();
        }
        }finally{repo.closeConnections();}
    }
}
