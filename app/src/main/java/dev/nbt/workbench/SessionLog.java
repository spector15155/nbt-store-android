package dev.nbt.workbench;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;

/** Bounded, redacted application history. Optional private-phone persistence; never writes to HU. */
final class SessionLog {
    static final int MAX_CHARS=256*1024,MAX_ENTRY=16*1024,MAX_EXPORT=1024*1024;
    private static SessionLog shared;
    private final ArrayDeque<String> entries=new ArrayDeque<>();
    private final Set<String> secrets=new HashSet<>();
    private int characters;private long dropped;private String version="unknown";
    private final File destination;
    private final ScheduledExecutorService writer;
    private static final long FILE_LIMIT=8L*1024*1024;
    private volatile boolean archiveFailed;
    private boolean newProcess=true;
    private String persistence="memory only";
    SessionLog(){destination=null;writer=null;}
    private SessionLog(File directory){
        destination=new File(directory,"session.log");
        writer=Executors.newSingleThreadScheduledExecutor(r->{Thread thread=new Thread(r,"session-log-writer");thread.setDaemon(true);return thread;});
        try{
            if(destination.isFile()){
                try(RandomAccessFile saved=new RandomAccessFile(destination,"r")){
                    int size=(int)Math.min(saved.length(),MAX_CHARS/2);
                    saved.seek(saved.length()-size);
                    byte[] data=new byte[size];
                    saved.readFully(data);
                    String previous=new String(data,StandardCharsets.UTF_8);
                    if(saved.length()>size)previous=previous.substring(previous.indexOf('\n')+1);
                    entries.add("--- Previous process history ---\n"+sanitize(previous)+"\n--- Current process ---\n");
                    characters=entries.peek().length();
                }
            }
            persistence="private phone storage (best effort)";
        }catch(Exception e){persistence="previous log could not be read";}
    }
    static synchronized SessionLog open(File directory,String version){
        if(shared==null)shared=new SessionLog(directory);
        shared.version=version;shared.record("LIFECYCLE","Activity created","App "+version);return shared;
    }
    synchronized void hideSecret(String value){if(value!=null && !value.isEmpty())secrets.add(value);}
    synchronized void record(String category,String label,String detail){
        String entry=Instant.now()+" "+sanitize("["+category+"] "+label+"\n"+(detail==null?"":detail))+"\n";
        if(writer!=null){
            String complete=(newProcess?"\n--- App "+version+" started ---\n":"")+entry;
            newProcess=false;
            writer.execute(()->append(complete));
        }
        if(entry.length()>MAX_ENTRY){
            String marker="\n[entry truncated: middle omitted; beginning and end retained]\n";
            int head=(MAX_ENTRY-marker.length())/2,tail=MAX_ENTRY-marker.length()-head;
            entry=entry.substring(0,head)+marker+entry.substring(entry.length()-tail);
        }
        entries.add(entry);characters+=entry.length();
        while(characters>MAX_CHARS && !entries.isEmpty()){characters-=entries.removeFirst().length();dropped++;}
    }
    void elapsed(String stage,long startNanos){
        record("TIMING",stage,TimeUnit.NANOSECONDS.toMillis(System.nanoTime()-startNanos)+" ms");
    }
    synchronized String snapshot(){
        return "NBT Store Installer session log\nApp: "+version+"\nExported UTC: "+Instant.now()+"\nStorage: "+persistence+"\nOlder entries discarded: "+dropped+"\nAddresses and redacted remote output may be present. No automatic sending.\n\n"+String.join("\n",entries);
    }
    synchronized byte[] bytes(){return snapshot().getBytes(StandardCharsets.UTF_8);}
    synchronized String redact(String value){return sanitize(value);}
    private String sanitize(String value){
        String text=value.replaceAll("\\x1B\\[[0-9;]*[A-Za-z]","");
        List<String> values=new ArrayList<>(secrets);values.sort((a,b)->Integer.compare(b.length(),a.length()));
        for(String secret:values)text=text.replace(secret,"\u0000");
        text=text.replace("\u0000","[REDACTED]");
        text=text.replaceAll("(?s)-----BEGIN [A-Z ]*PRIVATE KEY-----.*?(?:-----END [A-Z ]*PRIVATE KEY-----|\\z)","[PRIVATE KEY REDACTED]");
        text=text.replaceAll("(?im)\\b(password|passwd|passphrase|psk|secret|authorization|bearer|cookie|set-cookie|token)\\s*[:=][^\\r\\n]*","$1=[REDACTED]");
        text=text.replaceAll("(?im)^.*\\b(?:ssid|bssid|nwkey|wepkey|wpa[_-]?psk)\\b[^\\r\\n]*$","[Wi-Fi identifier/key fields omitted]");
        text=text.replaceAll("(?im)\\b(MAC|BMWMAC)\\s*[:=]\\s*[0-9a-f]{12}\\b","$1=[MAC REDACTED]");
        text=text.replaceAll("(?i)\\b(?:[0-9a-f]{2}[:-]){5}[0-9a-f]{2}\\b","[MAC REDACTED]");
        text=text.replaceAll("(?i)\\b[A-HJ-NPR-Z0-9]{17}\\b","[VIN REDACTED]");
        return text.replaceAll("[\\p{Cntrl}&&[^\\n\\r\\t]]","?");
    }
    private File previousFile(){
        return new File(destination.getParentFile(),"session.previous.log");
    }

