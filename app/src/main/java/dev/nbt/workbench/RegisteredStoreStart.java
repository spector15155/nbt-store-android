package dev.nbt.workbench;

import java.io.IOException;
import java.time.Instant;
import java.util.*;
import java.util.function.Consumer;

/** Explicit recovery of one expired reserved trial. Never accepts a plugin name or retries. */
final class RegisteredStoreStart {
    record Result(String summary,String report,boolean acknowledged) {}
    private RegisteredStoreStart() {}
    static Result collect(SshClient ssh,TransportProbeBinary.Verified binary,String operation,String version,Consumer<String> progress)throws Exception {
        ssh.requireWiredInstall();byte[] bytes=binary.bytes();TransportProbeBinary.validate(bytes);
        long generation=ssh.generation();
        SshClient.Result identity=ssh.execute(BootstrapPreflight.NODE_PROBE,null,15000);
        if(identity.exitCode()!=0)throw new IOException("Cannot identify SSH node");
        boolean remote=QnxReadCommands.throughOmap(BootstrapPreflight.omapCommand(identity.output()));
        TransportRamTarget target=new TransportRamTarget(operation,remote,binary.sha256(),bytes.length);
        String started=Instant.now().toString(),cleanup="not_attempted";boolean claimed=false,execution=false,acknowledged=false;
        SshClient.Result result=null;Map<String,String> fields=null;Exception failure=null;
        try {
            check(ssh,generation);claimed=true;
            progress.accept("Preparing the pinned registered-store launcher in HU RAM...");
            SshClient.Result created=ssh.execute(target.create(),null,15000);
            if(created.exitCode()!=0 || !created.output().trim().equals("NBTPM-RAM-CLAIMED-1"))throw new IOException("RAM claim not confirmed");
            check(ssh,generation);ssh.uploadTransportProbe(bytes,target);check(ssh,generation);
            progress.accept("Checking the expired trial, then unloading only NpmManager. A confirmed reply is required before one load. Up to 90 seconds; no retry.");
            execution=true;result=ssh.execute(target.runRegistered(),null,120000);check(ssh,generation);
            if(result.exitCode()!=0)throw new IOException("Registered-store process failed (exit "+result.exitCode()+")");
            fields=parse(result.output());acknowledged=fields.get("status").equals("complete");
        } catch(Exception error){failure=error;}
        finally {
            if(claimed && generation==ssh.generation() && ssh.isEthernetConnection() && (!execution || result!=null)){
                try{SshClient.Result removed=ssh.execute(target.cleanup(),null,15000);cleanup=removed.exitCode()==0 && removed.output().trim().equals("NBTPM-RAM-CLEANED-1")?"confirmed":"unconfirmed";}
                catch(Exception error){cleanup="unconfirmed";}
            } else if(claimed)cleanup="not_confirmed_session_or_process_changed";
        }
        String summary=failure!=null?"Registered-store start is unconfirmed: "+failure.getMessage():
                acknowledged?"NpmManager unload and subsequent load were acknowledged. Store UI health remains unverified.":
                "Registered-store start stopped: "+fields.get("status")+" at "+fields.get("stage")+". See the session log.";
        summary+="\nAutostart stays off. No retry or HMI restart. The attempt journal is retained; do not clear it or reinstall to retry. RAM cleanup: "+cleanup+".";
        String report="NBT registered-store start / NBTPM-REGISTERED-CHECK-1\nApp: "+version+"\nStarted UTC: "+started+
                "\nProbe SHA-256: "+binary.sha256()+"\nRAM cleanup: "+cleanup+"\nStartup health verified: false\n"+
                (result==null?"No confirmed process result\n":"Exit: "+result.exitCode()+"\n"+clip(result.output(),6000)+"\nSTDERR:\n"+clip(result.stderr(),11000))+"\n"+summary;
        return new Result(summary,report,acknowledged);
    }
    static Map<String,String> parse(String text)throws IOException {
        if(text==null || text.length()>8192)throw new IOException("Oversized registered-start frame");
        String[] lines=text.trim().split("\\r?\\n");
        if(lines.length<45 || !lines[0].equals("NBTPM-MANUAL-REGISTERED-1") || !lines[lines.length-1].equals("END-NBTPM-MANUAL-REGISTERED"))throw new IOException("Incomplete registered-start frame");
        String[] first={"status","stage","attached","subscriptions","device_seen","device","comm_seen","comm","registry_seen","last_id","last_type","last_capacity","last_size","last_cursor","last_error","targets"};
        String[] rest={"registration_requests","registration_sequence","registration_send_rc","registration_seen","registered_client","registered_device","unregister_requests","unregister_send_rc","most_messages_requested","load_requests","load_send_rc","load_seen","load_operation","load_result","load_source","load_destination","unload_requests","unload_send_rc","unload_seen","unload_operation","unload_result","unload_source","unload_destination","trial_renewed","journal_written","persistent_writes_requested","startup_approved"};
        Map<String,String> out=new LinkedHashMap<>();int at=1;
        for(String key:first)at=field(lines,at,key,out);
        int count=(int)number(out.get("targets"),16);String sole=null;Set<String> targets=new HashSet<>();
        for(int i=0;i<count;i++){
            if(at>=lines.length || !lines[at].matches("target=[0-9]{1,5},[0-9]{1,3}"))throw new IOException("Invalid target");
            String value=lines[at++].substring(7);String[] pair=value.split(",");long address=number(pair[0],65534),instance=number(pair[1],254);
            if(address==0 || !targets.add(address+","+instance))throw new IOException("Invalid or duplicate target");sole=pair[0];
        }
        for(String key:rest)at=field(lines,at,key,out);
        if(at!=lines.length-1)throw new IOException("Unexpected registered-start fields");
        for(String key:new String[]{"attached","subscriptions","device_seen","comm_seen","registry_seen","registration_requests","registration_seen","unregister_requests","load_requests","load_seen","unload_requests","unload_seen","trial_renewed","journal_written"})number(out.get(key),1);
        for(String key:new String[]{"device","registered_device","load_source","load_destination","unload_source","unload_destination"})number(out.get(key),65535);
        for(String key:new String[]{"load_operation","load_result","unload_operation","unload_result"})number(out.get(key),255);
        for(String key:new String[]{"comm","last_id","last_type","last_capacity","last_size","last_cursor","last_error","registration_sequence","registered_client"})number(out.get(key),0xffffffffL);
        for(String key:new String[]{"registration_send_rc","unregister_send_rc","load_send_rc","unload_send_rc"}){
            String value=out.get(key);if(!value.matches("0|-?[1-9][0-9]{0,9}"))throw new IOException("Invalid send result");
            long n=Long.parseLong(value);if(n<Integer.MIN_VALUE || n>Integer.MAX_VALUE)throw new IOException("Invalid send result");
        }
        String status=out.get("status");
        if(!status.matches("complete|timeout|clock_failed|callback_mismatch|reattach_refused|detached|invalid_data|invalid_registry|connection_returned|adapter_failed|invalid_registration|registration_refused|registration_send_failed|unregister_send_failed|not_ready|load_refused|load_error|unexpected_payload|load_send_failed|duplicate_reply|duplicate_registration|permission_denied|unload_error|unload_refused|unload_send_failed"))throw new IOException("Unknown registered-start status");
        if(!out.get("stage").matches("preflight|registered_preflight|pin_dsi|pin_most|dlopen|symbols|construct|attach|notifications|attributes|register_client|registration_reply|unregister_client|info_subscribe|unload_permission|unload_request|unload_reply|renew_trial|load_permission|load_request|load_reply"))throw new IOException("Unknown registered-start stage");
        if(!out.get("persistent_writes_requested").equals("1") || !out.get("startup_approved").equals("0"))throw new IOException("Invalid action declaration");
        int loads=(int)number(out.get("load_requests"),1),unloads=(int)number(out.get("unload_requests"),1);
        if(number(out.get("most_messages_requested"),2)!=loads+unloads || number(out.get("load_seen"),1)>loads || number(out.get("unload_seen"),1)>unloads)throw new IOException("Invalid request counts");
        boolean unloadOk=unloads==1 && out.get("unload_send_rc").equals("0") && out.get("unload_seen").equals("1") && out.get("unload_operation").equals("13") && out.get("unload_result").equals("0");
        if((loads==1 || out.get("trial_renewed").equals("1")) && (!unloadOk || !out.get("journal_written").equals("1")))throw new IOException("Load or renewal without confirmed unload");
        if(loads==1 && !out.get("trial_renewed").equals("1"))throw new IOException("Load without renewed permission");
        if(loads+unloads>0){
            if(count!=1 || !out.get("registration_seen").equals("1") || !out.get("registration_requests").equals("1") || !out.get("registration_send_rc").equals("0") || !out.get("registration_sequence").equals("1313885489") || number(out.get("registered_client"),0xffffffffL)==0xffffffffL || number(out.get("registered_device"),65534)==0 || !out.get("journal_written").equals("1"))throw new IOException("Unverified DSI registration or journal");
        }
        for(String operationName:new String[]{"unload","load"})if(out.get(operationName+"_seen").equals("1")){
            if(!out.get(operationName+"_source").equals(sole) || !out.get(operationName+"_destination").equals(out.get("registered_device")))throw new IOException("Uncorrelated plugin reply");
        }
        if(status.equals("complete")){
            if(loads!=1 || !out.get("load_send_rc").equals("0") || !out.get("load_seen").equals("1") || !out.get("load_operation").equals("13") || !out.get("load_result").equals("0") || !out.get("unregister_requests").equals("1") || !out.get("unregister_send_rc").equals("0") || !out.get("comm").equals("1"))throw new IOException("Unverified completion");
            for(String key:new String[]{"attached","subscriptions","device_seen","comm_seen","registry_seen"})if(!out.get(key).equals("1"))throw new IOException("Incomplete DSI state");
            if(!out.get("last_id").equals("2147483649") || !out.get("last_type").equals("512") || !out.get("last_size").equals("35") || number(out.get("last_capacity"),8192)<35 || !out.get("last_cursor").equals("0") || !out.get("last_error").equals("0"))throw new IOException("Invalid completion stream");
        }
        return out;
    }
    private static int field(String[] lines,int at,String key,Map<String,String> out)throws IOException {
        if(at>=lines.length || !lines[at].startsWith(key+"="))throw new IOException("Missing field: "+key);
        out.put(key,lines[at].substring(key.length()+1));return at+1;
    }
    private static long number(String value,long limit)throws IOException {
        if(value==null || !value.matches("0|[1-9][0-9]{0,9}"))throw new IOException("Invalid number");
        long result=Long.parseLong(value);if(result>limit)throw new IOException("Number exceeds limit");return result;
    }
    private static void check(SshClient ssh,long generation)throws IOException {
        if(Thread.currentThread().isInterrupted() || generation!=ssh.generation() || !ssh.isEthernetConnection())throw new IOException("ENET session changed; no reconnect or replay");
    }
    private static String clip(String value,int limit){return value.length()<=limit?value:value.substring(0,limit/4)+"\n[shortened; final lines retained]\n"+value.substring(value.length()-limit*3/4);}
}
