package dev.nbt.workbench;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.*;
import java.security.spec.X509EncodedKeySpec;
import java.util.*;
import java.util.regex.*;
import java.util.zip.*;
import okhttp3.*;

/** Only a complete, signed release can become the active set of native files. */
final class NativeRelease {
    private static final String KEY = "MIIBIjANBgkqhkiG9w0BAQEFAAOCAQ8AMIIBCgKCAQEAvXsELr8yVVLHmkN8IwQIWdZmjAj2SrZCbyU97J6HyKrNXT+nExny8/TFqgXwTs/5PM7yeOuC7wU/myulYfryUfa17YRW9ZuGyu6k9mhBsMjwHKzh2+HeyHn8PvqIhqq3PSDv2nB9UIfaSBT/s1o4KqVj8w0IljC9E44GGSypQUFgi/q6oEB3Br2Mgbljp+Iw9bBRlMD/L1dxuEDKr1WMQJT2FXWTwqtZcS17WEQujfy3PvLcyWNiPwWpSFmifqSz0HADLRTpbGjL/l0y2YrKO9Ch9n0uJxKM5xm8OM6KKbT8Q0q3NsuEWFofeIWldSuS5qQ7o/5hirsuPXnwJZ8DkwIDAQAB";
    private static final String BASE = "https://github.com/spector15155/nbt-store-manager/releases/";
    private static final int LIMIT = 64 * 1024 * 1024;
    private static final String VER = "([0-9]{1,4}\\.[0-9]{1,4}\\.[0-9]{1,4}(?:-dev)?)";
    private static final Pattern FORMAT = Pattern.compile("\\{\"agent\":\""+VER+"\",\"format\":1,\"sha256\":\"([a-f0-9]{64})\",\"size\":([0-9]{1,8}),\"store\":\""+VER+"\",\"version\":\""+VER+"\"\\}");
    private static final OkHttpClient HTTP = new OkHttpClient.Builder().followRedirects(false)
            .callTimeout(90, java.util.concurrent.TimeUnit.SECONDS).build();
    private static volatile NativeRelease active;
    final String version, store, agent, hash;
    final int size;
    String kit;
    private final Map<String,byte[]> files = new HashMap<>();

    final boolean independent;
    private boolean persisted;
    private SystemPackage corePart,storePart;
    private NativeRelease(SystemPackage core,SystemPackage hmi)throws IOException{
        if(!"nbt-core".equals(core.id) || !"nbt-store-hmi".equals(hmi.id))throw new IOException("Unexpected component roles.");
        independent=true;
        corePart=core;storePart=hmi;
        agent=core.version;store=hmi.version;
        version="0.2.13"; // Last legacy catalog baseline, used only for the old update channel.
        hash=SystemPackage.sha((core.digest+hmi.digest).getBytes(StandardCharsets.US_ASCII));
        size=core.archive.length+hmi.archive.length;
        files.putAll(core.files);files.putAll(hmi.files);
        validateFiles();
        Properties manager=new Properties();
        manager.load(new ByteArrayInputStream(files.get("store/metadata.properties")));
        if(!SystemPackage.sha(files.get("store/manager.zip")).equals(manager.getProperty("archive.sha256")))
            throw new IOException("Store archive differs from its signed metadata.");
    }
    static SystemPackage verifySystem(InputStream in)throws IOException{return SystemPackage.verify(in,KEY);}
    static synchronized NativeRelease components(File dir,InputStream core,InputStream store,SystemPackage replacement)throws IOException{
        if(replacement==null && active!=null)return active;
        SystemPackage c=active!=null && active.independent?active.corePart:verifySystem(core);
        SystemPackage h=active!=null && active.independent?active.storePart:verifySystem(store);
        if(replacement!=null){
            if(replacement.id.equals("nbt-core"))c=replacement;else h=replacement;
        }
        NativeRelease next=new NativeRelease(c,h);
        if(replacement==null)return active=next;
        if(active!=null && active.persisted && active.hash.equals(next.hash))return active;
        return saveComponents(dir,next);
    }
    private static NativeRelease saveComponents(File dir,NativeRelease next)throws IOException{
        SystemPackage c=next.corePart,h=next.storePart;
        Path tmp=slot(dir,4);
        try(DataOutputStream out=new DataOutputStream(Files.newOutputStream(tmp))){
            out.writeShort(0);out.writeInt(c.archive.length);out.write(c.archive);out.write(h.archive);
        }
        return publish(dir,next,tmp);
    }
    private static NativeRelease readComponents(DataInputStream in)throws IOException{
        int len=in.readInt();
        if(len<=0 || len>SystemPackage.LIMIT)throw new IOException("Invalid Core size.");
        byte[] bytes=new byte[len];in.readFully(bytes);
        return new NativeRelease(verifySystem(new ByteArrayInputStream(bytes)),verifySystem(in));
    }

