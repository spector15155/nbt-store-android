package dev.nbt.workbench;

import org.json.JSONArray;
import org.json.JSONObject;
import java.util.*;

/** Parsed nbtpkg manifest.json. Signature is ignored; install plan is checked for supported destinations. */
final class NbtpkgManifest {
    static final class Content { final String path, sha256; final long size; Content(String path,long size,String sha256){this.path=path;this.size=size;this.sha256=sha256;} }
    static final class FileEntry { final String src, dest, mode; final boolean folder; FileEntry(String src,String dest,String mode,boolean folder){this.src=src;this.dest=dest;this.mode=mode;this.folder=folder;} }
    static final class Link { final String path, target; Link(String path,String target){this.path=path;this.target=target;} }
    static final class SerialService { final String name, program; SerialService(String name,String program){this.name=name;this.program=program;} }
    static final class Placement { final String archivePath, dest, mode; Placement(String archivePath,String dest,String mode){this.archivePath=archivePath;this.dest=dest;this.mode=mode;} }

    final int manifestVersion;
    final String id, name, version, reboot;
    final List<Content> contents;
    final List<FileEntry> files;
    final List<Link> links;
    final List<SerialService> serialServices;
    final List<String> logs;
    final List<Placement> placements;
    final List<String> riskFlags;
    final boolean laterFormat;

    private NbtpkgManifest(int manifestVersion,String id,String name,String version,String reboot,
                           List<Content> contents,List<FileEntry> files,List<Link> links,
                           List<SerialService> serialServices,List<String> logs,List<Placement> placements,
                           List<String> riskFlags,boolean laterFormat){
        this.manifestVersion=manifestVersion;this.id=id;this.name=name;this.version=version;this.reboot=reboot;
        this.contents=Collections.unmodifiableList(contents);this.files=Collections.unmodifiableList(files);
        this.links=Collections.unmodifiableList(links);this.serialServices=Collections.unmodifiableList(serialServices);
        this.logs=Collections.unmodifiableList(logs);this.placements=Collections.unmodifiableList(placements);
        this.riskFlags=Collections.unmodifiableList(riskFlags);this.laterFormat=laterFormat;
    }

