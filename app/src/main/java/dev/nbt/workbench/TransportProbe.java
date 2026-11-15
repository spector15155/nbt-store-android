package dev.nbt.workbench;

import java.io.IOException;
import java.time.Instant;
import java.util.*;
import java.util.function.Consumer;

/** Fixed DSI discovery or temporary client registration. No MOST messages or startup changes. */
final class TransportProbe {
    record Result(String summary,String report){}
    static Result collect(SshClient ssh,TransportProbeBinary.Verified binary,String operation,String version,Consumer<String> progress)throws Exception{
        return collect(ssh,binary,operation,version,progress,false);
    }
    static Result collectRegistration(SshClient ssh,TransportProbeBinary.Verified binary,String operation,String version,Consumer<String> progress)throws Exception{
        return collect(ssh,binary,operation,version,progress,true);
    }
    private static Result collect(SshClient ssh,TransportProbeBinary.Verified binary,String operation,String version,Consumer<String> progress,boolean registration)throws Exception{
        byte[] bytes=binary.bytes();TransportProbeBinary.validate(bytes);
        if(!ssh.isEthernetConnection())throw new IOException("Connect SSH over ENET for service discovery");
        long generation=ssh.generation();
        SshClient.Result identity=ssh.execute(BootstrapPreflight.NODE_PROBE,null,15000);
        if(identity.exitCode()!=0)throw new IOException("Cannot identify SSH node");
        boolean remote=QnxReadCommands.throughOmap(BootstrapPreflight.omapCommand(identity.output()));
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
            progress.accept(registration?"Checking one temporary DSI registration for up to 20 seconds. No MOST messages or plugin load...":"Reading DSI service attributes for up to 20 seconds. No plugin will be loaded...");
            execution=true;result=ssh.execute(registration?target.runRegistration():target.run(),null,30000);check(ssh,generation);
            if(result.exitCode()!=0)throw new IOException("Discovery process failed (exit "+result.exitCode()+")");
            fields=registration?parseRegistration(result.output()):parse(result.output());status=fields.get("status");
        }catch(Exception error){failure=error;}
        finally{
            if(attempted && generation==ssh.generation() && ssh.isEthernetConnection() && (!execution || result!=null)){
                try{SshClient.Result removed=ssh.execute(target.cleanup(),null,15000);
                    cleanup=removed.exitCode()==0 && removed.output().trim().equals("NBTPM-RAM-CLEANED-1")?"confirmed":"unconfirmed";
                }catch(Exception error){cleanup="unconfirmed";}
            }else if(attempted)cleanup="not_confirmed_session_or_process_changed";
        }
        String summary;
        String checkName=registration?"DSI registration check":"Service discovery";
        if(failure!=null)summary=checkName+" did not complete: "+failure.getMessage();
        else if(!status.equals("complete"))summary=checkName+": "+status+" at "+fields.get("stage")+". See the session log. No automatic retry.";
        else if(registration)summary="DSI registration reply verified for this connection. Temporary client: "+fields.get("registered_client")+". Unregister request submitted; no removal acknowledgement is available. No MOST messages were requested.";
        else summary="DSI attributes received. HMIControl candidates: "+fields.get("targets")+". MOST communication state: "+fields.get("comm")+".";
        summary+="\nNo plugin load request, HMI restart or startup change was requested. RAM cleanup: "+cleanup+". Manual startup remains unavailable.";
        String report=(registration?"NBT DSI registration check / NBTPM-REGISTRATION-CHECK-1":"NBT manual-start service discovery / NBTPM-MANUAL-CHECK-1")+"\nApp: "+version+"\nStarted UTC: "+started+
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
        return parse(text,false);
    }
    static Map<String,String> parseRegistration(String text)throws IOException{
        return parse(text,true);
    }
    private static Map<String,String> parse(String text,boolean registration)throws IOException{
        if(text.length()>8192)throw new IOException("Oversized discovery frame");
        String[] lines=text.trim().split("\\r?\\n");
        if(lines.length<21 || !lines[0].equals(registration?"NBTPM-MANUAL-REGISTRATION-1":"NBTPM-MANUAL-DISCOVERY-2") || !lines[lines.length-1].equals(registration?"END-NBTPM-MANUAL-REGISTRATION":"END-NBTPM-MANUAL-DISCOVERY"))throw new IOException("Incomplete discovery frame");
        String[] keys={"status","stage","attached","subscriptions","device_seen","device","comm_seen","comm","registry_seen","last_id","last_type","last_capacity","last_size","last_cursor","last_error","targets"};
        Map<String,String> out=new LinkedHashMap<>();
        for(int i=0;i<keys.length;i++){
            String prefix=keys[i]+"=";if(!lines[i+1].startsWith(prefix))throw new IOException("Unexpected discovery field");
            out.put(keys[i],lines[i+1].substring(prefix.length()));
        }
        if(!out.get("status").matches("complete|timeout|clock_failed|callback_mismatch|reattach_refused|detached|invalid_data|invalid_registry|connection_returned|adapter_failed"+(registration?"|invalid_registration|registration_refused|registration_send_failed|unregister_send_failed":"")))throw new IOException("Unknown discovery status");
        if(!out.get("stage").matches("preflight|pin_dsi|pin_most|dlopen|symbols|construct|attach|notifications|attributes"+(registration?"|register_client|registration_reply|unregister_client":"")))throw new IOException("Unknown discovery stage");
        for(String key:new String[]{"attached","subscriptions","device_seen","comm_seen","registry_seen"})if(!out.get(key).matches("0|1"))throw new IOException("Invalid discovery flag");
        number(out.get("device"),65535);number(out.get("comm"),0xffffffffL);
        for(String key:new String[]{"last_id","last_type","last_capacity","last_size","last_cursor","last_error"})number(out.get(key),0xffffffffL);
        int count=(int)number(out.get("targets"),16);
        int at=keys.length+1;
        if(lines.length!=at+4+count+(registration?9:0))throw new IOException("Discovery target count mismatch");
        Set<String> seen=new HashSet<>();
        for(int i=0;i<count;i++){
            if(!lines[at+i].startsWith("target="))throw new IOException("Missing discovery target");
            String[] pair=lines[at+i].substring(7).split(",",-1);
            if(pair.length!=2 || number(pair[0],65534)==0)throw new IOException("Invalid discovery target");
            number(pair[1],254);if(!seen.add(lines[at+i]))throw new IOException("Duplicate discovery target");
        }
        at+=count;
        if(registration){
            String[] extra={"registration_requests","registration_sequence","registration_send_rc","registration_seen","registered_client","registered_device","unregister_requests","unregister_send_rc"};
            for(String key:extra){String prefix=key+"=";if(!lines[at].startsWith(prefix))throw new IOException("Unexpected registration field");out.put(key,lines[at++].substring(prefix.length()));}
            if(!lines[at++].equals("most_messages_requested=0"))throw new IOException("Unexpected MOST request");
            for(String key:new String[]{"registration_requests","registration_seen","unregister_requests"})number(out.get(key),1);
            if(number(out.get("registration_sequence"),0xffffffffL)!=0x4e504d31L)throw new IOException("Registration sequence mismatch");
            long client=number(out.get("registered_client"),0xffffffffL),device=number(out.get("registered_device"),65535);
            for(String key:new String[]{"registration_send_rc","unregister_send_rc"}){
                String rc=out.get(key);if(!rc.matches("0|-[1-9][0-9]{0,9}|[1-9][0-9]{0,9}"))throw new IOException("Invalid registration send status");
                long value=Long.parseLong(rc);if(value<Integer.MIN_VALUE || value>Integer.MAX_VALUE)throw new IOException("Invalid registration send status");
            }
            boolean sent=out.get("registration_requests").equals("1"),seenReply=out.get("registration_seen").equals("1"),removed=out.get("unregister_requests").equals("1");
            if((seenReply && (!sent || !out.get("registration_send_rc").equals("0"))) || (removed && (!seenReply || client==0xffffffffL)) || (seenReply && client!=0xffffffffL && (device==0 || device==65535)))throw new IOException("Inconsistent registration actions");
            if(out.get("status").equals("complete") && (!sent || !seenReply || !removed || client==0xffffffffL || !out.get("unregister_send_rc").equals("0")))throw new IOException("Unverified registration marked complete");
            if(out.get("status").equals("registration_refused") && (!seenReply || client!=0xffffffffL || removed))throw new IOException("Invalid registration refusal");
        }
        if(!lines[at].equals("load_requests=0") || !lines[at+1].equals("persistent_writes_requested=0") || !lines[at+2].equals("startup_approved=0"))throw new IOException("Unexpected discovery actions");
        if(out.get("status").equals("complete") && (!out.get("attached").equals("1") || !out.get("subscriptions").equals("1") || !out.get("device_seen").equals("1") || !out.get("comm_seen").equals("1") || !out.get("registry_seen").equals("1")))throw new IOException("Incomplete discovery marked complete");
        if(out.get("status").equals("complete")){
            long capacity=number(out.get("last_capacity"),8192),used=number(out.get("last_size"),4100);
            if(used==0 || used>capacity || !out.get("last_cursor").equals("0") || !out.get("last_type").equals("514") || !out.get("last_error").equals("0"))throw new IOException("Invalid IPC stream bounds marked complete");
        }
        return out;
    }
    private static long number(String value,long limit)throws IOException{
        if(!value.matches("0|[1-9][0-9]{0,9}"))throw new IOException("Invalid discovery number");
        long result=Long.parseLong(value);if(result>limit)throw new IOException("Discovery number exceeds limit");return result;
    }
    private static void check(SshClient ssh,long generation)throws IOException{
        if(Thread.currentThread().isInterrupted() || ssh.generation()!=generation || !ssh.isEthernetConnection())throw new IOException("ENET SSH changed; no retry or replay");
    }
}
