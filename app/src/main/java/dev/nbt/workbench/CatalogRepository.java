package dev.nbt.workbench;

import android.util.JsonReader;
import android.util.JsonToken;
import okhttp3.*;

import java.io.*;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/** Read-only GitHub catalog and bounded verifier for nbt-store-plugins release archives. */
public final class CatalogRepository {
    private static final long MAX_ASSET=32L*1024*1024, MAX_FILE=32L*1024*1024, MAX_PACKAGE=128L*1024*1024;
    private static final Pattern REPO=Pattern.compile("[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+");
    private static final Pattern ID=Pattern.compile("[a-z][a-z0-9-]{0,30}"), VERSION=Pattern.compile("[0-9]{1,3}\\.[0-9]{1,3}\\.[0-9]{1,3}");
    private static final Pattern HASH=Pattern.compile("[0-9a-f]{64}");
    private static final Set<String> REDIRECT_HOSTS=Set.of("github.com","api.github.com","githubusercontent.com","objects.githubusercontent.com","release-assets.githubusercontent.com","github-releases.githubusercontent.com");
    public static final String DEFAULT_REPOSITORY="spector15155/nbt-store-plugins";
    private final String repository;
    private final OkHttpClient client;
    private volatile Call downloadCall;
    private final Map<String,Integer> skipped=new LinkedHashMap<>();
    private volatile String refreshSummary="";
    private volatile int scannedReleases;
    String refreshSummary(){return refreshSummary;}
    boolean hasRejectedReleases(){return scannedReleases>0&&!skipped.isEmpty();}
    private void skipped(String reason){skipped.merge(reason,1,Integer::sum);}
    void cancelDownload(){Call call=downloadCall;if(call!=null)call.cancel();}

    public CatalogRepository() { this(DEFAULT_REPOSITORY); }
    CatalogRepository(String repository) {
        if(repository==null || !REPO.matcher(repository).matches() || repository.split("/").length!=2 || !"nbt-store-plugins".equals(repository.substring(repository.indexOf('/')+1)))
            throw new IllegalArgumentException("Catalog must be one exact owner/nbt-store-plugins repository");
        this.repository=repository;
        this.client=new OkHttpClient.Builder().followRedirects(false).followSslRedirects(false).callTimeout(120,java.util.concurrent.TimeUnit.SECONDS).build();
    }

    private static IOException bad(String message) { return new IOException(message); }
    private static boolean version(String value) {
        if(value==null || !VERSION.matcher(value).matches()) return false;
        for(String part:value.split("\\.")) if(Integer.parseInt(part)>999) return false;
        return true;
    }
    static boolean validTag(String tag) {
        if(tag==null) return false; int slash=tag.indexOf("/v");
        return slash>0 && tag.indexOf('/',slash+1)<0 && ID.matcher(tag.substring(0,slash)).matches() && version(tag.substring(slash+2));
    }
    private static String hex(byte[] bytes) { StringBuilder b=new StringBuilder(); for(byte v:bytes)b.append(String.format(Locale.ROOT,"%02x",v&255)); return b.toString(); }
    static String sha256(byte[] bytes) { try{return hex(MessageDigest.getInstance("SHA-256").digest(bytes));}catch(NoSuchAlgorithmException e){throw new AssertionError(e);} }

    private Response get(String url) throws IOException {return get(url,null);}
    private Response get(String url,java.util.function.BooleanSupplier cancel) throws IOException {
        String current=url;
        for(int redirects=0;redirects<=5;redirects++) {
            URI uri=URI.create(current);
            if(!"https".equalsIgnoreCase(uri.getScheme()) || uri.getUserInfo()!=null || uri.getPort()!=-1 && uri.getPort()!=443 || uri.getHost()==null || !REDIRECT_HOSTS.contains(uri.getHost().toLowerCase(Locale.ROOT))) throw bad("Release URL left approved GitHub hosts");
            Request request=new Request.Builder().url(current).header("User-Agent","NBT-Workbench-Android").header("Accept","application/vnd.github+json").build();
            if(cancel!=null&&cancel.getAsBoolean())throw bad("Download cancelled");
            Call call=client.newCall(request);if(cancel!=null)downloadCall=call;
            if(cancel!=null&&cancel.getAsBoolean())call.cancel();
            Response response=call.execute();
            if(response.code()>=300 && response.code()<400) {
                String location=response.header("Location"); response.close();
                if(location==null || redirects==5) throw bad("Invalid GitHub redirect");
                current=uri.resolve(location).toString(); continue;
            }
            if(!response.isSuccessful()) { int code=response.code(); response.close(); throw bad("GitHub request failed: HTTP "+code); }
            return response;
        }
        throw bad("Too many GitHub redirects");
    }

