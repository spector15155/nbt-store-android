package dev.nbt.workbench;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.Instant;
import java.util.Properties;

/** Bounded diagnostic snapshots persisted only in the phone's private app directory. */
final class WirelessEvidence {
    static final int MAX_SECTION=65536,MAX_EXPORT=2*1024*1024;
    private static final String[] KEYS={"phone.0","phone.1","phone.2","hu.entry","hu.omap"};
    private final Properties snapshots=new Properties();
    private final File file;
    private final String version;
    private String storage="private phone storage";
    WirelessEvidence(File directory,String version){
        this.version=version;file=new File(directory,"wireless-evidence.properties");
        try{
            if(file.exists()){
                if(file.length()>MAX_EXPORT)throw new IOException("Oversized saved report");
                Properties saved=new Properties();
                try(Reader in=new InputStreamReader(new FileInputStream(file),StandardCharsets.UTF_8)){saved.load(in);}
                for(String key:KEYS)if(saved.containsKey(key))snapshots.setProperty(key,clip(saved.getProperty(key),MAX_SECTION));
            }
        }catch(Exception e){storage="previous snapshots unavailable: "+e.getClass().getSimpleName();}
    }
    synchronized void add(String key,String redactedSnapshot){
        if(!java.util.Arrays.asList(KEYS).contains(key))throw new IllegalArgumentException("Unknown evidence slot");
        if(key.equals("phone.0"))for(int i=2;i>0;i--){String old=snapshots.getProperty("phone."+(i-1));if(old!=null)snapshots.setProperty("phone."+i,old);}
        snapshots.setProperty(key,clip(redactedSnapshot,MAX_SECTION));
        File temp=new File(file.getParentFile(),"wireless-evidence.tmp");
        try{
            try(Writer out=new OutputStreamWriter(new FileOutputStream(temp),StandardCharsets.UTF_8)){snapshots.store(out,"NBT wireless diagnostic snapshots");}
            try{Files.move(temp.toPath(),file.toPath(),StandardCopyOption.REPLACE_EXISTING,StandardCopyOption.ATOMIC_MOVE);}
            catch(AtomicMoveNotSupportedException e){Files.move(temp.toPath(),file.toPath(),StandardCopyOption.REPLACE_EXISTING);}
            storage="private phone storage";
        }catch(Exception e){storage="private save failed; export before closing: "+e.getClass().getSimpleName();}
    }
    synchronized boolean ready(){return !snapshots.isEmpty();}
    synchronized byte[] bytes(){
        StringBuilder text=new StringBuilder("NBTPM-WIRELESS-REPORT-1\nApp: "+version+"\nExported UTC: "+Instant.now()+"\nStorage: "+storage+
                "\nRead-only HU collection. No activation, configuration changes or package transfer.\nContains network addresses, routes, socket endpoints and redacted remote output.\nNo Wi-Fi passwords, private keys, packet capture or automatic sending.\nLatest three phone snapshots and latest two HU-node snapshots. Capture times and app versions can differ.\nA timeout is not proof of a firewall; no reachability or recovery guarantee.\n");
        for(String key:KEYS)text.append("\n===== ").append(key).append(" =====\n").append(snapshots.getProperty(key,"Not collected.\n"));
        byte[] bytes=text.toString().getBytes(StandardCharsets.UTF_8);
        if(bytes.length>MAX_EXPORT)throw new IllegalStateException("Wireless export exceeds limit");return bytes;
    }
    static String clip(String text,int limit){if(text==null)return "unavailable";return text.length()<=limit?text:text.substring(0,Math.max(0,limit-32))+"\n[output truncated]\n";}
}