    private NativeRelease(byte[] manifest, byte[] signature) throws IOException {
        independent=false;
        try {
            Signature verifier = Signature.getInstance("SHA256withRSA");
            verifier.initVerify(KeyFactory.getInstance("RSA").generatePublic(
                    new X509EncodedKeySpec(Base64.getDecoder().decode(KEY))));
            verifier.update("NBT-STORE-RELEASE-1\n".getBytes(StandardCharsets.US_ASCII));
            verifier.update(manifest);
            if (!verifier.verify(signature)) throw new IOException("Invalid Store release signature.");
        } catch (GeneralSecurityException e) { throw new IOException("Cannot verify Store release.",e); }
        Matcher m = FORMAT.matcher(new String(manifest, StandardCharsets.US_ASCII));
        if (!m.matches()) throw new IOException("Unsupported Store release. Update the Android app.");
        agent=m.group(1); hash=m.group(2); size=Integer.parseInt(m.group(3)); store=m.group(4); version=m.group(5);
        if (size<1 || size>LIMIT+65536 || version.endsWith("-dev")) throw new IOException("Invalid Store release.");
    }

    private static byte[] read(InputStream input,int limit) throws IOException {
        ByteArrayOutputStream out=new ByteArrayOutputStream();
        byte[] buffer=new byte[32768];
        for(int n;(n=input.read(buffer))!=-1;){
            if(out.size()+n>limit)throw new IOException("Release exceeds size limit.");
            out.write(buffer,0,n);
        }
        return out.toByteArray();
    }

    private NativeRelease unpack(byte[] archive) throws IOException {
        try {
            StringBuilder hex=new StringBuilder();
            for(byte b:MessageDigest.getInstance("SHA-256").digest(archive))hex.append(String.format(Locale.ROOT,"%02x",b&255));
            if(archive.length!=size || !hash.contentEquals(hex))throw new IOException("Store release checksum mismatch.");
        } catch(NoSuchAlgorithmException e){throw new IOException(e);}
        try(ZipInputStream zip=new ZipInputStream(new ByteArrayInputStream(archive))){
            int remaining=LIMIT;
            for(ZipEntry entry;(entry=zip.getNextEntry())!=null;){
                String name=entry.getName();
                if(files.size()>=48 || !name.matches("[a-z-]+/[A-Za-z0-9_.-]+") || files.containsKey(name))
                    throw new IOException("Unexpected Store release entry.");
                byte[] data=read(zip,remaining);
                if(data.length==0)throw new IOException("Empty Store release entry.");
                files.put(name,data);remaining-=data.length;
            }
        }
        return validateFiles();
    }
    private NativeRelease validateFiles()throws IOException{
        for(String name:REQUIRED)if(!files.containsKey(name))throw new IOException("Missing release file: "+name);
        kit=new String(files.get("store-install/kit.sha256"),StandardCharsets.US_ASCII).trim();
        Properties manager=new Properties(), companion=new Properties();
        manager.load(new ByteArrayInputStream(files.get("store/metadata.properties")));
        companion.load(new ByteArrayInputStream(files.get("companion/metadata.properties")));
        if(!kit.matches("[0-9a-f]{64}") || !kit.equals(manager.getProperty("manifest.sha256"))
                || !store.equals(manager.getProperty("version")) || !agent.equals(companion.getProperty("version")))
            throw new IOException("Mismatched Store release metadata.");
        return this;
    }