    /** Loads stable releases and returns one newest parsable release per plugin id. */
    public List<CatalogRelease> refresh() throws IOException {
        return loadPages(null,null);
    }

    List<CatalogRelease> load(File directory,boolean force) throws IOException {
        File cache=new File(directory,"catalog-v1.bin");
        long age=System.currentTimeMillis()-cache.lastModified();
        if(!force && age>=0 && age<86400000L && cache.isFile()){
            try{return cached(cache);}catch(IOException|RuntimeException invalid){ /* Fetch a new copy. */ }
        }
        File temp=null;
        try{
            temp=File.createTempFile("catalog-", ".tmp", directory);
            List<CatalogRelease> releases;
            try(DataOutputStream out=new DataOutputStream(new BufferedOutputStream(new FileOutputStream(temp)))){
                out.writeUTF(repository);
                releases=loadPages(null,out);
            }
            if(!temp.renameTo(cache))refreshSummary+=" (cache unavailable)";
            return releases;
        }catch(IOException unavailable){
            if(cache.isFile()){
                try{
                    List<CatalogRelease> previous=cached(cache);
                    refreshSummary="Offline cache: "+refreshSummary;
                    return previous;
                }catch(IOException|RuntimeException invalid){unavailable.addSuppressed(invalid);}
            }
            throw unavailable;
        }finally{if(temp!=null)temp.delete();}
    }

    private List<CatalogRelease> cached(File cache)throws IOException{
        try(DataInputStream in=new DataInputStream(new BufferedInputStream(new FileInputStream(cache)))){
            if(!repository.equals(in.readUTF()))throw bad("Different catalog");
            return loadPages(in,null);
        }
    }

    private List<CatalogRelease> loadPages(DataInputStream cache,DataOutputStream output)throws IOException {
        Map<String,CatalogRelease> latest=new HashMap<>();skipped.clear();scannedReleases=0;refreshSummary="Refresh in progress";
        for(int page=1;page<=10;page++) {
            String url="https://api.github.com/repos/"+repository+"/releases?per_page=100&page="+page;
            ReleasePage parsed;
            byte[] data;
            if(cache!=null){
                int size=cache.readInt();
                if(size<2 || size>2*1024*1024)throw bad("Invalid catalog page size");
                data=new byte[size];
                cache.readFully(data);
            }else{
                try(Response response=get(url);InputStream input=boundedCatalog(response.body().byteStream())){
                    ByteArrayOutputStream bytes=new ByteArrayOutputStream();
                    byte[] buffer=new byte[8192];
                    int count;
                    while((count=input.read(buffer))!=-1)bytes.write(buffer,0,count);
                    data=bytes.toByteArray();
                }
                if(output!=null){output.writeInt(data.length);output.write(data);}
            }
            try(JsonReader reader=new JsonReader(new InputStreamReader(new ByteArrayInputStream(data),StandardCharsets.UTF_8))){
                parsed=parseReleases(reader);
            }
            scannedReleases+=parsed.count;
            for(CatalogRelease r:parsed.releases) {
                CatalogRelease old=latest.get(r.id);
                if(old==null || CatalogRelease.compareVersions(r.version,old.version)>0) latest.put(r.id,r);
            }
            if(parsed.count<100) break;
        }
        ArrayList<CatalogRelease> result=new ArrayList<>(latest.values());
        result.sort(Comparator.comparing(r->r.id));
        refreshSummary="Release records: "+scannedReleases+"; visible app releases: "+result.size()+"; skipped: "+skipped;
        return Collections.unmodifiableList(result);
    }

