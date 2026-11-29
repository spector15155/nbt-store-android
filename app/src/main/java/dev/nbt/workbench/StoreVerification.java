package dev.nbt.workbench;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** A bounded, read-only snapshot. Never executes an installed manager binary or approves startup. */
final class StoreVerification {
    record Result(String summary,String report,boolean filesConfirmed,String kitState,boolean recoveryClear,Map<String,String> history,String kitDigest) {
        Result(String summary,String report,boolean filesConfirmed,String kitState,boolean recoveryClear,Map<String,String> history){
            this(summary,report,filesConfirmed,kitState,recoveryClear,history,"");
        }
        Result(String summary,String report){this(summary,report,false);}
        Result(String summary,String report,boolean confirmed){this(summary,report,confirmed,confirmed?"CURRENT":"UNAVAILABLE",false,Map.of());}
        boolean baselineIntact(){return kitState.equals("BASELINE");}
    }
    private static final Pattern PROCESS=Pattern.compile("^\\s*([1-9][0-9]{0,9})\\s+(?:\\S*/)?HmiMain3D\\s*$");
    private StoreVerification() {}

    static Result collect(SshClient ssh, ManagerBundle.ImportedBundle kit, String version,
                          Consumer<String> progress) throws Exception {
        return collect(ssh,kit,version,progress,false);
    }
    static Result collect(SshClient ssh, ManagerBundle.ImportedBundle kit, String version,
                          Consumer<String> progress,boolean includeFirmware) throws Exception {
        ManagerBundle.revalidate(kit);
        long generation=ssh.generation();
        long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(180);
        String started=Instant.now().toString();
        StringBuilder detail=new StringBuilder("NBT Store check / NBTPM-STORE-CHECK-1\nApp: "+version+
                "\nStarted UTC: "+started+"\nKit manifest SHA-256: "+kit.digest()+
                "\nRead-only collection: true\nNative initialization verified: false\nRecovery verified: false\n"+
                "Snapshot only; file and process observations are not atomic.\n");
        progress.accept("Checking the installed store files (read-only)...");
        SshClient.Result node=ssh.execute(BootstrapPreflight.NODE_PROBE,null,timeout(deadline));
        if(node.exitCode()!=0)throw new IOException("Could not identify the SSH node");
        boolean remote=QnxReadCommands.throughOmap(BootstrapPreflight.omapCommand(node.output()));
        detail.append("Route: ").append(remote?"hu-omap via hu-jacinto":"hu-omap").append('\n');
        List<String> issues=new ArrayList<>();
        int pluginMatches=0,helperMatches=0,readFiles=0;
        int[] predecessorMatches=new int[StoreBaseline.PREDECESSORS.size()];
        SshClient.Result installation=read(ssh,remote,QnxReadCommands.Kind.INSTALLATION,generation,deadline,detail,issues);
        String pluginLock=installationLock(installation);
        for(int i=0;i<QnxReadCommands.INSTALLED_NAMES.length;i++){
            check(ssh,generation);
            String name=QnxReadCommands.INSTALLED_NAMES[i];
            File local=null;
            for(File file:kit.files())if(file.getName().equals(name))local=file;
            if(local==null)throw new IOException("Selected kit is missing "+name);
            long expectedSize=local.length();
            if(expectedSize<1 || expectedSize>64L*1024*1024)throw new IOException("Invalid kit file size: "+name);
            String expected;
            try(InputStream input=Files.newInputStream(local.toPath())){expected=hash(input);}
            progress.accept("Verifying installed file "+(i+1)+" / "+QnxReadCommands.INSTALLED_NAMES.length+": "+name);
            MessageDigest digest=MessageDigest.getInstance("SHA-256");
            boolean manifestFile=i==1;
            java.io.ByteArrayOutputStream manifestBytes=new java.io.ByteArrayOutputStream();
            long[] received={0};
            String state;
            try{
                SshClient.Result read=ssh.streamRead(QnxReadCommands.command(remote,QnxReadCommands.Kind.INSTALLED_FILE,i),new OutputStream(){
                    @Override public void write(int value)throws IOException{if(manifestFile){if(manifestBytes.size()>=4096)throw new IOException("Store manifest exceeds limit");manifestBytes.write(value);}else digest.update((byte)value);received[0]++;}
                    @Override public void write(byte[] bytes,int offset,int count)throws IOException{if(manifestFile){if(manifestBytes.size()+count>4096)throw new IOException("Store manifest exceeds limit");manifestBytes.write(bytes,offset,count);}else digest.update(bytes,offset,count);received[0]+=count;}
                },2L*1024*1024+1,timeout(deadline));
                long comparedSize=received[0];
                if(manifestFile){byte[] canonical=StoreManifest.canonical(manifestBytes.toByteArray());digest.update(canonical);comparedSize=canonical.length;}
                String actual=hex(digest.digest());
                boolean baseline=false;
                if(read.exitCode()==0){
                    readFiles++;
                    for(int index=0;index<predecessorMatches.length;index++){
                        if(actual.equals(StoreBaseline.PREDECESSORS.get(index).get(name))){
                            predecessorMatches[index]++;
                            baseline=true;
                        }
                    }
                }
                state=read.exitCode()!=0?"unavailable (exit "+read.exitCode()+")":
                        comparedSize==expectedSize && actual.equals(expected)?"match":baseline?"approved baseline":"different";
                detail.append('\n').append(QnxReadCommands.installedPath(i)).append('\n')
                        .append("Expected SHA-256: ").append(expected).append('\n')
                        .append("Observed SHA-256: ").append(read.exitCode()==0?actual:"unavailable").append('\n')
                        .append("Bytes read: ").append(received[0]).append("; result: ").append(state).append('\n');
                if("match".equals(state)){if(i<5)pluginMatches++;else helperMatches++;}
                else issues.add(name+": "+state);
            }catch(Exception failure){
                check(ssh,generation);
                // A timeout or oversized file is not evidence of a missing plugin. Preserve the partial report.
                issues.add(name+": unreadable or check limit reached");
                detail.append('\n').append(name).append(": check failed: ").append(failure.getClass().getSimpleName()).append('\n');
            }
        }
        int baselineMatches=0;
        String baselineDigest="";
        for(int index=0;index<predecessorMatches.length;index++){
            baselineMatches=Math.max(baselineMatches,predecessorMatches[index]);
            if(predecessorMatches[index]==9)baselineDigest=StoreBaseline.PREDECESSORS.get(index).get("bootstrap.npm");
        }
        progress.accept("Checking HMI, startup markers and manager logs (read-only)...");
        read(ssh,remote,QnxReadCommands.Kind.PATH_LAYOUT,generation,deadline,detail,issues);
        SshClient.Result before=read(ssh,remote,QnxReadCommands.Kind.HMI_PROCESS,generation,deadline,detail,issues);
        read(ssh,remote,QnxReadCommands.Kind.HMI_MEMORY,generation,deadline,detail,issues);
        SshClient.Result after=read(ssh,remote,QnxReadCommands.Kind.HMI_PROCESS,generation,deadline,detail,issues);
        TreeSet<String> beforePids=processes(before),afterPids=processes(after);
        boolean stable=!beforePids.isEmpty() && beforePids.equals(afterPids);
        SshClient.Result stateRead=read(ssh,remote,QnxReadCommands.Kind.STATES,generation,deadline,detail,issues);
        Map<String,String> states=Map.of();
        try{if(stateRead.exitCode()!=0)throw new IOException();states=states(stateRead.output());}
        catch(IOException invalid){issues.add("Startup markers unavailable or incomplete");}
        List<String> unknownMarkers=new ArrayList<>();
        for(Map.Entry<String,String> entry:states.entrySet())
            if(!entry.getValue().matches("present|absent"))unknownMarkers.add(entry.getKey()+"="+entry.getValue());
        if(!unknownMarkers.isEmpty())issues.add("Unreadable markers: "+String.join(", ",unknownMarkers));
        Map<String,String> history=Map.of();
        SshClient.Result historyRead=read(ssh,remote,QnxReadCommands.Kind.STORE_HISTORY,generation,deadline,detail,issues);
        try{if(historyRead.exitCode()!=0)throw new IOException();history=StoreHistory.parse(historyRead.output());}catch(IOException missing){issues.add("Store-specific history unavailable or incomplete");}
        read(ssh,remote,QnxReadCommands.Kind.LOGS,generation,deadline,detail,issues);
        read(ssh,remote,QnxReadCommands.Kind.STATUS,generation,deadline,detail,issues);
        String firmwareState="Not requested";
        if(includeFirmware){
            File plugin=null;
            for(File file:kit.files())if(file.getName().equals("libNpmManager.so"))plugin=file;
            detail.append("\n--- FIRMWARE COMPARISON ---\n");
            try{
                String comparison=HmiBinaryCheck.compare(ssh,plugin,progress,deadline);detail.append(comparison);
                firmwareState=comparison.startsWith("HMI_REQUIRED_FILES_READ\n")?"Required files read; ABI unverified":"Required files incomplete";
            }
            catch(Exception failure){check(ssh,generation);firmwareState="Incomplete";issues.add("Firmware comparison incomplete");detail.append("Incomplete: ").append(failure.getClass().getSimpleName()).append('\n');}
        }
        check(ssh,generation);
        ManagerBundle.revalidate(kit);
        String hmi=stable?"Observed (PID "+String.join(", ",afterPids)+")":"Unconfirmed or changed during check";
        String guard=states.isEmpty()?"Unavailable":"disabled="+states.get("hmi_disabled")+
                ", attempt="+states.get("hmi_attempt")+", arm="+states.get("hmi_arm");
        String next;
        if("present".equals(pluginLock) || !states.isEmpty() && ("present".equals(states.get("pending_transaction")) ||
                "present".equals(states.get("volume_uncertain")) || "present".equals(states.get("bootstrap_lock"))))
            next="Recovery markers are present. Save this report and review the interrupted operation before any installation.";
        else if(!"absent".equals(pluginLock))
            next="The plugin installation lock could not be checked safely. Save this report before any installation or repair.";
        else if(states.isEmpty() || !unknownMarkers.isEmpty())
            next="Startup and recovery markers could not be read safely. Review PATH_LAYOUT in the saved report before any installation or startup trial. Unreadable does not mean absent.";
        else if(baselineMatches==9)
            next="The exact approved predecessor is intact. The requested update did not replace it. Review operation artifacts and unload history; a new explicit precheck must still qualify the current HMI.";
        else if(pluginMatches!=5 || helperMatches!=4)
            next="Files are missing, unreadable or differ from the selected kit. Save the report before repairing; this check does not overwrite anything.";
        else if(!stable)
            next="Files match. HMI could not be confirmed. Save the report; do not restart or reinstall automatically.";
        else
            next="Files match and HMI was observed. Store initialization and current startup permission are not verified by this check. Save the report for startup review; do not clear trial markers or reinstall to retry.";
        String summary="Checked UTC: "+started+"\nStore files: "+pluginMatches+" / 5 match the selected kit\nDiagnostics: "+helperMatches+
                " / 4 match\nApproved predecessor: "+baselineMatches+" / 9 match\nPlugin installation lock: "+pluginLock+"\nHMI: "+hmi+"\nStartup markers: "+guard+
                "\nStore-specific history: "+StoreHistory.blockers(history)+"\nFirmware comparison: "+firmwareState+"\nStore startup: unverified\n\nNext: "+next;
        detail.append("\nRESULT\n").append(summary).append("\n\nNotes: ").append(String.join("; ",issues))
                .append("\nFinished UTC: ").append(Instant.now()).append('\n')
                .append("A mapped library or an old log does not prove current initialization. No mounts, uploads, activation, HMI restart or arm commands were sent.\n");
        boolean confirmed=pluginMatches==5&&helperMatches==4&&stable&&"absent".equals(pluginLock)&&!states.isEmpty()&&unknownMarkers.isEmpty()
                &&"absent".equals(states.get("pending_transaction"))&&"absent".equals(states.get("volume_uncertain"))&&"absent".equals(states.get("bootstrap_lock"));
        String identity=pluginMatches==5&&helperMatches==4?"CURRENT":baselineMatches==9?"BASELINE":readFiles==9?"MIXED_OR_DIFFERENT":"UNAVAILABLE";
        boolean clear=stable&&"absent".equals(pluginLock)&&!states.isEmpty()&&unknownMarkers.isEmpty()&&"absent".equals(states.get("pending_transaction"))&&"absent".equals(states.get("volume_uncertain"))&&"absent".equals(states.get("bootstrap_lock"));
        String digest=switch(identity){
            case "CURRENT"->kit.digest();
            case "BASELINE"->baselineDigest;
            default->"";
        };
        return new Result(summary,detail.toString(),confirmed,identity,clear,history,digest);
    }

