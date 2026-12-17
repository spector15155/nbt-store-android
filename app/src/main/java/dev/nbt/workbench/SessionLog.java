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
    private ScheduledFuture<?> pending;
    private String persistence="memory only";
    SessionLog(){destination=null;writer=null;}
    private SessionLog(File directory){
        destination=new File(directory,"session.log");
        writer=Executors.newSingleThreadScheduledExecutor(r->{Thread thread=new Thread(r,"session-log-writer");thread.setDaemon(true);return thread;});
        try{
            if(destination.isFile() && destination.length()<=MAX_EXPORT){
                byte[] data=java.nio.file.Files.readAllBytes(destination.toPath());
                String previous=sanitize(new String(data,StandardCharsets.UTF_8));
                if(previous.length()>MAX_CHARS/2)previous="[previous history shortened]\n"+previous.substring(previous.length()-MAX_CHARS/2);
                entries.add("--- Previous process history ---\n"+previous+"\n--- Current process ---\n");characters=entries.peek().length();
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
        if(entry.length()>MAX_ENTRY){
            String marker="\n[entry truncated: middle omitted; beginning and end retained]\n";
            int head=(MAX_ENTRY-marker.length())/2,tail=MAX_ENTRY-marker.length()-head;
            entry=entry.substring(0,head)+marker+entry.substring(entry.length()-tail);
        }
        entries.add(entry);characters+=entry.length();
        while(characters>MAX_CHARS && !entries.isEmpty()){characters-=entries.removeFirst().length();dropped++;}
        if(writer!=null && pending==null)pending=writer.schedule(this::persist,200,TimeUnit.MILLISECONDS);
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
    private void persist(){
        String text;synchronized(this){pending=null;text=snapshot();}
        File temporary=new File(destination.getParentFile(),"session.log.tmp");
        try{
            byte[] data=text.getBytes(StandardCharsets.UTF_8);if(data.length>MAX_EXPORT)throw new IOException("Log exceeds persistence limit");
            try(FileOutputStream output=new FileOutputStream(temporary)){output.write(data);output.getFD().sync();}
            try{java.nio.file.Files.move(temporary.toPath(),destination.toPath(),java.nio.file.StandardCopyOption.REPLACE_EXISTING,java.nio.file.StandardCopyOption.ATOMIC_MOVE);}
            catch(java.nio.file.AtomicMoveNotSupportedException e){java.nio.file.Files.move(temporary.toPath(),destination.toPath(),java.nio.file.StandardCopyOption.REPLACE_EXISTING);}
            synchronized(this){persistence="private phone storage (best effort)";}
        }catch(Exception e){synchronized(this){persistence="private save failed; export in-memory log before closing";}}
    }
}
