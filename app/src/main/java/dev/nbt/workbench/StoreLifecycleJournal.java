package dev.nbt.workbench;

import android.content.Context;
import android.content.SharedPreferences;
import java.io.IOException;

/** Phone-side receipt keyed by the authenticated ENET target. */
final class StoreLifecycleJournal {
    record Pending(String operation, String action, String kit, StoreOperationState previous) {}
    private final SharedPreferences prefs;

    StoreLifecycleJournal(Context context) {
        prefs=context.getSharedPreferences("store-lifecycle",Context.MODE_PRIVATE);
    }

    Pending pending(String target) {
        String[] fields=prefs.getString("pending:"+target,"").split("\n",4);
        if(fields.length!=4 || !fields[0].matches("[0-9a-f]{32}") ||
                !fields[1].matches("enable|disable|remove") || !fields[2].matches("[0-9a-f]{64}"))return null;
        return new Pending(fields[0],fields[1],fields[2],StoreOperationState.decode(fields[3]));
    }

    void begin(String target,Pending pending)throws IOException {
        String encoded=pending.operation()+"\n"+pending.action()+"\n"+pending.kit()+"\n"+pending.previous().encode();
        if(!prefs.edit().putString("pending:"+target,encoded).remove("result:"+target)
                .putString("last_target",target).putString("action:"+target,pending.action())
                .putString("operation:"+target,pending.operation()).putLong("started:"+target,System.currentTimeMillis()).commit())
            throw new IOException("Could not save the lifecycle receipt. The command was not sent.");
    }

    void confirmed(String target,Pending pending,String result)throws IOException {
        Pending current=pending(target);
        if(current==null||!current.operation().equals(pending.operation()))
            throw new IOException("The lifecycle receipt changed before confirmation.");
        SharedPreferences.Editor edit=prefs.edit().remove("pending:"+target).putString("result:"+target,result);
        if(pending.action().equals("remove"))edit.remove("removal:"+target);
        if(!edit.commit())throw new IOException("Could not save the confirmed lifecycle result.");
    }

    StoreActionSummary latest(String fallbackTarget) {
        String target=prefs.getString("last_target",fallbackTarget);
        if(target.isEmpty()){
            // Older APKs tracked outcomes by target but did not store their ordering.
            for(String key:prefs.getAll().keySet()){
                if(!key.startsWith("pending:")&&!key.startsWith("result:"))continue;
                String candidate=key.substring(key.indexOf(':')+1);
                if(!target.isEmpty()&&!target.equals(candidate))return null;
                target=candidate;
            }
        }
        if(target.isEmpty())return null;
        Pending pending=pending(target);
        String action=pending==null?prefs.getString("action:"+target,""):pending.action();
        String title=switch(action){
            case "enable"->"Enable store autostart";case "disable"->"Disable store autostart";
            case "remove"->"Delete store files";default->"Store action";
        };
        String result=pending==null?prefs.getString("result:"+target,""):"Result unconfirmed. Reconnect to this HU over ENET to check.";
        if(result.isEmpty())return null;
        String operation=pending==null?prefs.getString("operation:"+target,""):pending.operation();
        return new StoreActionSummary(title,target,result,operation,prefs.getLong("started:"+target,0));
    }

    boolean awaitingRemoval(String target){return prefs.getBoolean("removal:"+target,false);}
    void awaitRemoval(String target,boolean value){prefs.edit().putBoolean("removal:"+target,value).apply();}
}
