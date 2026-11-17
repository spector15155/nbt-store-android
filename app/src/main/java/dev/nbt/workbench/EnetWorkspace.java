package dev.nbt.workbench;

import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;

/** Process-local ENET ownership. Owners are session/view tokens, never Activities. */
final class EnetWorkspace {
    private static WorkbenchSession current;
    private static final Set<Object> owners=Collections.newSetFromMap(new IdentityHashMap<>());
    static synchronized WorkbenchSession acquire(Object owner){
        if(current==null)current=new WorkbenchSession();owners.add(owner);return current;
    }
    static synchronized WorkbenchSession peek(){return current;}
    static synchronized void release(Object owner,boolean replacing){
        owners.remove(owner);
        if(owners.isEmpty()&&!replacing&&current!=null){
            WorkbenchSession old=current;current=null;old.unlockGeneration++;
            UnlockSession activation=old.activeUnlock;if(activation!=null)activation.close();
            old.activeUnlock=null;old.ssh.close();old.sshNetwork=null;old.task.close();
        }
    }
    static boolean connected(){
        WorkbenchSession value=peek();if(value==null||!value.ssh.isEthernetConnection())return false;
        try{value.ssh.requireWiredInstall();return true;}catch(Exception lost){value.ssh.close();value.sshNetwork=null;return false;}
    }
}