    static NbtpkgManifest parse(byte[] utf8) throws NbtpkgFormatException {
        try{
            if(utf8.length==0 || utf8.length>1<<20) throw bad("bad-manifest","manifest.json size refused");
            if(utf8.length>=3 && (utf8[0]&0xff)==0xef && (utf8[1]&0xff)==0xbb && (utf8[2]&0xff)==0xbf) throw bad("bad-manifest","manifest.json has a byte-order mark");
            String text=new String(utf8,java.nio.charset.StandardCharsets.UTF_8);
            JSONObject root=new JSONObject(text);
            if(root.getInt("manifestVersion")!=1) throw bad("unsupported-manifest","manifestVersion");
            String id=requireId(root.getString("id"));
            String name=root.getString("name");
            String version=requireVersion(root.getString("version"));
            if(name.isEmpty() || name.length()>80) throw bad("bad-manifest","name");
            boolean later=false;
            JSONObject install=root.optJSONObject("install");
            if(install==null) install=new JSONObject();
            if(install.has("hooks") && install.getJSONObject("hooks").length()>0) throw bad("runs-scripts","hooks are refused");
            String reboot=install.optString("reboot","none");
            if(!reboot.equals("none") && !reboot.equals("hmi-restart") && !reboot.equals("required")) { later=true; reboot="none"; }
            List<Content> contents=new ArrayList<>();
            Set<String> contentPaths=new LinkedHashSet<>();
            JSONArray contentRows=root.getJSONArray("contents");
            for(int i=0;i<contentRows.length();i++){
                JSONObject row=contentRows.getJSONObject(i);
                String path=row.getString("path");
                long size=row.getLong("size");
                String sha=row.getString("sha256").toLowerCase(Locale.ROOT);
                if(path.equals("manifest.json") || path.equals("manifest.sig")) throw bad("bad-manifest","contents lists "+path);
                if(!safeArchivePath(path) || !contentPaths.add(path) || size<1 || size>32L*1024*1024 || !sha.matches("[0-9a-f]{64}"))
                    throw bad("bad-manifest","contents entry");
                contents.add(new Content(path,size,sha));
            }
            if(contents.isEmpty() || contents.size()>256) throw bad("bad-manifest","contents count");
            List<FileEntry> files=new ArrayList<>();
            List<Placement> placements=new ArrayList<>();
            Set<String> placed=new LinkedHashSet<>();
            JSONArray fileRows=install.optJSONArray("files");
            if(fileRows==null) fileRows=new JSONArray();
            for(int i=0;i<fileRows.length();i++){
                JSONObject row=fileRows.getJSONObject(i);
                String src=row.getString("src"), dest=row.getString("dest"), mode=row.optString("mode","0644");
                if(row.has("replaces") && row.getJSONArray("replaces").length()>0) throw bad("modifies-system","replaces is refused");
                if(row.optBoolean("config",false)) throw bad("unsupported-manifest","config file entries");
                boolean folder=src.endsWith("/");
                if(folder!=dest.endsWith("/")) throw bad("bad-manifest","folder/file mapping");
                if(!mode.matches("0[0-7]{3}")) throw bad("bad-manifest","mode");
                if(folder){
                    if(!src.matches("[A-Za-z0-9][A-Za-z0-9._/-]{0,250}/")) throw bad("bad-manifest","folder src");
                    List<String> under=new ArrayList<>();
                    for(Content c:contents) if(c.path.startsWith(src)) under.add(c.path);
                    if(under.isEmpty()) throw bad("bad-manifest","empty folder "+src);
                    if(!ownDest(dest)) throw bad("modifies-system","destination "+dest);
                    for(String path:under){
                        String target=dest+path.substring(src.length());
                        if(!placed.add(target)) throw bad("bad-manifest","duplicate dest");
                        placements.add(new Placement(path,target,mode));
                    }
                } else {
                    if(!contentPaths.contains(src)) throw bad("bad-manifest","missing src "+src);
                    if(!ownDest(dest)) throw bad("modifies-system","destination "+dest);
                    if(!placed.add(dest)) throw bad("bad-manifest","duplicate dest");
                    placements.add(new Placement(src,dest,mode));
                }
                files.add(new FileEntry(src,dest,mode,folder));
            }
            List<Link> links=new ArrayList<>();
            JSONArray linkRows=install.optJSONArray("links");
            if(linkRows==null) linkRows=new JSONArray();
            for(int i=0;i<linkRows.length();i++){
                JSONObject row=linkRows.getJSONObject(i);
                String path=row.getString("path"), target=row.getString("target");
                if(!ownDest(path) || target.isEmpty() || target.length()>255) throw bad("modifies-system","link");
                if(!placed.add(path)) throw bad("bad-manifest","duplicate link dest");
                links.add(new Link(path,target));
            }
            if(placements.isEmpty() && links.isEmpty()) throw bad("bad-manifest","empty install plan");
            List<SerialService> services=new ArrayList<>();
            JSONArray serviceRows=install.optJSONArray("serialServices");
            if(serviceRows==null) serviceRows=new JSONArray();
            for(int i=0;i<serviceRows.length();i++){
                JSONObject row=serviceRows.getJSONObject(i);
                String serviceName=row.getString("name"), program=row.getString("program");
                if(!serviceName.matches("[A-Za-z0-9_][A-Za-z0-9_-]{0,31}") || !program.matches("[A-Za-z0-9._+-]{1,64}"))
                    throw bad("bad-manifest","serialServices");
                services.add(new SerialService(serviceName,program));
            }
            List<String> logs=new ArrayList<>();
            JSONArray logRows=root.optJSONArray("logs");
            if(logRows!=null) for(int i=0;i<logRows.length();i++){
                JSONObject row=logRows.getJSONObject(i);
                String path=row.getString("path");
                if(path.startsWith("/dev/shmem/") && path.length()<=120) logs.add(path);
            }
            // settings/requires are recorded by nbtapps; this adapter ignores them and does not edit settings.
            List<String> flags=new ArrayList<>();
            if(!reboot.equals("none")) flags.add("needs-reboot");
            if(later) flags.add("later-format");
            return new NbtpkgManifest(1,id,name,version,reboot,contents,files,links,services,logs,placements,flags,later);
        }catch(NbtpkgFormatException e){throw e;}
        catch(Exception e){throw new NbtpkgFormatException("bad-manifest",e.getMessage()==null?"invalid JSON":e.getMessage());}
    }

    private static NbtpkgFormatException bad(String code,String message){return new NbtpkgFormatException(code,message);}
    private static String requireId(String id) throws NbtpkgFormatException {
        if(id==null || !id.matches("[a-z0-9][a-z0-9._-]{0,62}") || id.length()>64) throw bad("bad-manifest","id");
        return id;
    }
    private static String requireVersion(String version) throws NbtpkgFormatException {
        if(version==null || !version.matches("[0-9A-Za-z][0-9A-Za-z._-]{0,39}")) throw bad("bad-manifest","version");
        return version;
    }
    static boolean safeArchivePath(String path){
        if(path==null || path.isEmpty() || path.length()>255 || path.startsWith("/") || path.contains("//") || path.contains("\\") || path.contains("\0")) return false;
        String[] parts=path.split("/",-1);
        for(String part:parts){
            if(part.isEmpty() || part.equals(".") || part.equals("..")) return false;
            if(!part.matches("[A-Za-z0-9][A-Za-z0-9._+-]{0,79}")) return false;
        }
        return true;
    }
    static boolean ownDest(String dest){
        String[] roots={"${app}/","${data}/","${plugins}/","${var_plugins}/"};
        for(String root:roots){
            if(!dest.startsWith(root)) continue;
            String rest=dest.substring(root.length());
            if(rest.isEmpty()) return false;
            if(rest.endsWith("/")) rest=rest.substring(0,rest.length()-1);
            return safeArchivePath(rest);
        }
        return false;
    }

    String needsRebootNote(){
        if(reboot.equals("none")) return "No HMI restart is required by this package.";
        if(reboot.equals("hmi-restart")) return "After a successful commit, restart HMI manually. This agent does not restart HMI.";
        return "After a successful commit, a full reboot may be required. This agent does not reboot the HU.";
    }
}