    private static final String[] REQUIRED = {
        "companion/agent.bin","companion/agent.sig","companion/metadata.properties",
        "store/manager.zip","store/metadata.properties","store-install/kit.sha256",
        "store-install/installer.bin","store-install/metadata.properties",
        "store-lifecycle/lifecycle.bin","store-lifecycle/metadata.properties",
        "store-unload/unload.bin","store-unload/metadata.properties",
        "recovery/probe.bin","recovery/metadata.properties",
        "manual/discovery.bin","manual/metadata.properties","manual/registration.bin","manual/registration.properties",
        "manual/load.bin","manual/load.properties","manual/version.bin","manual/version.properties",
        "manual/registered.bin","manual/registered.properties"
    };

    static NativeRelease current(){return active;}
    static InputStream open(String name)throws IOException{
        NativeRelease release=active;
        byte[] data=release==null?null:release.files.get(name);
        if(data==null)throw new IOException("Download Store components in Tools first.");
        return new ByteArrayInputStream(data);
    }

    static byte[] componentAsset(String url)throws IOException{
        return request(url,SystemPackage.LIMIT,true);
    }
    static byte[] download(String url,int limit)throws IOException{
        try{return request(url,limit,false);}
        catch(IOException direct){
            if(!url.startsWith(BASE))throw direct;
            String api="https://api.github.com/repos/spector15155/nbt-store-manager/releases/";
            String path=url.substring(BASE.length());
            String[] parts=path.split("/");
            if(parts.length!=3)throw direct;
            String endpoint;
            if(path.startsWith("latest/download/"))endpoint="latest";
            else if(parts[0].equals("download")&&parts[1].matches("v[0-9.]+"))endpoint="tags/"+parts[1];
            else throw direct;
            byte[] data=request(api+endpoint,1024*1024,false);
            try{
                org.json.JSONObject release=new org.json.JSONObject(new String(data,StandardCharsets.UTF_8));
                if(release.optBoolean("draft",true)||endpoint.equals("latest")&&release.optBoolean("prerelease",true))
                    throw direct;
                org.json.JSONArray assets=release.getJSONArray("assets");
                for(int i=0;i<assets.length();i++){
                    org.json.JSONObject asset=assets.getJSONObject(i);
                    if(parts[2].equals(asset.getString("name")) && asset.getLong("size")<=limit && asset.getLong("id")>0)
                        return request(api+"assets/"+asset.getLong("id"),limit,true);
                }
            }catch(org.json.JSONException error){throw new IOException("Invalid GitHub release information.",error);}
            throw direct;
        }
    }

    private static byte[] request(String url,int limit,boolean binary)throws IOException{
        HttpUrl target=HttpUrl.parse(url);
        for(int count=0;count<5;count++){
            if(target==null || !target.isHttps() || target.port()!=443 ||
                    !Arrays.asList("github.com","api.github.com","release-assets.githubusercontent.com","objects.githubusercontent.com",
                            "github-releases.githubusercontent.com").contains(target.host()))
                throw new IOException("Unexpected release download address.");
            Request.Builder request=new Request.Builder().url(target);
            if(binary && target.host().equals("api.github.com"))request.header("Accept","application/octet-stream");
            GitHubLimit.check(target.host());
            try(Response response=InternetProxy.client(HTTP).newCall(request.build()).execute()){
                GitHubLimit.observe(response);
                if(response.isRedirect()){
                    String next=response.header("Location");
                    target=next==null?null:target.resolve(next);
                    continue;
                }
                if(response.code()!=200 || response.body()==null)
                    throw new IOException(response.code()==404?"No public Store release found.":"GitHub returned HTTP "+response.code());
                return read(response.body().byteStream(),limit);
            }
        }
        throw new IOException("Too many release redirects.");
    }

