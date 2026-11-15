package dev.nbt.workbench;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.charset.*;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.UnaryOperator;
import java.util.zip.*;

/** Fixed read-only startup evidence. Never executes a collected file or follows its references. */
final class StartupReviewArchive {
    static final int MAX_BINARY=16*1024*1024, MAX_TEXT=256*1024;
    static final long MAX_TOTAL=64L*1024*1024;
    private StartupReviewArchive(){}

    static String write(SshClient ssh,long generation,OutputStream destination,String version,
                        Consumer<String> progress,UnaryOperator<String> redact)throws Exception{
        long deadline=System.nanoTime()+TimeUnit.MINUTES.toNanos(3);
        check(ssh,generation,deadline);
        SshClient.Result identity=ssh.execute(BootstrapPreflight.NODE_PROBE,null,timeout(deadline,15000));
        if(identity.exitCode()!=0)throw new IOException("Cannot identify the SSH node");
        boolean remote=QnxReadCommands.throughOmap(BootstrapPreflight.omapCommand(identity.output()));
        String started=Instant.now().toString();
        List<String> records=new ArrayList<>();long total=0;int copied=0,unavailable=0;
        try(ZipOutputStream zip=new ZipOutputStream(new FilterOutputStream(destination){
            @Override public void close()throws IOException{flush();}
        },StandardCharsets.UTF_8)){
            zip.setLevel(1);
            for(int i=-1;i<QnxReadCommands.STARTUP_FACT_NAMES.length;i++){
                check(ssh,generation,deadline);
                String name=i<0?"entry_processes":QnxReadCommands.STARTUP_FACT_NAMES[i];
                progress.accept("Reading startup evidence: "+name+"...");
                String command=i<0?QnxReadCommands.entryStartupCommand():QnxReadCommands.command(remote,QnxReadCommands.Kind.STARTUP_FACTS,i);
                SshClient.Result fact=ssh.execute(command,null,timeout(deadline,15000));
                check(ssh,generation,deadline);
                String text="Exit: "+fact.exitCode()+"\n"+fact.output()+"\nSTDERR:\n"+fact.stderr();
                byte[] bytes=redact.apply(text).getBytes(StandardCharsets.UTF_8);
                if(bytes.length>MAX_TEXT)throw new IOException("Startup text exceeds limit");
                String entry="facts/"+name+".txt";put(zip,entry,bytes);total+=text.getBytes(StandardCharsets.UTF_8).length;
                String status=fact.exitCode()==0?"captured":"unavailable";
                if(fact.exitCode()!=0)unavailable++;
                records.add("{\"kind\":\"fact\",\"name\":"+q(name)+",\"status\":"+q(status)+",\"exit\":"+fact.exitCode()+",\"entry\":"+q(entry)+",\"export_sha256\":"+q(hash(bytes))+"}");
            }
            for(int i=0;i<QnxReadCommands.STARTUP_FILES.length;i++){
                check(ssh,generation,deadline);
                String path=QnxReadCommands.STARTUP_FILES[i];boolean binary=i<QnxReadCommands.STARTUP_BINARIES;
                progress.accept("Reading startup file "+(i+1)+" / "+QnxReadCommands.STARTUP_FILES.length+": "+path.substring(path.lastIndexOf('/')+1)+"...");
                SshClient.Result probe=ssh.execute(QnxReadCommands.command(remote,QnxReadCommands.Kind.STARTUP_METADATA,i),null,timeout(deadline,15000));
                if(probe.exitCode()!=0){
                    unavailable++;records.add(unavailable(path,probe.output().trim().matches("status=(absent|unsafe_symlink|unexpected_type|unavailable)")?probe.output().trim().substring(7):"metadata_unavailable",probe.exitCode()));continue;
                }
                ShellReportReader.Metadata before;
                try{
                    before=ShellReportReader.metadata(probe.output(),path,0,binary?MAX_BINARY:MAX_TEXT);
                    if(before.uid()!=0 || (before.mode()&07002)!=0)throw new IOException("Unexpected owner/permissions");
                }catch(IOException refused){unavailable++;records.add(unavailable(path,"metadata_refused",0));continue;}
                if(before.size()>MAX_TOTAL-total)throw new IOException("Startup archive total read limit reached");
                byte[] bytes=read(ssh,remote,i,before.size(),generation,deadline);
                total+=bytes.length;
                SshClient.Result after=ssh.execute(QnxReadCommands.command(remote,QnxReadCommands.Kind.STARTUP_METADATA,i),null,timeout(deadline,15000));
                check(ssh,generation,deadline);
                if(after.exitCode()!=0 || !before.equals(ShellReportReader.metadata(after.output(),path,0,binary?MAX_BINARY:MAX_TEXT)))
                    throw new IOException("Startup file metadata changed during export: "+path);
                String sourceHash=hash(bytes);
                if(binary){
                    if(bytes.length<52 || bytes[0]!=127 || bytes[1]!='E' || bytes[2]!='L' || bytes[3]!='F' || bytes[4]!=1 || bytes[5]!=1 || bytes[18]!=40 || bytes[19]!=0){
                        unavailable++;records.add(unavailable(path,"unexpected_elf",0));continue;
                    }
                }else{
                    String text;
                    try{text=StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString();}
                    catch(CharacterCodingException refused){unavailable++;records.add(unavailable(path,"unexpected_text_encoding",0));continue;}
                    if(text.indexOf('\0')>=0){unavailable++;records.add(unavailable(path,"unexpected_text_nul",0));continue;}
                    bytes=redact.apply(text).getBytes(StandardCharsets.UTF_8);
                    if(bytes.length>MAX_TEXT*2)throw new IOException("Redacted startup text exceeds limit");
                }
                String entry=String.format(Locale.ROOT,"files/%02d-",i)+path.substring(path.lastIndexOf('/')+1)+(binary?"":".txt");
                put(zip,entry,bytes);copied++;
                records.add("{\"kind\":\"file\",\"path\":"+q(path)+",\"status\":\"captured\",\"entry\":"+q(entry)+
                        ",\"source_size\":"+before.size()+",\"source_sha256\":"+q(sourceHash)+",\"export_size\":"+bytes.length+
                        ",\"export_sha256\":"+q(hash(bytes))+",\"text_redaction_applied\":"+!binary+"}");
            }
            check(ssh,generation,deadline);
            String manifest="{\"schema\":\"NBTPM-STARTUP-REVIEW-1\",\"archive_complete\":true,\"read_only_collection\":true,"+
                    "\"hu_writes_requested\":false,\"recovery_verified\":false,\"snapshot_atomic\":false,\"all_checks_available\":"+(unavailable==0)+
                    ",\"app_version\":"+q(version)+",\"started_at_utc\":"+q(started)+",\"route\":"+q(remote?"hu-omap via hu-jacinto":"hu-omap")+
                    ",\"source_bytes_read\":"+total+",\"copied_files\":"+copied+",\"unavailable_items\":"+unavailable+
                    ",\"metadata_precision\":\"ls_numeric_before_after_time_precision_limited\",\"records\":["+String.join(",",records)+"]}";
            put(zip,"review.json",manifest.getBytes(StandardCharsets.UTF_8));zip.finish();zip.flush();
        }
        return "Startup review ZIP saved: "+copied+" files; "+unavailable+" unavailable/refused checks recorded.\n"+
                "The archive contains process arguments, configuration and proprietary binaries. Review before sharing.\n"+
                "No HU files, mounts or startup settings were changed. Nothing was sent automatically. Automatic recovery remains unverified.";
    }
    private static byte[] read(SshClient ssh,boolean remote,int index,long expected,long generation,long deadline)throws Exception{
        ByteArrayOutputStream buffer=new ByteArrayOutputStream((int)expected);
        OutputStream bounded=new OutputStream(){
            @Override public void write(int b)throws IOException{write(new byte[]{(byte)b},0,1);}
            @Override public void write(byte[] b,int off,int count)throws IOException{
                check(ssh,generation,deadline);
                if(count>expected-buffer.size())throw new IOException("Startup stream exceeded declared size");
                buffer.write(b,off,count);
            }
        };
        // streamRead requires a positive bound even for a declared empty file. The sink still refuses every byte.
        SshClient.Result result=ssh.streamRead(QnxReadCommands.command(remote,QnxReadCommands.Kind.STARTUP_FILE,index),bounded,Math.max(1,expected),timeout(deadline,30000));
        if(result.exitCode()!=0 || buffer.size()!=expected)throw new IOException("Startup file read incomplete (exit "+result.exitCode()+")");
        return buffer.toByteArray();
    }
    private static void put(ZipOutputStream zip,String name,byte[] bytes)throws IOException{
        ZipEntry entry=new ZipEntry(name);entry.setTime(0);zip.putNextEntry(entry);zip.write(bytes);zip.closeEntry();
    }
    private static String unavailable(String path,String status,int code){return "{\"kind\":\"file\",\"path\":"+q(path)+",\"status\":"+q(status)+",\"exit\":"+code+"}";}
    private static void check(SshClient ssh,long generation,long deadline)throws InterruptedIOException{
        if(Thread.currentThread().isInterrupted() || ssh.generation()!=generation || !ssh.isEthernetConnection())throw new InterruptedIOException("ENET SSH changed; startup export stopped without retry");
        if(System.nanoTime()>=deadline)throw new InterruptedIOException("Startup export deadline reached");
    }
    private static int timeout(long deadline,int maximum)throws IOException{
        long left=TimeUnit.NANOSECONDS.toMillis(deadline-System.nanoTime());if(left<1)throw new IOException("Startup export deadline reached");return (int)Math.min(left,maximum);
    }
    private static String hash(byte[] bytes)throws Exception{
        StringBuilder value=new StringBuilder();for(byte b:MessageDigest.getInstance("SHA-256").digest(bytes))value.append(String.format(Locale.ROOT,"%02x",b&255));return value.toString();
    }
    private static String q(String text){
        StringBuilder value=new StringBuilder("\"");
        for(char c:text.toCharArray()){
            if(c=='"' || c=='\\')value.append('\\').append(c);
            else if(c<32 || Character.isSurrogate(c))value.append(String.format(Locale.ROOT,"\\u%04x",(int)c));
            else value.append(c);
        }
        return value.append('"').toString();
    }
}
