package dev.nbt.workbench;

import java.io.IOException;
import java.math.BigInteger;
import java.util.*;
import java.util.function.Consumer;

/** Explicit unload-only experiment. Never issues permission, retries or reloads. */
final class StoreUnloadProbe {
    record Result(String summary,String report,boolean observationConfirmed,boolean unmapped) {}
    private static final String[] KEYS={"hmi_pid","hmi_start_time_ns","hmi_after_pid","hmi_after_start_time_ns","kit_digest","library_sha256","mapping_before","mapping_after","observations","observation_seconds","observation_status"};
    private StoreUnloadProbe() {}
    static Result collect(SshClient ssh,TransportProbeBinary.Verified binary,String operation,Consumer<String> progress)throws Exception {
        ssh.requireWiredInstall();TransportProbeBinary.validate(binary.bytes());long generation=ssh.generation();
        SshClient.Result node=ssh.execute(BootstrapPreflight.NODE_PROBE,null,15000);
        if(node.exitCode()!=0)throw new IOException("Cannot identify SSH node");
        boolean remote=QnxReadCommands.throughOmap(BootstrapPreflight.omapCommand(node.output()));
        SshClient.Result hmi=ssh.execute(QnxReadCommands.command(remote,QnxReadCommands.Kind.HMI_PROCESS,0),null,15000);
        if(hmi.exitCode()!=0)throw new IOException("Cannot identify current HMI");int pid=StoreInstaller.pid(hmi.output());
        TransportRamTarget target=new TransportRamTarget(operation,remote,binary.sha256(),binary.bytes().length);
        boolean claimed=false,executed=false;SshClient.Result result=null;Map<String,String> fields=null;Exception failed=null;
        String cleanup="not_attempted";
        try {
            check(ssh,generation);claimed=true;SshClient.Result created=ssh.execute(target.create(),null,15000);
            if(created.exitCode()!=0 || !created.output().trim().equals("NBTPM-RAM-CLAIMED-1"))throw new IOException("RAM claim unconfirmed");
            ssh.uploadTransportProbe(binary.bytes(),target);check(ssh,generation);
            progress.accept("Stopping Store and checking HMI for 20 seconds. Keep ENET connected.");
            executed=true;result=ssh.execute(target.runUnload(pid),null,120000);check(ssh,generation);
            if(result.exitCode()!=0)throw new IOException(StoreInstaller.nativeFailure(result.stderr(),"Unload helper exited with "+result.exitCode()));
            fields=parse(result.output());
            if(!fields.get("hmi_pid").equals("0") && !fields.get("hmi_pid").equals(Integer.toString(pid)))throw new IOException("Unloaded a different process than selected");
        }catch(Exception error){failed=error;}
        finally {
            if(claimed && (!executed || result!=null && result.exitCode()>=0 && result.exitCode()<=255) && generation==ssh.generation() && ssh.isEthernetConnection()){
                try{SshClient.Result removed=ssh.execute(target.cleanup(),null,15000);cleanup=removed.exitCode()==0 && removed.output().trim().equals("NBTPM-RAM-CLEANED-1")?"confirmed":"unconfirmed";}catch(Exception error){cleanup="unconfirmed";}
            }else if(claimed)cleanup="unconfirmed; RAM retained";
        }
        String summary;
        if(failed!=null)summary="Live unload is unconfirmed: "+failed.getMessage();
        else if(!fields.get("status").equals("complete"))summary="Live unload stopped: "+StoreInstaller.nativeFailure(result.stderr(),fields.get("stage")+" ("+fields.get("status")+")")+". See the session log.";
        else if(fields.get("observation_status").equals("unmapped"))summary="Unload acknowledged. The store library was not observed after unloading; the same HMI PID/start time remained observable for "+fields.get("observation_seconds")+" seconds. This is a limited test result, not long-term stability or reload qualification.";
        else if(fields.get("observation_status").equals("still_mapped"))summary="Unload acknowledged, but the store library remains mapped. Full library unloading is not confirmed.";
        else summary="Unload acknowledged, but subsequent HMI identity or module coverage is unconfirmed. A success reply alone does not prove safe unloading.";
        if(fields!=null && fields.get("unload_requests").equals("0"))summary+="\nNo unload request was sent.";
        summary+="\nNo reload, restart, remount or startup-permission reset was requested. Any recorded unload attempt is retained and blocks repeats. This build offers no re-enable action. RAM cleanup: "+cleanup+".";
        String report="NBT live unload test\nOperation: "+operation+"\nSelected HMI PID: "+pid+"\nHelper SHA-256: "+binary.sha256()+"\n"+
                (result==null?"No confirmed native result":("Exit: "+result.exitCode()+"\n"+result.output()+"\nSTDERR:\n"+result.stderr()))+"\n"+summary;
        boolean confirmed=failed==null && fields.get("status").equals("complete") && fields.get("observation_status").matches("unmapped|still_mapped");
        return new Result(summary,report,confirmed,confirmed && fields.get("observation_status").equals("unmapped"));
    }
    static Map<String,String> parse(String raw)throws IOException {
        if(raw==null || raw.length()>12000)throw new IOException("Oversized or absent unload frame");
        raw=raw.replace("\r\n","\n");String[] lines=raw.trim().split("\n");
        if(!lines[0].equals("NBTPM-STORE-UNLOAD-1") || !lines[lines.length-1].equals("END-NBTPM-STORE-UNLOAD"))throw new IOException("Incomplete unload frame");
        int at=lines.length-KEYS.length-3;if(at<1)throw new IOException("Incomplete unload evidence");
        Map<String,String> extra=new LinkedHashMap<>();for(int i=0;i<KEYS.length;i++){
            if(!lines[at+i].startsWith(KEYS[i]+"="))throw new IOException("Unexpected unload evidence field");extra.put(KEYS[i],lines[at+i].substring(KEYS[i].length()+1));
        }
        String normalized=String.join("\n",Arrays.copyOf(lines,at))+"\n"+String.join("\n",Arrays.copyOfRange(lines,at+KEYS.length,lines.length))+"\n";
        boolean acknowledged=normalized.contains("\nstatus=complete\n");
        normalized=normalized.replace("NBTPM-STORE-UNLOAD-1\n","NBTPM-MANUAL-REGISTERED-1\n").replace("END-NBTPM-STORE-UNLOAD","END-NBTPM-MANUAL-REGISTERED").replace("\nstatus=complete\n","\nstatus=adapter_failed\n").replace("\nstage=unload_observation\n","\nstage=unload_reply\n");
        Map<String,String> fields=RegisteredStoreStart.parse(normalized);
        if(!fields.get("load_requests").equals("0") || !fields.get("load_seen").equals("0") || !fields.get("trial_renewed").equals("0"))throw new IOException("Unload test reported a load or permission change");
        for(String key:new String[]{"hmi_pid","hmi_after_pid"})number(extra.get(key),Integer.MAX_VALUE);
        for(String key:new String[]{"hmi_start_time_ns","hmi_after_start_time_ns"}){
            String value=extra.get(key);if(!value.matches("0|[1-9][0-9]{0,19}") || new BigInteger(value).bitLength()>64)throw new IOException("Invalid HMI start time");
        }
        long count=number(extra.get("observations"),128),seconds=number(extra.get("observation_seconds"),90);
        for(String key:new String[]{"kit_digest","library_sha256"})if(!extra.get(key).matches("[0-9a-f]{64}|unavailable"))throw new IOException("Invalid store identity");
        if(!extra.get("mapping_before").matches("present|unknown") || !extra.get("mapping_after").matches("present|not_observed|unknown") || !extra.get("observation_status").matches("not_started|unconfirmed|unmapped|still_mapped"))throw new IOException("Invalid mapping observation");
        String observed=extra.get("observation_status");
        if(observed.equals("not_started") && (count!=0 || seconds!=0 || !extra.get("hmi_after_pid").equals("0") || !extra.get("hmi_after_start_time_ns").equals("0") || !extra.get("mapping_after").equals("unknown")))throw new IOException("Unexpected evidence before observation");
        if(observed.equals("unconfirmed") && !extra.get("mapping_after").equals("unknown"))throw new IOException("Unconfirmed coverage cannot establish a mapping result");
        boolean stable=extra.get("hmi_pid").equals(extra.get("hmi_after_pid")) && !extra.get("hmi_pid").equals("0") && extra.get("hmi_start_time_ns").equals(extra.get("hmi_after_start_time_ns")) && !extra.get("hmi_start_time_ns").equals("0");
        if(observed.matches("unmapped|still_mapped") && (!acknowledged || !stable || count<2 || seconds<20 || !extra.get("mapping_after").equals(observed.equals("unmapped")?"not_observed":"present")))throw new IOException("Unverified post-unload observation");
        if(acknowledged){
            for(String key:new String[]{"unload_requests","unload_seen","journal_written","unregister_requests","attached","subscriptions","device_seen","comm_seen","registry_seen"})if(!fields.get(key).equals("1"))throw new IOException("Unverified unload acknowledgement");
            for(String key:new String[]{"unload_send_rc","unload_result","unregister_send_rc","last_cursor","last_error"})if(!fields.get(key).equals("0"))throw new IOException("Unload was not accepted");
            if(!fields.get("unload_operation").equals("13") || !fields.get("comm").equals("1") || !fields.get("most_messages_requested").equals("1") || !fields.get("last_id").equals("2147483649") || !fields.get("last_type").equals("512") || !fields.get("last_size").equals("35") || !extra.get("mapping_before").equals("present") || extra.get("hmi_pid").equals("0") || extra.get("hmi_start_time_ns").equals("0") || extra.get("kit_digest").equals("unavailable") || extra.get("library_sha256").equals("unavailable"))throw new IOException("Incomplete accepted unload evidence");
        }
        fields.putAll(extra);fields.put("status",acknowledged?"complete":fields.get("status"));return fields;
    }
    private static long number(String value,long max)throws IOException {if(!value.matches("0|[1-9][0-9]{0,9}"))throw new IOException("Invalid unload number");long number=Long.parseLong(value);if(number>max)throw new IOException("Unload number exceeds limit");return number;}
    private static void check(SshClient ssh,long generation)throws IOException {if(Thread.currentThread().isInterrupted() || generation!=ssh.generation() || !ssh.isEthernetConnection())throw new IOException("ENET changed. No retry or reload.");}
}