    private void append(String entry){
        byte[] data=entry.getBytes(StandardCharsets.UTF_8);
        try{
            if(destination.length()>0 && destination.length()+data.length>FILE_LIMIT){
                java.nio.file.Files.move(destination.toPath(),previousFile().toPath(),
                        java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            }
            try(FileOutputStream file=new FileOutputStream(destination,true)){
                file.write(data);
            }
        }catch(IOException failure){
            archiveFailed=true;
            synchronized(this){persistence="Archive incomplete. Recent entries are in memory.";}
        }
    }

    // Queue the export after pending writes so the last failure is included.
    void exportTo(OutputStream output)throws IOException{exportTo(output,"",0);}
    private static boolean matches(String entry,int filter){
        String lower=entry.toLowerCase(Locale.ROOT);
        return switch(filter){
            case 2 -> lower.contains("bluetooth")||lower.contains("[nbtpkg]")||lower.contains("rfcomm");
            case 3 -> lower.contains("enet")||lower.contains("ssh")||lower.contains("ethernet");
            case 4 -> lower.contains("install")||lower.contains("transfer")||lower.contains("nbtpkg")||lower.contains("rollback");
            case 5 -> lower.contains("[error]")||lower.contains("failed")||lower.contains("exception")||lower.contains("[agent log]");
            default -> true;
        };
    }
    private static final java.util.regex.Pattern ENTRY=java.util.regex.Pattern.compile("^\\d{4}-\\d{2}-\\d{2}T[^ ]+ \\[");
    private void filtered(OutputStream out,int filter,File... files)throws IOException{
        int starts=0;
        if(filter==1)for(File file:files)if(file.isFile())try(BufferedReader in=java.nio.file.Files.newBufferedReader(file.toPath())){
            for(String line;(line=in.readLine())!=null;)if(line.startsWith("--- App ")&&line.endsWith(" started ---"))starts++;
        }
        StringBuilder entry=new StringBuilder();
        for(File file:files)if(file.isFile())try(BufferedReader in=java.nio.file.Files.newBufferedReader(file.toPath())){
            for(String line;(line=in.readLine())!=null;){
                boolean boundary=line.startsWith("--- App ")&&line.endsWith(" started ---");
                if(filter==1 && starts>0){if(boundary)starts--;if(starts>0)continue;entry.setLength(0);}
                if(boundary||ENTRY.matcher(line).find()){
                    if(matches(entry.toString(),filter))out.write(entry.toString().getBytes(StandardCharsets.UTF_8));
                    entry.setLength(0);
                }
                entry.append(line).append('\n');
            }
        }
        if(matches(entry.toString(),filter))out.write(entry.toString().getBytes(StandardCharsets.UTF_8));
    }
    void exportTo(OutputStream output,String summary,int filter)throws IOException{
        output.write((redact(summary)+"\n").getBytes(StandardCharsets.UTF_8));
        if(writer==null){output.write(bytes());return;}
        Future<Void> export=writer.submit(()->{
            File previous=previousFile();
            String header="NBT Store session log\nExported UTC: "+Instant.now()+
                    "\nRetention: two 8 MiB files. Older records may have expired.\n";
            output.write(header.getBytes(StandardCharsets.UTF_8));
            if(filter!=0)filtered(output,filter,previous,destination);
            else {
            if(previous.isFile())java.nio.file.Files.copy(previous.toPath(),output);
            if(destination.isFile())java.nio.file.Files.copy(destination.toPath(),output);
            }
            if(archiveFailed || !destination.isFile()){
                output.write("\nArchive incomplete. Recent events follow.\n".getBytes(StandardCharsets.UTF_8));
                output.write(bytes());
            }
            return null;
        });
        try{export.get();}
        catch(InterruptedException interrupted){
            Thread.currentThread().interrupt();
            throw new IOException("Log export interrupted",interrupted);
        }catch(ExecutionException failure){
            throw new IOException("Could not save the session log",failure.getCause());
        }
    }
}