    static InputStream boundedCatalog(InputStream input){return new FilterInputStream(input){
        private int remaining=2*1024*1024;
        @Override public int read()throws IOException{int n=super.read();if(n>=0 && --remaining<0)throw bad("Catalog page exceeds size limit");return n;}
        @Override public int read(byte[] bytes,int offset,int length)throws IOException{int n=in.read(bytes,offset,Math.min(length,Math.max(1,remaining+1)));if(n>remaining)throw bad("Catalog page exceeds size limit");if(n>0)remaining-=n;return n;}
    };}

    private static final class ReleasePage { final List<CatalogRelease> releases; final int count; ReleasePage(List<CatalogRelease> r,int c){releases=r;count=c;} }
    private ReleasePage parseReleases(JsonReader in) throws IOException {
        ArrayList<CatalogRelease> out=new ArrayList<>(); int count=0; in.beginArray();
        while(in.hasNext()) {
            count++;
            if(count>100)throw bad("Catalog page exceeds release count limit");
            String tag=null,title=null; boolean draft=false,prerelease=false; ArrayList<String[]> assets=new ArrayList<>();
            in.beginObject(); while(in.hasNext()) {
                String key=in.nextName();
                if(key.equals("tag_name")) tag=in.nextString();
                else if(key.equals("name")) { if(in.peek()==JsonToken.NULL) { in.nextNull(); title=null; } else title=in.nextString(); }
                else if(key.equals("draft")) draft=in.nextBoolean(); else if(key.equals("prerelease")) prerelease=in.nextBoolean();
                else if(key.equals("assets")) {
                    in.beginArray(); while(in.hasNext()) { String n=null,digest=null,download=null; long size=-1;
                        in.beginObject(); while(in.hasNext()) { String k=in.nextName(); if(k.equals("name")) n=in.nextString(); else if(k.equals("digest")) { if(in.peek()==JsonToken.NULL) in.nextNull(); else digest=in.nextString(); } else if(k.equals("browser_download_url")) download=in.nextString(); else if(k.equals("size")) size=in.nextLong(); else in.skipValue(); } in.endObject();
                        if(assets.size()>=16)throw bad("Release asset count exceeds limit");
                        assets.add(new String[]{n,digest,download,Long.toString(size)});
                    } in.endArray();
                } else in.skipValue();
            } in.endObject();
            if(draft || prerelease || tag==null){skipped("draft_prerelease_or_missing_tag");continue;}
            int slash=tag.indexOf("/v"); if(!validTag(tag)){skipped("invalid_release_tag");continue;}
            String id=tag.substring(0,slash), ver=tag.substring(slash+2);
            if(!ID.matcher(id).matches() || !version(ver) || title==null || title.trim().isEmpty() || title.length()>80 || title.contains("\n")){skipped("invalid_title_or_version");continue;}
            if(assets.size()!=1){skipped("asset_count");continue;}
            String[] a=assets.get(0); long size=Long.parseLong(a[3]);
            if(a[0]==null || !a[0].equals(id+".zip") || a[1]==null || !a[1].matches("sha256:[0-9a-f]{64}") || a[2]==null || size<1 || size>MAX_ASSET){skipped("asset_name_digest_or_size");continue;}
            URI asset;try{asset=URI.create(a[2]);}catch(IllegalArgumentException invalid){skipped("asset_url");continue;}
            if(!"https".equals(asset.getScheme()) || !"github.com".equalsIgnoreCase(asset.getHost()) || !asset.getPath().startsWith("/"+repository+"/releases/download/")){skipped("asset_url");continue;}
            out.add(new CatalogRelease(repository,id,title.trim(),ver,tag,a[0],size,a[1].substring(7),a[2]));
        }
        in.endArray(); return new ReleasePage(out,count);
    }

