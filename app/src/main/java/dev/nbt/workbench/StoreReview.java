package dev.nbt.workbench;
import java.io.IOException;
import java.util.*;

final class StoreReview {
    static Map<String,String> parse(String raw,String digest,int pid)throws IOException{
        if(raw==null||raw.length()>4096)throw new IOException("Invalid precheck reply length");
        String[] rows=raw.replace("\r\n","\n").trim().split("\n");String[] keys={"status","kit_digest","hmi_pid","hmi_start_ns","historical_unload","persistent_writes","runtime_requests","reason"};
        if(rows.length!=keys.length+2||!rows[0].equals("NBTPM-STORE-REVIEW-1")||!rows[rows.length-1].equals("END-NBTPM-STORE-REVIEW"))throw new IOException("Incomplete read-only precheck");
        Map<String,String> values=new LinkedHashMap<>();for(int i=0;i<keys.length;i++){String prefix=keys[i]+"=";if(!rows[i+1].startsWith(prefix))throw new IOException("Invalid precheck field");values.put(keys[i],rows[i+1].substring(prefix.length()));}
        if(!values.get("kit_digest").equals(digest)||!values.get("hmi_pid").equals(Integer.toString(pid))||!values.get("status").matches("ready|blocked|already_installed")||!values.get("hmi_start_ns").matches("0|[1-9][0-9]{0,19}")||!values.get("historical_unload").matches("[01]")||!values.get("persistent_writes").equals("0")||!values.get("runtime_requests").equals("0"))throw new IOException("Uncorrelated read-only precheck");
        if(values.get("status").equals("ready")&&values.get("hmi_start_ns").equals("0"))throw new IOException("Precheck has no HMI identity");
        return values;
    }
}
