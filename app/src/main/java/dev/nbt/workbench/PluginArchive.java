package dev.nbt.workbench;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.zip.*;

/** ENET export of the four known plugin trees. No upload, native execution or source writes. */
final class PluginArchive {
    static final long MAX_FILE=128L*1024*1024, MAX_TOTAL=1024L*1024*1024;
    static final int MAX_ITEMS=8192, MAX_DIRECTORIES=1024, MAX_DEPTH=12;
    record Item(String path,int depth){}
    record Child(char type,String name){}
    private PluginArchive(){}

    static String write(SshClient ssh,long generation,OutputStream destination,String version,Consumer<String> progress)throws Exception{
        long deadline=System.nanoTime()+TimeUnit.MINUTES.toNanos(15);
        check(ssh,generation,deadline);
        SshClient.Result node=ssh.execute(BootstrapPreflight.NODE_PROBE,null,timeout(deadline,15000));
        if(node.exitCode()!=0)throw new IOException("Cannot identify the SSH node");
        boolean remote=QnxReadCommands.throughOmap(BootstrapPreflight.omapCommand(node.output()));
        String started=Instant.now().toString();
        List<String> records=new ArrayList<>();Deque<Item> queue=new ArrayDeque<>();
        for(String root:QnxReadCommands.PLUGIN_ROOTS)queue.add(new Item(root,0));
        long[] total={0};int files=0,skipped=0,directories=0,items=QnxReadCommands.PLUGIN_ROOTS.length;
        try(ZipOutputStream zip=new ZipOutputStream(new FilterOutputStream(destination){
            @Override public void close()throws IOException{flush();}
        },StandardCharsets.UTF_8)){
            zip.setLevel(1);
            while(!queue.isEmpty()){
                check(ssh,generation,deadline);Item item=queue.remove();
                progress.accept("Exporting plugins: "+files+" files, "+(total[0]/1024/1024)+" MiB read.\n"+item.path());
                if(++directories>MAX_DIRECTORIES)throw new IOException("Plugin directory limit reached");
                SshClient.Result listing=ssh.execute(QnxReadCommands.pluginCommand(remote,QnxReadCommands.PluginOp.LIST,item.path()),null,timeout(deadline,15000));
                check(ssh,generation,deadline);
                if(listing.exitCode()!=0){
                    String status=unavailable(listing);
                    if(!status.equals("absent") || item.depth()>0)skipped++;
                    records.add(record(item.path(),"directory",status,null));continue;
                }
                List<Child> children=children(listing.output());
                records.add(record(item.path(),"directory","listed",null));
                for(Child child:children){
                    check(ssh,generation,deadline);
                    if(++items>MAX_ITEMS)throw new IOException("Plugin item limit reached; export is incomplete");
                    if(child.type()=='X'){
                        skipped++;records.add(record(item.path(),"inventory_gap",child.name(),null));continue;
                    }
                    String path=item.path()+"/"+child.name();QnxReadCommands.pluginPath(path);
                    if(child.type()=='D'){
                        if(item.depth()>=MAX_DEPTH){skipped++;records.add(record(path,"directory","depth_limit",null));}
                        else queue.add(new Item(path,item.depth()+1));
                        continue;
                    }
                    if(child.type()!='F'){
                        skipped++;records.add(record(path,child.type()=='L'?"symlink":"special_file","not_followed",null));continue;
                    }
                    progress.accept("Reading plugin file: "+path+"\n"+files+" files saved; "+(total[0]/1024/1024)+" MiB read.");
                    SshClient.Result metadata=ssh.execute(QnxReadCommands.pluginCommand(remote,QnxReadCommands.PluginOp.METADATA,path),null,timeout(deadline,15000));
                    check(ssh,generation,deadline);
                    if(metadata.exitCode()!=0){skipped++;records.add(record(path,"file",unavailable(metadata),null));continue;}
                    ShellReportReader.Metadata before;
                    try{
                        before=ShellReportReader.metadata(metadata.output(),path,0,MAX_FILE);
                        if(before.uid()!=0 || (before.mode()&07002)!=0)throw new IOException("Unexpected owner/permissions");
                    }catch(IOException refused){skipped++;records.add(record(path,"file","metadata_refused",null));continue;}
                    if(before.size()>MAX_TOTAL-total[0])throw new IOException("Plugin export exceeds the 1 GiB total limit");
                    String entry="files"+path;
                    ZipEntry member=new ZipEntry(entry);member.setTime(0);zip.putNextEntry(member);
                    MessageDigest digest=MessageDigest.getInstance("SHA-256");long[] count={0};
                    SshClient.Result read=ssh.streamRead(QnxReadCommands.pluginCommand(remote,QnxReadCommands.PluginOp.FILE,path),new OutputStream(){
                        @Override public void write(int b)throws IOException{write(new byte[]{(byte)b},0,1);}
                        @Override public void write(byte[] b,int off,int length)throws IOException{
                            check(ssh,generation,deadline);
                            if(length>before.size()-count[0] || length>MAX_TOTAL-total[0])throw new IOException("Plugin stream exceeded declared bounds");
                            zip.write(b,off,length);digest.update(b,off,length);count[0]+=length;total[0]+=length;
                        }
                    },Math.max(1,before.size()),timeout(deadline,90000));
                    check(ssh,generation,deadline);
                    if(read.exitCode()!=0 || count[0]!=before.size())throw new IOException("Plugin read incomplete: "+path);
                    SshClient.Result after=ssh.execute(QnxReadCommands.pluginCommand(remote,QnxReadCommands.PluginOp.METADATA,path),null,timeout(deadline,15000));
                    check(ssh,generation,deadline);
                    if(after.exitCode()!=0 || !before.equals(ShellReportReader.metadata(after.output(),path,0,MAX_FILE)))
                        throw new IOException("Plugin metadata changed during export: "+path);
                    zip.closeEntry();files++;
                    records.add(record(path,"file","captured",",\"entry\":"+q(entry)+",\"size\":"+count[0]+",\"sha256\":"+q(hex(digest.digest()))+
                            ",\"uid\":"+before.uid()+",\"gid\":"+before.gid()+",\"mode\":"+before.mode()));
                }
            }
            check(ssh,generation,deadline);
            List<String> roots=new ArrayList<>();for(String root:QnxReadCommands.PLUGIN_ROOTS)roots.add(q(root));
            String review="{\"schema\":\"NBTPM-PLUGIN-EXPORT-1\",\"archive_complete\":true,\"all_files_captured\":"+(skipped==0)+
                    ",\"read_only_collection\":true,\"hu_writes_requested\":false,\"snapshot_atomic\":false,\"restore_supported\":false,\"external_dependencies_collected\":false,"+
                    "\"app_version\":"+q(version)+",\"started_at_utc\":"+q(started)+",\"route\":"+q(remote?"hu-omap via hu-jacinto":"hu-omap")+
                    ",\"metadata_precision\":\"ls_numeric_before_after_time_precision_limited\",\"roots\":["+String.join(",",roots)+"],\"copied_files\":"+files+
                    ",\"skipped_items\":"+skipped+",\"source_bytes_read\":"+total[0]+",\"records\":["+String.join(",",records)+"]}";
            byte[] report=review.getBytes(StandardCharsets.UTF_8);if(report.length>8*1024*1024)throw new IOException("Plugin report exceeds limit");
            ZipEntry reportEntry=new ZipEntry("review.json");reportEntry.setTime(0);zip.putNextEntry(reportEntry);zip.write(report);zip.closeEntry();zip.finish();zip.flush();
        }
        return "Plugin ZIP saved: "+files+" files, "+total[0]+" bytes; "+skipped+" skipped/unavailable items.\n"+
                (files==0?"No regular plugin files were captured; inspect review.json.":skipped==0?"All regular files found within the four export roots were captured.":"The export has gaps; see review.json.")+"\n"+
                "Plugin bytes are unmodified. Review before sharing. External dependencies are not followed. This is not an automatic restore package. No HU files or startup settings were changed.";
    }
    static List<Child> children(String text)throws IOException{
        if(text.length()>65536)throw new IOException("Plugin inventory exceeds limit");
        String[] lines=text.replace("\r\n","\n").split("\n",-1);int end=lines.length;
        if(end>0 && lines[end-1].isEmpty())end--;
        if(end<2 || !lines[0].equals("NBTPM-PLUGIN-DIR-1") || !lines[end-1].equals("END-NBTPM-PLUGIN-DIR") || end>515)
            throw new IOException("Unrecognized or truncated plugin inventory");
        Set<String> names=new HashSet<>();List<Child> out=new ArrayList<>();
        for(int i=1;i<end-1;i++){
            String line=lines[i];if(line.length()<3 || line.charAt(1)!='|' || "DFLOX".indexOf(line.charAt(0))<0)throw new IOException("Unexpected plugin inventory entry");
            char type=line.charAt(0);String name=line.substring(2);
            if(type=='X'){
                if(!name.matches("entry_limit|unsupported_name|name_limit"))throw new IOException("Unknown inventory gap");
            }else{
                try{QnxReadCommands.pluginPath(QnxReadCommands.PLUGIN_ROOTS[0]+"/"+name);}catch(IllegalArgumentException e){throw new IOException("Unsafe plugin inventory name",e);}
                if(name.indexOf('/')>=0 || !names.add(name))throw new IOException("Duplicate or nested plugin inventory name");
            }
            out.add(new Child(type,name));
        }
        return out;
    }
    private static String unavailable(SshClient.Result result){
        String status=result.output().trim();return status.matches("status=(absent|unsafe_symlink|unexpected_type|unavailable)")?status.substring(7):"unavailable";
    }
    private static String record(String path,String type,String status,String fields){return "{\"path\":"+q(path)+",\"type\":"+q(type)+",\"status\":"+q(status)+(fields==null?"":fields)+"}";}
    private static void check(SshClient ssh,long generation,long deadline)throws InterruptedIOException{
        if(Thread.currentThread().isInterrupted() || generation!=ssh.generation() || !ssh.isEthernetConnection())throw new InterruptedIOException("ENET SSH changed; plugin export stopped without retry");
        if(System.nanoTime()>=deadline)throw new InterruptedIOException("Plugin export deadline reached");
    }
    private static int timeout(long deadline,int max)throws IOException{
        long left=TimeUnit.NANOSECONDS.toMillis(deadline-System.nanoTime());if(left<1)throw new IOException("Plugin export deadline reached");return (int)Math.min(left,max);
    }
    private static String hex(byte[] bytes){StringBuilder s=new StringBuilder();for(byte b:bytes)s.append(String.format(Locale.ROOT,"%02x",b&255));return s.toString();}
    private static String q(String text){
        StringBuilder s=new StringBuilder("\"");for(char c:text.toCharArray()){
            if(c=='"' || c=='\\')s.append('\\').append(c);else if(c<32 || Character.isSurrogate(c))s.append(String.format(Locale.ROOT,"\\u%04x",(int)c));else s.append(c);
        }return s.append('"').toString();
    }
}
