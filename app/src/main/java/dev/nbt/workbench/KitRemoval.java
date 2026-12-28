package dev.nbt.workbench;

import java.io.IOException;

/** One ENET operation. No release selection, inventory or agent version is required. */
final class KitRemoval {
    interface Target {
        boolean storePresent() throws Exception;
        void removeStore() throws Exception;
        void removeAgent() throws Exception;
    }

    static String run(Target hu,boolean removeBluetooth) throws Exception {
        boolean present=hu.storePresent();
        if(present){
            hu.removeStore();
            if(hu.storePresent())throw new IOException("Store files remain. Bluetooth was kept for recovery.");
        }
        if(!removeBluetooth)return "Store files cleared. Continuing setup.";
        try{
            hu.removeAgent();
        }catch(Exception e){
            throw new IOException("Store is absent. Bluetooth removal unconfirmed. Reconnect ENET and tap Remove again. "+e.getMessage(),e);
        }
        return "Store and Bluetooth agent are absent. Plugins were kept.";
    }
}
