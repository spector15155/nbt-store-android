package dev.nbt.workbench;

import android.content.Context;
import android.content.SharedPreferences;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;

/** Stores public server fingerprints only, never usernames, passwords or private keys. */
final class SshTrustStore {
    private final SharedPreferences preferences;
    SshTrustStore(Context context){preferences=context.getSharedPreferences("ssh_hosts",Context.MODE_PRIVATE);}
    synchronized Map<String,String> snapshot()throws IOException{
        Map<String,String> saved=new LinkedHashMap<>();
        for(Map.Entry<String,?> entry:preferences.getAll().entrySet()){
            if(!(entry.getValue() instanceof String))throw new IOException("Invalid saved SSH key data");
            try{saved.put(entry.getKey(),Commands.pin((String)entry.getValue()));}
            catch(IllegalArgumentException e){throw new IOException("Invalid saved SSH fingerprint",e);}
        }
        if(saved.size()>64)throw new IOException("Saved SSH key limit exceeded");
        return saved;
    }
    synchronized void remember(String endpoint,String fingerprint)throws IOException{
        Commands.pin(fingerprint);Map<String,String> saved=snapshot();
        if(saved.containsKey(endpoint) && !saved.get(endpoint).equals(fingerprint))throw new IOException("Saved SSH key changed; replacement refused");
        if(!saved.containsKey(endpoint) && saved.size()>=64)throw new IOException("Saved SSH key limit reached; forget an unused address in Advanced settings");
        if(!preferences.edit().putString(endpoint,fingerprint).commit())throw new IOException("Could not save the SSH host key");
    }
    synchronized void forget(String endpoint)throws IOException{
        if(!preferences.edit().remove(endpoint).commit())throw new IOException("Could not forget the SSH host key");
    }
}
