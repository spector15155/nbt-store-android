package dev.nbt.workbench;

import java.io.*;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.util.*;
import java.util.function.Consumer;

/** One explicit operation; the pinned native transaction owns backup, publication and trial. */
final class StoreInstaller {
    record Result(String summary, boolean installed) {}
    private StoreInstaller() {}
    static Result install(SshClient ssh, ManagerBundle.ImportedBundle kit,
                          TransportProbeBinary.Verified binary, String supportedDigest,
                          String operation, Consumer<String> progress, Consumer<String> record)throws Exception {
        ssh.requireWiredInstall();ManagerBundle.revalidate(kit);
        if(!supportedDigest.matches("[0-9a-f]{64}") || !kit.digest().equals(supportedDigest))
            throw new IOException("This ZIP has no qualified installation adapter in this APK. Select the bundled store or a ZIP of the same build.");
        long generation=ssh.generation();
        SshClient.Result node=ssh.execute(BootstrapPreflight.NODE_PROBE,null,15000);
        if(node.exitCode()!=0)throw new IOException("Cannot identify SSH node");
        boolean remote=QnxReadCommands.throughOmap(BootstrapPreflight.omapCommand(node.output()));
        SshClient.Result processes=ssh.execute(QnxReadCommands.command(remote,QnxReadCommands.Kind.HMI_PROCESS,0),null,15000);
        if(processes.exitCode()!=0)throw new IOException("Cannot identify HMI");
        int pid=pid(processes.output());
        List<RecoveryRamTarget> payloads=new ArrayList<>();
        TransportRamTarget launcher=new TransportRamTarget(operation,remote,binary.sha256(),binary.bytes().length);
        boolean launcherClaimed=false,executed=false,completed=false;String cleanup="not needed";SshClient.Result result=null;
        try {
            progress.accept("Checking and transferring the selected store to temporary HU RAM...");
            for(File file:kit.files()){
                check(ssh,generation);if(file.length()<1 || file.length()>1024*1024)throw new IOException("Store payload exceeds the RAM transfer limit");
                byte[] bytes=Files.readAllBytes(file.toPath());if(bytes.length!=file.length() || bytes.length>1024*1024)throw new IOException("Store payload changed");
                RecoveryRamTarget target=new RecoveryRamTarget(operation,remote,hex(bytes),bytes.length,file.getName());
                payloads.add(target);claim(ssh.execute(target.create(),null,15000));
                progress.accept("Transferring and verifying "+file.getName());ssh.uploadRecoveryProbe(bytes,target);
            }
            check(ssh,generation);ManagerBundle.revalidate(kit);
            launcherClaimed=true;claim(ssh.execute(launcher.create(),null,15000));ssh.uploadTransportProbe(binary.bytes(),launcher);check(ssh,generation);
            progress.accept("Checking HU and inactive store, saving the previous version, installing files and sending one trial launch. Keep ENET connected.");
            executed=true;result=ssh.execute(launcher.runStore(pid),null,120000);check(ssh,generation);
            record.accept("Native store installation\nExit: "+result.exitCode()+"\n"+result.output()+"\nSTDERR:\n"+result.stderr());
            if(result.exitCode()!=0)throw new IOException("Store installer exited with "+result.exitCode()+". The operation was not repeated.");
            Map<String,String> frame=parse(result.output(),supportedDigest);
            if(frame.get("status").equals("already_installed")){completed=true;return new Result("This store version is already installed. No files were replaced and no new launch was sent. If it does not open, check the previous operation in Activity.",false);}
            if(!frame.get("status").equals("complete"))throw new IOException("Installation stopped: "+nativeFailure(result.stderr(),frame.get("stage")+" ("+frame.get("status")+")")+". See Activity for details. No automatic retry.");
            completed=true;
            return new Result("Store installed. The HU acknowledged the trial launch. Open NBT Plugin Manager in iDrive.\nAutostart is off. Previous files and trial records are retained. UI operation still needs your check on the HU.",true);
        }finally {
            // Unknown completion can mean the native process still uses its RAM inputs.
            if((!executed || result!=null && result.exitCode()>=0 && result.exitCode()<=255) && generation==ssh.generation() && ssh.isEthernetConnection()){
                cleanup="confirmed";
                for(RecoveryRamTarget target:payloads)try{clean(ssh.execute(target.cleanup(),null,15000));}catch(Exception error){cleanup="incomplete";}
                if(launcherClaimed)try{clean(ssh.execute(launcher.cleanup(),null,15000));}catch(Exception error){cleanup="incomplete";}
            }else cleanup="unconfirmed; retained until normal HU restart";
            record.accept("Store operation "+operation+"\nKit: "+supportedDigest+"\nCompletion: "+completed+"\nRAM cleanup: "+cleanup);
        }
    }
    static int pid(String text)throws IOException {
        if(text.length()>8192)throw new IOException("Oversized process listing");
        java.util.regex.Matcher matcher=java.util.regex.Pattern.compile("(?m)^\\s*([1-9][0-9]{0,9})\\s+(?:\\S*/)?HmiMain3D\\s*$").matcher(text);Set<Integer> ids=new HashSet<>();
        while(matcher.find()){long value=Long.parseLong(matcher.group(1));if(value>Integer.MAX_VALUE)throw new IOException("Invalid HMI PID");ids.add((int)value);}
        if(ids.size()!=1)throw new IOException("Expected one identified HMI process");return ids.iterator().next();
    }
    static String nativeFailure(String stderr,String fallback){
        String reason=fallback;
        for(String line:stderr.split("\\r?\\n"))for(String prefix:new String[]{"Discovery failed: ","Registered start refused: ","Inactive unload refused: ","Registered trial handoff refused: ","Registered handoff refused: "})
            if(line.startsWith(prefix))reason=line.substring(prefix.length()).trim();
        return reason.length()<=600?reason:reason.substring(0,600)+"...";
    }
    static Map<String,String> parse(String raw,String digest)throws IOException {
        if(raw==null || raw.length()>10000)throw new IOException("Oversized or absent store installation reply");
        raw=raw.replace("\r\n","\n");
        if(!raw.startsWith("NBTPM-STORE-INSTALL-1\n") || !raw.trim().endsWith("END-NBTPM-STORE-INSTALL"))throw new IOException("Incomplete store installation reply");
        String[] lines=raw.trim().split("\\r?\\n");int at=lines.length-6;
        if(at<1 || !lines[at].equals("kit_digest="+digest) || !lines[at+1].matches("fresh_install=[01]") || !lines[at+2].matches("files_installed=[01]"))throw new IOException("Wrong installed kit or file publication declaration");
        boolean fresh=lines[at+1].equals("fresh_install=1"),files=lines[at+2].equals("files_installed=1");
        String normalized=String.join("\n",Arrays.copyOf(lines,at))+"\n"+String.join("\n",Arrays.copyOfRange(lines,at+3,lines.length))+"\n";
        normalized=normalized.replace("NBTPM-STORE-INSTALL-1\n","NBTPM-MANUAL-REGISTERED-1\n").replace("END-NBTPM-STORE-INSTALL","END-NBTPM-MANUAL-REGISTERED");
        boolean current=normalized.contains("\nstatus=already_installed\n");
        if(current)normalized=normalized.replace("\nstatus=already_installed\n","\nstatus=adapter_failed\n");
        // A missing registry entry is acceptable only for an installation whose
        // two destinations were absent. Endpoint/handle correlation is still checked.
        boolean missing=normalized.contains("\nunload_operation=9\nunload_result=4\n");
        if(missing && fresh)normalized=normalized.replace("\nunload_operation=9\nunload_result=4\n","\nunload_operation=13\nunload_result=0\n");
        Map<String,String> fields=RegisteredStoreStart.parse(normalized);
        if(files!=fields.get("trial_renewed").equals("1"))throw new IOException("Unverified store publication");
        if(current){
            for(String key:new String[]{"load_requests","unload_requests","trial_renewed","journal_written","registration_requests"})if(!fields.get(key).equals("0"))throw new IOException("Unexpected action for already installed store");
            if(files || !fields.get("stage").equals("registered_preflight"))throw new IOException("Invalid already-installed reply");
            fields.put("status","already_installed");
        }
        if(fields.get("status").equals("complete") && !files)throw new IOException("Launch acknowledged without file installation");
        return fields;
    }
    private static void claim(SshClient.Result r)throws IOException {if(r.exitCode()!=0 || !r.output().trim().equals("NBTPM-RAM-CLAIMED-1"))throw new IOException("Private RAM transfer claim failed");}
    private static void clean(SshClient.Result r)throws IOException {if(r.exitCode()!=0 || !r.output().trim().equals("NBTPM-RAM-CLEANED-1"))throw new IOException("RAM cleanup not confirmed");}
    private static void check(SshClient ssh,long generation)throws IOException {if(Thread.currentThread().isInterrupted() || generation!=ssh.generation() || !ssh.isEthernetConnection())throw new IOException("ENET changed. No reconnect or replay.");}
    private static String hex(byte[] bytes)throws Exception {StringBuilder out=new StringBuilder();for(byte b:MessageDigest.getInstance("SHA-256").digest(bytes))out.append(String.format(Locale.ROOT,"%02x",b&255));return out.toString();}
}
