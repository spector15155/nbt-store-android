package dev.nbt.workbench;

import java.io.IOException;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Consumer;

/** Temporary diagnostic executable only. Never selects a local kit or installed mutating guard. */
final class RecoveryProbe {
    record Result(String summary,String report){}
    static final String[] KEYS={"node","diagnostic_only","persistent_writes","hmi_started","application_volume","settings_volume",
            "device.conf","boot-trial","boot-attempt","hmi-arm","hmi-attempt","hmi-disabled","volume-uncertain","pending","boot_order_verified","recovery_verified"};
    static Result collect(SshClient ssh,RecoveryProbeBinary.Verified binary,String operation,String version,Consumer<String> progress)throws Exception{
        byte[] payload=binary.bytes();RecoveryProbeBinary.validate(payload);
        if(!ssh.isEthernetConnection())throw new IOException("Recovery diagnostics require ENET SSH");
        long generation=ssh.generation();
        SshClient.Result node=ssh.execute(BootstrapPreflight.NODE_PROBE,null,15000);
        if(node.exitCode()!=0)throw new IOException("Cannot identify the SSH node");
        boolean remote=QnxReadCommands.throughOmap(BootstrapPreflight.omapCommand(node.output()));
        RecoveryRamTarget target=new RecoveryRamTarget(operation,remote,binary.sha256(),payload.length);
        String started=Instant.now().toString();String cleanup="not_attempted";SshClient.Result result=null;
        boolean attempted=false,startedExecution=false;Exception failure=null;
        Map<String,String> fields=null;
        try{
            check(ssh,generation);attempted=true;
            progress.accept("Preparing two private temporary RAM files. No flash remount or installation...");
            SshClient.Result created=ssh.execute(target.create(),null,15000);
            if(created.exitCode()!=0 || !created.output().trim().equals("NBTPM-RAM-CLAIMED-1"))throw new IOException("Diagnostic RAM staging was not confirmed (exit "+created.exitCode()+")");
            check(ssh,generation);
            progress.accept("Transferring the APK-pinned diagnostic probe and verifying readback...");
            ssh.uploadRecoveryProbe(payload,target);check(ssh,generation);
            progress.accept("Running separate read-only diagnostics. HMI and startup settings are unchanged...");
            startedExecution=true;result=ssh.execute(target.run(),null,30000);check(ssh,generation);
            if(result.exitCode()!=0)throw new IOException("Diagnostic probe failed (exit "+result.exitCode()+"). See session log for its bounded error output.");
            fields=parse(result.output());
        }catch(Exception error){failure=error;}
        finally{
            // QNX RAM executables must not be removed while remote completion is unknown.
            if(attempted && generation==ssh.generation() && ssh.isEthernetConnection() && (!startedExecution || result!=null)){
                try{
                    SshClient.Result removed=ssh.execute(target.cleanup(),null,15000);
                    cleanup=removed.exitCode()==0 && removed.output().trim().equals("NBTPM-RAM-CLEANED-1")?"confirmed":"unconfirmed";
                }catch(Exception error){cleanup="unconfirmed";}
            }else if(attempted)cleanup="not_confirmed_session_or_process_changed";
        }
        String report="NBT recovery diagnostics / NBTPM-RECOVERY-CHECK-1\nApp: "+version+"\nStarted UTC: "+started+
                "\nProbe SHA-256: "+binary.sha256()+"\nTemporary RAM binary: "+target.path()+"\nRAM cleanup: "+cleanup+
                "\nPersistent HU writes requested: false\nHMI restart/activation requested: false\nRecovery/boot ordering verified: false\n";
        if(failure!=null){
            report+="\nDiagnostic failed: "+failure.getClass().getSimpleName()+": "+failure.getMessage()+"\n";
            if(result!=null)report+="Exit: "+result.exitCode()+"\n"+result.output()+"\nSTDERR:\n"+result.stderr();
            String summary="Recovery check incomplete. RAM cleanup: "+cleanup+". No automatic retry or startup changes.\n"+failure.getMessage();
            return new Result(summary,report);
        }
        String health="Read-only diagnostic process completed.";
        if(!"ro".equals(fields.get("application_volume")))health+=" Application volume is not confirmed read-only.";
        if(!"rw".equals(fields.get("settings_volume")))health+=" Settings volume is not confirmed writable.";
        for(String key:new String[]{"pending","volume-uncertain","hmi-disabled","boot-attempt","hmi-attempt","hmi-arm","boot-trial"})
            if(!"absent".equals(fields.get(key)))health+=" Review "+key+"="+fields.get(key)+".";
        if(!"present".equals(fields.get("device.conf")))health+=" Device profile is not confirmed safe/present.";
        String summary=health+"\nRAM cleanup: "+cleanup+"\nThis tests diagnostic execution and state access only. Automatic recovery and startup ordering remain unverified. No permission to start the store was issued.";
        return new Result(summary,report+"\n"+result.output()+"\nSTDERR:\n"+result.stderr()+"\n"+summary);
    }
    static Map<String,String> parse(String value)throws IOException{
        String[] lines=value.trim().split("\\r?\\n");
        if(lines.length!=KEYS.length+2 || !lines[0].equals("NBTPM-RECOVERY-PROBE-1") || !lines[lines.length-1].equals("END-NBTPM-RECOVERY-PROBE"))throw new IOException("Incomplete/unrecognized diagnostic frame");
        Map<String,String> fields=new LinkedHashMap<>();
        for(int i=0;i<KEYS.length;i++){
            String prefix=KEYS[i]+"=";if(!lines[i+1].startsWith(prefix))throw new IOException("Unexpected diagnostic key");
            String item=lines[i+1].substring(prefix.length());String key=KEYS[i];
            boolean valid=key.equals("node")?item.matches("hu-omap(?:\\.[A-Za-z0-9.-]+)?"):
                    key.equals("diagnostic_only")?item.equals("1"):
                    key.equals("application_volume")||key.equals("settings_volume")?item.matches("ro|rw|unavailable"):
                    key.equals("persistent_writes")||key.equals("hmi_started")||key.endsWith("_verified")?item.equals("0"):item.matches("present|absent|unsafe");
            if(!valid)throw new IOException("Unexpected diagnostic value for "+key);fields.put(key,item);
        }
        return fields;
    }
    private static void check(SshClient ssh,long generation)throws IOException{
        if(Thread.currentThread().isInterrupted() || ssh.generation()!=generation || !ssh.isEthernetConnection())throw new IOException("ENET SSH session changed; diagnostic stopped without retry");
    }
}