    private static SshClient.Result read(SshClient ssh,boolean remote,QnxReadCommands.Kind kind,long generation,
                                         long deadline,StringBuilder detail,List<String> issues)throws Exception{
        check(ssh,generation);
        SshClient.Result result;
        try{result=ssh.execute(QnxReadCommands.command(remote,kind,0),null,timeout(deadline));}
        catch(Exception failure){check(ssh,generation);result=new SshClient.Result(-1,"",failure.getClass().getSimpleName());}
        detail.append("\n--- ").append(kind).append(" (exit ").append(result.exitCode()).append(") ---\n")
                .append(kind==QnxReadCommands.Kind.HMI_MEMORY?memoryExcerpt(result.output()):excerpt(result.output(),12000)).append("\nSTDERR:\n").append(excerpt(result.stderr(),4096)).append('\n');
        if(result.exitCode()!=0)issues.add(kind+" unavailable");
        return result;
    }
    private static String excerpt(String value,int limit){
        return value.length()<=limit?value:value.substring(0,limit)+"\n[excerpt truncated; not evidence of absence]";
    }
    private static String memoryExcerpt(String value){return MemorySummary.compact(value);}
    private static String installationLock(SshClient.Result result){
        String text=result.output().replace("\r\n","\n").trim();
        if(result.exitCode()!=0 || !text.startsWith("NBTPM-INSTALLATION-1\n") || !text.endsWith("\nEND-NBTPM-INSTALLATION"))return "unavailable";
        Matcher match=Pattern.compile("(?m)^plugin_install_lock=(present|absent|unsafe_symlink|unexpected_type|unavailable)$").matcher(text);
        if(!match.find())return "unavailable";
        String value=match.group(1);
        return match.find()?"unavailable":value;
    }
    static TreeSet<String> processes(SshClient.Result result){
        TreeSet<String> pids=new TreeSet<>();
        if(result.exitCode()!=0)return pids;
        for(String line:result.output().split("\\r?\\n")){
            Matcher match=PROCESS.matcher(line);
            if(match.matches())pids.add(match.group(1));
        }
        return pids;
    }
    private static Map<String,String> states(String text)throws IOException{
        String[] lines=text.trim().split("\\r?\\n");
        if(lines.length!=QnxReadCommands.STATES.length+2 || !lines[0].equals("NBTPM-STATES-1") ||
                !lines[lines.length-1].equals("END-NBTPM-STATES"))throw new IOException("Invalid marker frame");
        Map<String,String> values=new java.util.LinkedHashMap<>();
        for(int i=0;i<QnxReadCommands.STATES.length;i++){
            String prefix=QnxReadCommands.STATES[i][0]+"=";
            if(!lines[i+1].startsWith(prefix))throw new IOException("Invalid marker name");
            String value=lines[i+1].substring(prefix.length());
            if(!value.matches("present|absent|unsafe_symlink|unexpected_type|unavailable"))throw new IOException("Invalid marker state");
            values.put(QnxReadCommands.STATES[i][0],value);
        }
        return values;
    }
    private static int timeout(long deadline)throws IOException{
        long left=TimeUnit.NANOSECONDS.toMillis(deadline-System.nanoTime());
        if(left<1)throw new IOException("Store check deadline reached");
        return (int)Math.min(left,15000);
    }
    private static void check(SshClient ssh,long generation)throws InterruptedIOException{
        if(Thread.currentThread().isInterrupted() || ssh.generation()!=generation || !ssh.isConnected())
            throw new InterruptedIOException("SSH session changed; check discarded. Reconnect and check again.");
    }
    private static String hash(InputStream input)throws Exception{
        MessageDigest digest=MessageDigest.getInstance("SHA-256");byte[] bytes=new byte[8192];int count;
        while((count=input.read(bytes))!=-1)digest.update(bytes,0,count);
        return hex(digest.digest());
    }
    private static String hex(byte[] bytes){
        StringBuilder text=new StringBuilder();
        for(byte value:bytes)text.append(String.format(java.util.Locale.ROOT,"%02x",value&255));
        return text.toString();
    }
}