    private static Path slot(File dir,int index){return new File(dir,"native-release-"+index).toPath();}
    private static int selected;
    static synchronized NativeRelease importKit(File dir,InputStream source)throws IOException{
        DataInputStream in=new DataInputStream(source);
        try{
            int length=in.readUnsignedShort();
            if(length<1 || length>2048)throw new IOException("Choose a signed .nbtkit file.");
            byte[] manifest=new byte[length], signature=new byte[256];
            in.readFully(manifest);
            in.readFully(signature);
            NativeRelease release=new NativeRelease(manifest,signature);
            byte[] payload=read(in,release.size);
            if(active!=null && active.hash.equals(release.hash) && active.version.equals(release.version)){
                release.unpack(payload);
                return active;
            }
            return save(dir,manifest,signature,payload);
        }catch(EOFException truncated){throw new IOException("Incomplete .nbtkit file.",truncated);}
    }

    private static NativeRelease load(Path path)throws IOException{
        try(DataInputStream in=new DataInputStream(Files.newInputStream(path))){
            int length=in.readUnsignedShort();
            if(length==0)return readComponents(in);
            if(length>2048)throw new IOException("Damaged release manifest.");
            byte[] manifest=new byte[length], signature=new byte[256];
            in.readFully(manifest);in.readFully(signature);
            NativeRelease release=new NativeRelease(manifest,signature);
            return release.unpack(read(in,release.size));
        }
    }

    static synchronized NativeRelease restore(File dir)throws IOException{
        if(active!=null)return active;
        Path pointer=slot(dir,2);
        if(!Files.exists(pointer))return null;
        selected="1".equals(new String(Files.readAllBytes(pointer),StandardCharsets.US_ASCII))?1:0;
        try{NativeRelease saved=load(slot(dir,selected));saved.persisted=true;return active=saved;}
        catch(IOException damaged){return select(dir,1-selected,load(slot(dir,1-selected)));}
    }