    /** Downloads the exact release asset to cache, then verifies digest and package.npm. */
    // Published before the catalog ZIP included the companion cluster renderer.
    static final String PLAYER_133="42ee09f5bd98b5ba58a1fc153a8b4663c2be300763e1d5e700c91d38150f48d9";
    byte[] player(CatalogPackage pkg,File cache,java.util.function.BooleanSupplier cancel)throws IOException{
        if(!"1.9.133".equals(pkg.packageVersion))throw bad("Release does not include kombi-player");
        File cached=new File(cache,"kombi-player-"+PLAYER_133);
        if(cached.length()==519943){
            byte[] data=Files.readAllBytes(cached.toPath());
            if(sha256(data).equals(PLAYER_133))return data;
        }
        File part=File.createTempFile("player-",".part",cache);
        try(Response r=get("https://github.com/Sq00ky/Supra-iDrive6-Android-Auto/releases/download/v1.9.133/kombi-player",cancel)){
            verifyAsset(r.body().byteStream(),part,519943,PLAYER_133);
            if(cancel.getAsBoolean())throw bad("Download cancelled");
            byte[] data=Files.readAllBytes(part.toPath());
            Files.move(part.toPath(),cached.toPath(),java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            return data;
        }finally{downloadCall=null;part.delete();}
    }

    public CatalogPackage download(CatalogRelease release, File cacheDir) throws IOException {return download(release,cacheDir,()->false,n->{});}
    public CatalogPackage download(CatalogRelease release,File cacheDir,java.util.function.BooleanSupplier cancel,java.util.function.LongConsumer progress)throws IOException {
        if(release==null || !repository.equals(release.repository) || !release.assetDigest.matches("[0-9a-f]{64}")) throw bad("Release does not belong to this catalog");
        String expectedTag=release.id+"/v"+release.version;
        String expectedUrl="https://github.com/"+repository+"/releases/download/"+expectedTag+"/"+release.id+".zip";
        if(!release.tag.equals(expectedTag) || !release.assetName.equals(release.id+".zip") || !release.downloadUrl.equals(expectedUrl)) throw bad("Release metadata does not match the pinned catalog");
        if(!cacheDir.isDirectory() && !cacheDir.mkdirs()) throw bad("Cannot create package cache");
        File target=new File(cacheDir,release.id+"-"+release.version+".zip");
        if(target.isFile() && target.length()==release.assetSize && sha256(Files.readAllBytes(target.toPath())).equals(release.assetDigest))
            return inspect(release,target);
        File temp=File.createTempFile("catalog-", ".part",cacheDir);
        try {
            try(Response response=get(release.downloadUrl,cancel)) {
                InputStream stream=new FilterInputStream(response.body().byteStream()) {long count,last;@Override public int read(byte[] b,int off,int len)throws IOException{if(cancel.getAsBoolean())throw bad("Download cancelled");int n=super.read(b,off,len);if(n>0){count+=n;if(count-last>=65536||count==release.assetSize){progress.accept(count);last=count;}}return n;}};
                verifyAsset(stream,temp,release.assetSize,release.assetDigest);
            }
            if(cancel.getAsBoolean())throw bad("Download cancelled");
            CatalogPackage pkg=inspect(release,temp);
            if(cancel.getAsBoolean())throw bad("Download cancelled");
            if(target.exists() && !target.delete()) throw bad("Cannot replace cached package");
            if(!temp.renameTo(target)) throw bad("Cannot publish verified cache file");
            return new CatalogPackage(release,pkg.kind,pkg.packageId,pkg.packageVersion,pkg.firmware,target,pkg.files);
        } finally {downloadCall=null;if(temp.exists()) temp.delete(); }
    }

    static void verifyAsset(InputStream input, File destination, long expectedSize, String expectedDigest) throws IOException {
        if(expectedSize<1 || expectedSize>MAX_ASSET || expectedDigest==null || !HASH.matcher(expectedDigest).matches()) throw bad("Invalid GitHub asset metadata");
        MessageDigest digest; try{digest=MessageDigest.getInstance("SHA-256");}catch(NoSuchAlgorithmException e){throw new AssertionError(e);}
        long total=0;
        try(InputStream in=input; OutputStream out=new BufferedOutputStream(new FileOutputStream(destination))) {
            byte[] buf=new byte[16384]; int n; while((n=in.read(buf))!=-1) { total+=n; if(total>MAX_ASSET || total>expectedSize) throw bad("Release asset exceeds its declared size"); digest.update(buf,0,n); out.write(buf,0,n); }
        }
        if(total!=expectedSize || !hex(digest.digest()).equals(expectedDigest)) throw bad("Release asset size or SHA-256 mismatch");
    }

    static CatalogPackage inspect(CatalogRelease release, File archive) throws IOException {
        Map<String,CatalogPackage.FileRecord> records=new LinkedHashMap<>();
        String id=null,ver=null,kind=null,firmware=null; long payload=0;
        try(ZipFile zip=new ZipFile(archive)) {
            Enumeration<? extends ZipEntry> entries=zip.entries(); Set<String> names=new HashSet<>();
            while(entries.hasMoreElements()) {
                ZipEntry e=entries.nextElement(); String n=e.getName();
                if(names.size()>=16)throw bad("Package file count exceeds limit");
                if(!names.add(n) || e.isDirectory() || !n.matches("[A-Za-z0-9][A-Za-z0-9._-]{0,79}") || n.contains("..") || n.toLowerCase(Locale.ROOT).contains("hmiplugins") || n.endsWith(".sh") || n.equalsIgnoreCase("hook.txt") || n.equalsIgnoreCase("package.json")) throw bad("Unsafe or duplicate package entry: "+n);
                if(e.getSize()<0 || e.getSize()>MAX_FILE || e.getCompressedSize()>MAX_ASSET) throw bad("Package entry exceeds size limit: "+n);
                MessageDigest md; try{md=MessageDigest.getInstance("SHA-256");}catch(NoSuchAlgorithmException ex){throw new AssertionError(ex);}
                ByteArrayOutputStream manifest=n.equals("package.npm")?new ByteArrayOutputStream():null;
                long size=0; try(InputStream stream=zip.getInputStream(e)) { byte[] buf=new byte[16384]; int count; while((count=stream.read(buf))!=-1) { size+=count; payload+=count; if(size>MAX_FILE || payload>MAX_PACKAGE) throw bad("Expanded package exceeds size limit"); md.update(buf,0,count); if(manifest!=null) { if(size>16384) throw bad("package.npm exceeds size limit"); manifest.write(buf,0,count); } } }
                if(size==0 || size!=e.getSize()) throw bad("Empty or truncated package entry: "+n);
                if(manifest!=null) {
                    String text=new String(manifest.toByteArray(),StandardCharsets.US_ASCII); if(!Arrays.equals(text.getBytes(StandardCharsets.US_ASCII),manifest.toByteArray())) throw bad("package.npm is not ASCII");
                    String[] lines=text.trim().split("\\r?\\n"); if(lines.length<4 || !lines[0].equals("NBTPM-PACKAGE-1") || !lines[2].equals("firmware deferred") || !lines[3].equals("requires 0")) throw bad("Unsupported package.npm format");
                    String[] identity=lines[1].split(" +"); if(identity.length!=3 || !version(identity[1])) throw bad("Invalid package identity"); id=identity[0]; ver=identity[1]; kind=identity[2]; firmware=lines[2];
                    for(int i=4;i<lines.length;i++) { String[] row=lines[i].split(" +"); if(row.length!=3 || !HASH.matcher(row[0]).matches() || !row[1].matches("[1-9][0-9]{0,8}")) throw bad("Invalid package file record"); long bytes=Long.parseLong(row[1]); if(bytes>MAX_FILE || records.containsKey(row[2])) throw bad("Invalid or duplicate package file record"); records.put(row[2],new CatalogPackage.FileRecord(row[2],bytes,row[0])); }
                } else {
                    CatalogPackage.FileRecord declared=records.get(n); if(declared==null || declared.size!=size || !declared.sha256.equals(hex(md.digest()))) throw bad("Package file does not match package.npm: "+n);
                }
            }
        } catch(IllegalArgumentException e) { throw bad("Invalid package archive: "+e.getMessage()); }
        if(id==null || !ver.equals(release.version) || !namesEqual(records.keySet(),archive)) throw bad("Incomplete package archive");
        CatalogPackage.Kind classification;
        List<String> expected=new ArrayList<>();
        if(release.id.equals("aa")) {
            if(!id.equals("NbtAad") || !kind.equals("android-auto")) throw bad("aa release must contain the Android Auto package");
            classification=CatalogPackage.Kind.ANDROID_AUTO; expected.add("nbt-aad");
            if(records.containsKey("kombi-player"))expected.add("kombi-player");
        } else if(release.id.equals("aa-tile")) {
            if(!id.equals("aa-tile") || !kind.equals("program")) throw bad("aa-tile release must contain its deferred program package");
            classification=CatalogPackage.Kind.AA_TILE_PROGRAM; expected.add("aa-tile");
        } else {
            if(!id.matches("Npm[A-Za-z0-9]{1,37}") || id.startsWith("NpmManager") || !kind.equals("pluginapp")) throw bad("Release is not a supported PluginApp add-on");
            classification=CatalogPackage.Kind.PLUGIN_APP;
        }
        if(classification!=CatalogPackage.Kind.AA_TILE_PROGRAM) { expected.add("lib"+id+".so"); expected.add(id+".manifest"); expected.add(id+".xml"); expected.add(id+"_ALL_Texts.zip"); expected.add(id+"_ALL_Images.zip"); }
        if(!new HashSet<>(records.keySet()).equals(new HashSet<>(expected)) || records.size()!=expected.size()) throw bad("Package contains unexpected files");
        // Parse the central directory to reject Unix symlinks; java.util.zip hides external attributes.
        rejectSymlinks(archive);
        return new CatalogPackage(release,classification,id,ver,firmware,archive,new ArrayList<>(records.values()));
    }
    private static boolean namesEqual(Set<String> declared, File archive) throws IOException { try(ZipFile z=new ZipFile(archive)) { Set<String> actual=new HashSet<>(); Enumeration<? extends ZipEntry> es=z.entries(); while(es.hasMoreElements()) actual.add(es.nextElement().getName()); actual.remove("package.npm"); return actual.equals(declared); } }
    private static int u16(RandomAccessFile f) throws IOException { return f.readUnsignedByte() | f.readUnsignedByte()<<8; }
    private static long u32(RandomAccessFile f) throws IOException { return (long)u16(f) | (long)u16(f)<<16; }
    private static void rejectSymlinks(File zip) throws IOException {
        try(RandomAccessFile f=new RandomAccessFile(zip,"r")) {
            long len=f.length(), start=Math.max(0,len-65557); long eocd=-1;
            for(long p=len-22;p>=start;p--) { f.seek(p); if(u32(f)==0x06054b50L) { eocd=p; break; } }
            if(eocd<0) throw bad("Invalid ZIP directory"); f.seek(eocd+10); int entries=u16(f); if(entries==0xffff) throw bad("ZIP64 packages are not supported"); f.seek(eocd+16); long offset=u32(f); f.seek(offset);
            for(int i=0;i<entries;i++) { if(u32(f)!=0x02014b50L) throw bad("Invalid ZIP directory entry"); int madeBy=u16(f); f.seek(f.getFilePointer()+22); int name=u16(f), extra=u16(f), comment=u16(f); f.seek(f.getFilePointer()+4); long attrs=u32(f); if((madeBy>>>8)==3 && (((attrs>>>16)&0xf000)==0xa000)) throw bad("ZIP symlinks are not accepted"); f.seek(f.getFilePointer()+4+name+extra+comment); }
        }
    }
}
