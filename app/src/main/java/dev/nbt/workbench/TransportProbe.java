package dev.nbt.workbench;

import java.io.IOException;
import java.time.Instant;
import java.util.*;
import java.util.function.Consumer;

/** Fixed DSI discovery, registration, one HMIVersionInfo Get, or one NpmManager load. */
final class TransportProbe {
    private static final int DISCOVERY=0,REGISTRATION=1,VERSION=2,LOAD=3,PERMISSION=4;
    record Result(String summary,String report){}
    static Result collect(SshClient ssh,TransportProbeBinary.Verified binary,String operation,String version,Consumer<String> progress)throws Exception{
        return collect(ssh,binary,operation,version,progress,DISCOVERY);
    }
    static Result collectRegistration(SshClient ssh,TransportProbeBinary.Verified binary,String operation,String version,Consumer<String> progress)throws Exception{
        return collect(ssh,binary,operation,version,progress,REGISTRATION);
    }
    static Result collectVersion(SshClient ssh,TransportProbeBinary.Verified binary,String operation,String version,Consumer<String> progress)throws Exception{
        return collect(ssh,binary,operation,version,progress,VERSION);
    }
    static Result collectLoad(SshClient ssh,TransportProbeBinary.Verified binary,String operation,String version,Consumer<String> progress)throws Exception{
        return collect(ssh,binary,operation,version,progress,LOAD);
    }
    static Result collectPermission(SshClient ssh,TransportProbeBinary.Verified binary,String operation,String version,Consumer<String> progress)throws Exception{
        return collect(ssh,binary,operation,version,progress,PERMISSION);
    }
    private static Result collect(SshClient ssh,TransportProbeBinary.Verified binary,String operation,String version,Consumer<String> progress,int mode)throws Exception{
        byte[] bytes=binary.bytes();TransportProbeBinary.validate(bytes);
        if(!ssh.isEthernetConnection())throw new IOException("Connect SSH over ENET for service discovery");
        long generation=ssh.generation();
        SshClient.Result identity=ssh.execute(BootstrapPreflight.NODE_PROBE,null,15000);
        if(identity.exitCode()!=0)throw new IOException("Cannot identify SSH node");
        boolean remote=QnxReadCommands.throughOmap(BootstrapPreflight.omapCommand(identity.output()));
        if(mode==LOAD)StoreStartPermission.requireReady(ssh,BootstrapPreflight.omapCommand(identity.output()),generation);
        TransportRamTarget target=new TransportRamTarget(operation,remote,binary.sha256(),bytes.length);
        String started=Instant.now().toString(),cleanup="not_attempted",status="unavailable";
        boolean attempted=false,execution=false;SshClient.Result result=null;Exception failure=null;
        Map<String,String> fields=null;
        try{
            check(ssh,generation);attempted=true;
            progress.accept("Preparing a private temporary RAM file for service discovery...");
            SshClient.Result created=ssh.execute(target.create(),null,15000);
            if(created.exitCode()!=0 || !created.output().trim().equals("NBTPM-RAM-CLAIMED-1"))throw new IOException("Transport RAM claim not confirmed (exit "+created.exitCode()+"). See the RAM phase marker in the session log.");
            check(ssh,generation);ssh.uploadTransportProbe(bytes,target);check(ssh,generation);
            progress.accept(mode==PERMISSION?"Inspecting start permission from RAM. No DSI connection, arm or plugin load...":mode==LOAD?"Verifying permission and sending at most one NpmManager load. No retry or autostart change...":mode==VERSION?"Sending one HMIVersionInfo Get for up to 20 seconds. No retry and no plugin load...":mode==REGISTRATION?"Checking one temporary DSI registration for up to 20 seconds. No MOST messages or plugin load...":"Reading DSI service attributes for up to 20 seconds. No plugin will be loaded...");
            execution=true;result=ssh.execute(mode==PERMISSION?target.runPermission():mode==LOAD?target.runLoad():mode==VERSION?target.runVersion():mode==REGISTRATION?target.runRegistration():target.run(),null,30000);check(ssh,generation);
            if(result.exitCode()!=0)throw new IOException("Discovery process failed (exit "+result.exitCode()+")");
            fields=mode==LOAD||mode==PERMISSION?parseLoad(result.output()):mode==VERSION?parseVersion(result.output()):mode==REGISTRATION?parseRegistration(result.output()):parse(result.output());status=fields.get("status");
            if(mode==PERMISSION){
                for(String key:new String[]{"attached","subscriptions","device_seen","comm_seen","registry_seen","targets","registration_requests","load_requests","most_messages_requested"})
                    if(!fields.get(key).equals("0"))throw new IOException("Permission inspection unexpectedly used DSI");
            }
        }catch(Exception error){failure=error;}
        finally{
            if(attempted && generation==ssh.generation() && ssh.isEthernetConnection() && (!execution || result!=null)){
                try{SshClient.Result removed=ssh.execute(target.cleanup(),null,15000);
                    cleanup=removed.exitCode()==0 && removed.output().trim().equals("NBTPM-RAM-CLEANED-1")?"confirmed":"unconfirmed";
                }catch(Exception error){cleanup="unconfirmed";}
            }else if(attempted)cleanup="not_confirmed_session_or_process_changed";
        }
        String summary;
        String checkName=mode==PERMISSION?"Start permission":mode==LOAD?"Store load":mode==VERSION?"HMI version route":mode==REGISTRATION?"DSI registration check":"Service discovery";
        if(failure!=null)summary=checkName+" did not complete: "+failure.getMessage();
        else if(status.equals("permission_missing"))summary="One-shot permission has not been issued. This is expected before Allow one start. Use Allow one start, then Start store once after confirmation. No plugin-load request was sent.\n"+clip(result.stderr(),1600);
        else if(status.equals("permission_denied"))summary="Start permission is unavailable. No plugin-load request was sent.\n"+clip(result.stderr(),1600);
        else if(mode==PERMISSION && status.equals("permission_ready"))summary="The native arm and installed-file checks passed at this instant. No arm was written or consumed, and no DSI request was sent. Start rechecks permission immediately before sending.";
        else if(mode==LOAD && status.equals("load_error"))summary="HMI returned "+(fields.get("load_operation").equals("9")?"ErrorAck":"Error")+" for NpmManager, code "+fields.get("load_result")+". Startup is not confirmed. No retry.";
        else if(mode==VERSION && status.equals("version_error"))summary="HMI returned an error status for HMIVersionInfo. The route was reached. No second request was sent.";
        else if(mode==VERSION && status.equals("unexpected_payload"))summary="A correlated HMIVersionInfo reply did not match payload 01 00. No second request was sent.";
        else if(mode==VERSION && status.equals("not_ready"))summary="The version route was not started. Communication state or the HMIControl count was not a single ready target.";
        else if(mode==LOAD && status.equals("load_refused"))summary="HMI refused the NpmManager load. No second request was sent. Autostart was not changed.";
        else if(!status.equals("complete"))summary=checkName+": "+status+" at "+fields.get("stage")+". See the session log. No automatic retry.";
        else if(mode==VERSION)summary="HMIVersionInfo Status received from the discovered HMIControl. Payload 01 00. Source "+fields.get("version_source")+", destination "+fields.get("version_destination")+". Unregister request submitted; no removal acknowledgement is available. This does not approve store launch.";
        else if(mode==LOAD)summary="NpmManager load acknowledgement received. Source "+fields.get("load_source")+", destination "+fields.get("load_destination")+". UI health remains unverified. No retry or autostart change.";
        else if(mode==REGISTRATION)summary="DSI registration reply verified for this connection. Temporary client: "+fields.get("registered_client")+". Unregister request submitted; no removal acknowledgement is available. No MOST messages were requested.";
        else summary="DSI attributes received. HMIControl candidates: "+fields.get("targets")+". MOST communication state: "+fields.get("comm")+".";
        summary+="\n"+(mode==LOAD?"Autostart was not changed. RAM cleanup: ":"No plugin load request, HMI restart or startup change was requested. RAM cleanup: ")+cleanup+"."+(mode==LOAD?"":" This check does not approve or start the store.");
        String report=(mode==PERMISSION?"NBT start permission inspection":mode==LOAD?"NBT NpmManager load / NBTPM-LOAD-CHECK-1":mode==VERSION?"NBT HMIVersionInfo route check / NBTPM-VERSION-CHECK-1":mode==REGISTRATION?"NBT DSI registration check / NBTPM-REGISTRATION-CHECK-1":"NBT manual-start service discovery / NBTPM-MANUAL-CHECK-1")+"\nApp: "+version+"\nStarted UTC: "+started+
                "\nProbe SHA-256: "+binary.sha256()+"\nRAM binary: "+target.path()+"\nRAM cleanup: "+cleanup+
                "\nStartup approved: false\n"+(result==null?"No confirmed process result\n":"Exit: "+result.exitCode()+"\n"+clip(result.output(),2500)+"\nSTDERR:\n"+clip(result.stderr(),11000))+
                "\n"+summary;
        return new Result(summary,report);
    }
    private static String clip(String value,int limit){
        if(value.length()<=limit)return value;
        int head=limit/4,tail=limit-head-80;
        return value.substring(0,head)+"\n[diagnostics shortened; final lines retained]\n"+value.substring(value.length()-tail);
    }
    static Map<String,String> parse(String text)throws IOException{
        return parse(text,DISCOVERY);
    }
    static Map<String,String> parseRegistration(String text)throws IOException{
        return parse(text,REGISTRATION);
    }
    static Map<String,String> parseVersion(String text)throws IOException{
        return parse(text,VERSION);
    }
    static Map<String,String> parseLoad(String text)throws IOException{
        return parse(text,LOAD);
    }
    private static Map<String,String> parse(String text,int mode)throws IOException{
        if(text.length()>8192)throw new IOException("Oversized discovery frame");
        String[] lines=text.trim().split("\\r?\\n");
        String marker=mode==LOAD?"NBTPM-MANUAL-LOAD-1":mode==VERSION?"NBTPM-MANUAL-VERSION-1":mode==REGISTRATION?"NBTPM-MANUAL-REGISTRATION-1":"NBTPM-MANUAL-DISCOVERY-2";
        String end=mode==LOAD?"END-NBTPM-MANUAL-LOAD":mode==VERSION?"END-NBTPM-MANUAL-VERSION":mode==REGISTRATION?"END-NBTPM-MANUAL-REGISTRATION":"END-NBTPM-MANUAL-DISCOVERY";
        if(lines.length<21 || !lines[0].equals(marker) || !lines[lines.length-1].equals(end))throw new IOException("Incomplete discovery frame");
        String[] keys={"status","stage","attached","subscriptions","device_seen","device","comm_seen","comm","registry_seen","last_id","last_type","last_capacity","last_size","last_cursor","last_error","targets"};
        Map<String,String> out=new LinkedHashMap<>();
        for(int i=0;i<keys.length;i++){
            String prefix=keys[i]+"=";if(!lines[i+1].startsWith(prefix))throw new IOException("Unexpected discovery field");
            out.put(keys[i],lines[i+1].substring(prefix.length()));
        }
        String statuses="complete|timeout|clock_failed|callback_mismatch|reattach_refused|detached|invalid_data|invalid_registry|connection_returned|adapter_failed";
        if(mode!=DISCOVERY)statuses+="|invalid_registration|registration_refused|registration_send_failed|unregister_send_failed";
        if(mode==VERSION)statuses+="|not_ready|version_error|unexpected_payload|version_send_failed|duplicate_reply|duplicate_registration";
        if(mode==LOAD)statuses+="|not_ready|load_refused|load_error|unexpected_payload|load_send_failed|duplicate_reply|duplicate_registration|permission_denied|permission_ready|permission_missing";
        if(!out.get("status").matches(statuses))throw new IOException("Unknown discovery status");
        String stages="preflight|pin_dsi|pin_most|dlopen|symbols|construct|attach|notifications|attributes";
        if(mode!=DISCOVERY)stages+="|register_client|registration_reply|unregister_client";
        if(mode==VERSION)stages+="|info_subscribe|version_request|version_reply";
        if(mode==LOAD)stages+="|info_subscribe|load_request|load_reply|load_permission";
        if(!out.get("stage").matches(stages))throw new IOException("Unknown discovery stage");
        for(String key:new String[]{"attached","subscriptions","device_seen","comm_seen","registry_seen"})if(!out.get(key).matches("0|1"))throw new IOException("Invalid discovery flag");
        number(out.get("device"),65535);number(out.get("comm"),0xffffffffL);
        for(String key:new String[]{"last_id","last_type","last_capacity","last_size","last_cursor","last_error"})number(out.get(key),0xffffffffL);
        int count=(int)number(out.get("targets"),16);
        int at=keys.length+1;
        if(lines.length!=at+count+(mode==LOAD?19:mode==VERSION?19:mode==REGISTRATION?13:4))throw new IOException("Discovery target count mismatch");
        Set<String> seen=new HashSet<>();String soleAddress="";
        for(int i=0;i<count;i++){
            if(!lines[at+i].startsWith("target="))throw new IOException("Missing discovery target");
            String[] pair=lines[at+i].substring(7).split(",",-1);
            if(pair.length!=2 || number(pair[0],65534)==0)throw new IOException("Invalid discovery target");
            number(pair[1],254);if(!seen.add(lines[at+i]))throw new IOException("Duplicate discovery target");
            if(count==1)soleAddress=pair[0];
        }
        at+=count;
        if(mode!=DISCOVERY){
            String[] extra={"registration_requests","registration_sequence","registration_send_rc","registration_seen","registered_client","registered_device","unregister_requests","unregister_send_rc"};
            for(String key:extra){String prefix=key+"=";if(!lines[at].startsWith(prefix))throw new IOException("Unexpected registration field");out.put(key,lines[at++].substring(prefix.length()));}
            String mostPrefix="most_messages_requested=";
            if(!lines[at].startsWith(mostPrefix))throw new IOException("Unexpected MOST request");
            String most=lines[at++].substring(mostPrefix.length());
            if(mode==REGISTRATION){if(!most.equals("0"))throw new IOException("Unexpected MOST request");}
            else if(mode==LOAD){
                if(!most.matches("0|1"))throw new IOException("Unexpected MOST request");
                out.put("most_messages_requested",most);
                for(String key:new String[]{"load_requests","load_send_rc","load_seen","load_operation","load_result","load_source","load_destination"}){
                    String prefix=key+"=";if(!lines[at].startsWith(prefix))throw new IOException("Unexpected load field");
                    out.put(key,lines[at++].substring(prefix.length()));
                }
                number(out.get("load_requests"),1);number(out.get("load_seen"),1);number(out.get("load_operation"),255);number(out.get("load_result"),255);
                number(out.get("load_source"),65535);number(out.get("load_destination"),65535);
                sendStatus(out.get("load_send_rc"));
            }
            else{
                if(!most.matches("0|1"))throw new IOException("Unexpected MOST request");
                out.put("most_messages_requested",most);
                for(String key:new String[]{"version_requests","version_send_rc","version_seen","version_operation","version_source","version_destination"}){
                    String prefix=key+"=";if(!lines[at].startsWith(prefix))throw new IOException("Unexpected version field");
                    out.put(key,lines[at++].substring(prefix.length()));
                }
                number(out.get("version_requests"),1);number(out.get("version_seen"),1);number(out.get("version_operation"),255);
                number(out.get("version_source"),65535);number(out.get("version_destination"),65535);
                sendStatus(out.get("version_send_rc"));
            }
            for(String key:new String[]{"registration_requests","registration_seen","unregister_requests"})number(out.get(key),1);
            if(number(out.get("registration_sequence"),0xffffffffL)!=0x4e504d31L)throw new IOException("Registration sequence mismatch");
            long client=number(out.get("registered_client"),0xffffffffL),device=number(out.get("registered_device"),65535);
            sendStatus(out.get("registration_send_rc"));sendStatus(out.get("unregister_send_rc"));
            boolean sent=out.get("registration_requests").equals("1"),seenReply=out.get("registration_seen").equals("1"),removed=out.get("unregister_requests").equals("1");
            if((seenReply && (!sent || !out.get("registration_send_rc").equals("0"))) || (removed && (!seenReply || client==0xffffffffL)) || (seenReply && client!=0xffffffffL && (device==0 || device==65535)))throw new IOException("Inconsistent registration actions");
            if(out.get("status").equals("complete") && (!sent || !seenReply || !removed || client==0xffffffffL || !out.get("unregister_send_rc").equals("0")))throw new IOException("Unverified registration marked complete");
            if(out.get("status").equals("registration_refused") && (!seenReply || client!=0xffffffffL || removed))throw new IOException("Invalid registration refusal");
            if(mode==VERSION && out.get("status").equals("complete") && (!most.equals("1") || !out.get("version_requests").equals("1") || !out.get("version_send_rc").equals("0") || !out.get("version_seen").equals("1") || !out.get("version_operation").equals("12") || !out.get("comm").equals("1") || !out.get("targets").equals("1") || !out.get("version_source").equals(soleAddress) || !out.get("version_destination").equals(out.get("registered_device")) || !out.get("last_id").equals("2147483649")))throw new IOException("Unverified version route marked complete");
            if(mode==VERSION && out.get("status").equals("version_error") && (!out.get("version_seen").equals("1") || !out.get("version_operation").equals("15") || !most.equals("1")))throw new IOException("Invalid version error");
            if(mode==VERSION && out.get("status").equals("not_ready") && (!most.equals("0") || !out.get("registration_requests").equals("0")))throw new IOException("Version route started while not ready");
            if(mode==LOAD && out.get("status").equals("complete") && (!most.equals("1") || !out.get("load_requests").equals("1") || !out.get("load_send_rc").equals("0") || !out.get("load_seen").equals("1") || !out.get("load_operation").equals("13") || !out.get("load_result").equals("0") || !out.get("comm").equals("1") || !out.get("targets").equals("1") || !out.get("load_source").equals(soleAddress) || !out.get("load_destination").equals(out.get("registered_device")) || !out.get("last_id").equals("2147483649")))throw new IOException("Unverified store load marked complete");
            if(mode==LOAD && out.get("status").equals("load_refused") && (!out.get("load_seen").equals("1") || !out.get("load_operation").equals("13") || out.get("load_result").equals("0")))throw new IOException("Invalid load refusal");
            if(mode==LOAD && out.get("status").equals("load_error") && (!most.equals("1") || !out.get("load_requests").equals("1") || !out.get("load_send_rc").equals("0") || !out.get("load_seen").equals("1") || !out.get("load_operation").matches("9|15") || !out.get("load_source").equals(soleAddress) || !out.get("load_destination").equals(out.get("registered_device"))))throw new IOException("Invalid load error");
            if(mode==LOAD && out.get("status").matches("permission_denied|permission_ready|permission_missing") && (!most.equals("0") || !out.get("load_requests").equals("0") || !out.get("load_seen").equals("0")))throw new IOException("Load sent despite permission result");
            if(mode==LOAD && out.get("status").equals("not_ready") && (!most.equals("0") || !out.get("registration_requests").equals("0")))throw new IOException("Store load started while not ready");
        }
        if(mode==LOAD){if(!lines[at].equals("persistent_writes_requested=0") || !lines[at+1].equals("startup_approved=0"))throw new IOException("Unexpected discovery actions");}
        else if(!lines[at].equals("load_requests=0") || !lines[at+1].equals("persistent_writes_requested=0") || !lines[at+2].equals("startup_approved=0"))throw new IOException("Unexpected discovery actions");
        if(out.get("status").equals("complete") && (!out.get("attached").equals("1") || !out.get("subscriptions").equals("1") || !out.get("device_seen").equals("1") || !out.get("comm_seen").equals("1") || !out.get("registry_seen").equals("1")))throw new IOException("Incomplete discovery marked complete");
        if(out.get("status").equals("complete")){
            long capacity=number(out.get("last_capacity"),8192),used=number(out.get("last_size"),4100);
            String expectedType=mode==VERSION||mode==LOAD?"512":"514";
            if(used==0 || used>capacity || (mode==VERSION && used<34) || (mode==LOAD && used<35) || !out.get("last_cursor").equals("0") || !out.get("last_type").equals(expectedType) || !out.get("last_error").equals("0"))throw new IOException("Invalid IPC stream bounds marked complete");
        }
        return out;
    }
    private static void sendStatus(String rc)throws IOException{
        if(!rc.matches("0|-[1-9][0-9]{0,9}|[1-9][0-9]{0,9}"))throw new IOException("Invalid registration send status");
        long value=Long.parseLong(rc);if(value<Integer.MIN_VALUE || value>Integer.MAX_VALUE)throw new IOException("Invalid registration send status");
    }
    private static long number(String value,long limit)throws IOException{
        if(!value.matches("0|[1-9][0-9]{0,9}"))throw new IOException("Invalid discovery number");
        long result=Long.parseLong(value);if(result>limit)throw new IOException("Discovery number exceeds limit");return result;
    }
    private static void check(SshClient ssh,long generation)throws IOException{
        if(Thread.currentThread().isInterrupted() || ssh.generation()!=generation || !ssh.isEthernetConnection())throw new IOException("ENET SSH changed; no retry or replay");
    }
}