    private static NativeRelease select(File dir,int index,NativeRelease release)throws IOException{
        Path tmp=slot(dir,3);
        Files.write(tmp,new byte[]{(byte)('0'+index)});
        Files.move(tmp,slot(dir,2),StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
        selected=index;release.persisted=true;
        return active=release;
    }

    static NativeRelease header(File file)throws IOException{
        try(DataInputStream in=new DataInputStream(new FileInputStream(file))){
            int length=in.readUnsignedShort();
            if(length==0)return readComponents(in);
            if(length>2048)throw new IOException("Damaged release manifest.");
            byte[] manifest=new byte[length], signature=new byte[256];
            in.readFully(manifest);in.readFully(signature);
            return new NativeRelease(manifest,signature);
        }
    }

    static synchronized boolean isSelected(File file){
        return active!=null && active.persisted && file.toPath().equals(slot(file.getParentFile(),selected));
    }

    static synchronized void remove(File file)throws IOException{
        if(isSelected(file)){
            Files.deleteIfExists(slot(file.getParentFile(),2));
            active=null;
        }
        Files.deleteIfExists(file.toPath());
    }

    static synchronized NativeRelease choose(File file)throws IOException{
        File dir=file.getParentFile();
        for(int i=0;i<2;i++)if(file.toPath().equals(slot(dir,i)))return select(dir,i,load(file.toPath()));
        try(DataInputStream in=new DataInputStream(new BufferedInputStream(new FileInputStream(file)))){
            in.mark(2);
            if(in.readUnsignedShort()==0){
                NativeRelease split=readComponents(in);
                return saveComponents(dir,split);
            }
            in.reset();
            return importKit(dir,in);
        }
    }

    static void pin(File dir,NativeRelease release)throws IOException{
        new File(dir,"keep-"+release.hash).createNewFile();
    }

    static synchronized NativeRelease previous(File dir)throws IOException{
        if(active==null || !Files.exists(slot(dir,1-selected)))throw new IOException("No previous download on this phone.");
        return select(dir,1-selected,load(slot(dir,1-selected)));
    }

    boolean preview;
    private byte[] signedManifest, signedSignature;

    private static String lastTag;
    private static byte[] lastManifest,lastSignature;
    private static long checkedAt;

    static synchronized NativeRelease latest(String tag,boolean preview)throws IOException{
        String base=BASE+(tag.equals("latest")?"latest/download/":"download/"+tag+"/");
        long age=System.nanoTime()-checkedAt;
        boolean reuse=tag.equals(lastTag)&&age>=0&&age<GitHubLimit.REFRESH_MS*1_000_000L;
        byte[] manifest=reuse?lastManifest:download(base+"manifest.json",2048);
        byte[] signature=reuse?lastSignature:download(base+"manifest.sig",256);
        NativeRelease release=new NativeRelease(manifest,signature);
        if(!tag.equals("latest") && !tag.equals("v"+release.version))
            throw new IOException("Release tag differs from the signed version.");
        release.preview=preview;
        if(!reuse){
            lastTag=tag;lastManifest=manifest;lastSignature=signature;checkedAt=System.nanoTime();
        }
        release.signedManifest=manifest;
        release.signedSignature=signature;
        return release;
    }

    static int compare(String left,String right){
        String[] a=left.split("[.]"), b=right.split("[.]");
        for(int i=0;i<3;i++){
            int cmp=Integer.compare(Integer.parseInt(a[i]),Integer.parseInt(b[i]));
            if(cmp!=0)return cmp;
        }
        return 0;
    }

    boolean newerThan(NativeRelease other){
        return other==null || compare(version,other.version)>0;
    }

    static synchronized NativeRelease fetch(File dir,NativeRelease release,boolean returnToStable)throws IOException{
        if(active!=null && active.version.equals(release.version) && active.hash.equals(release.hash)){
            active.preview=release.preview;
            return active;
        }
        boolean stableSwitch=returnToStable && active!=null && active.preview && !release.preview &&
                compare(release.version,active.version)<0;
        if(!release.newerThan(active) && !stableSwitch)
            throw new IOException("Older or conflicting release. Keep the saved download.");
        return fetchSelected(dir,release);
    }

    static synchronized NativeRelease fetchMatchingInstaller(NativeRelease patch,String expectedKit)throws IOException{
        if(active==null || !expectedKit.equals(active.kit) || !patch.newerThan(active))
            throw new IOException("Selected Store kit changed. Select Install again.");
        byte[] archive=download(BASE+"download/v"+patch.version+"/components.zip",patch.size);
        // The helper is temporary. Keep the chosen kit and its agent selected on disk.
        NativeRelease verified=new NativeRelease(patch.signedManifest,patch.signedSignature).unpack(archive);
        if(!expectedKit.equals(verified.kit))throw new IOException("Installer does not match the selected Store.");
        return verified;
    }

    InputStream installerFile(String name)throws IOException{
        if(!name.equals("installer.bin") && !name.equals("metadata.properties"))throw new IOException("Unknown installer file");
        return new ByteArrayInputStream(files.get("store-install/"+name));
    }

    static synchronized NativeRelease fetchSelected(File dir,NativeRelease release)throws IOException{
        byte[] archive=download(BASE+"download/v"+release.version+"/components.zip",release.size);
        NativeRelease selected=save(dir,release.signedManifest,release.signedSignature,archive);
        selected.preview=release.preview;
        return selected;
    }

    static synchronized NativeRelease save(File dir,byte[] manifest,byte[] signature,byte[] archive)throws IOException{
        NativeRelease release=new NativeRelease(manifest,signature).unpack(archive);
        Path tmp=slot(dir,4);
        try(DataOutputStream out=new DataOutputStream(Files.newOutputStream(tmp))){
            out.writeShort(manifest.length);out.write(manifest);out.write(signature);out.write(archive);
        }
        return publish(dir,release,tmp);
    }
    private static NativeRelease publish(File dir,NativeRelease release,Path tmp)throws IOException{
        int next=1-selected;
        Path old=slot(dir,next);
        if(Files.exists(old)){
            NativeRelease prior=null;
            try{prior=header(old.toFile());}catch(IOException damaged){/* Reuse damaged slot. */}
            if(prior!=null && new File(dir,"keep-"+prior.hash).exists())
                Files.move(old,new File(dir,"kit-"+prior.hash+".nbtkit").toPath(),StandardCopyOption.REPLACE_EXISTING);
        }
        Files.move(tmp,slot(dir,next),StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
        NativeRelease result=select(dir,next,release);
        // Selecting a previously archived version must not leave a second copy.
        Files.deleteIfExists(new File(dir,"kit-"+result.hash+".nbtkit").toPath());
        return result;
    }
}
