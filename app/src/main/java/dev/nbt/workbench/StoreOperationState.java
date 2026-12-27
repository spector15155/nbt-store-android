package dev.nbt.workbench;

/** Durable phone-side state. Unknown completion cannot become a new install. */
final class StoreOperationState {
    enum Phase { NONE, PREPARING, MAY_HAVE_RUN, FAILED_BEFORE_EXECUTION, REJECTED_BEFORE_PUBLICATION, BASELINE_INTACT, COMPLETE, ALREADY_INSTALLED, FILES_CHECKED_START_UNKNOWN, REMOVED }
    final Phase phase;final String operation,kit,target;
    StoreOperationState(Phase phase,String operation,String kit,String target){this.phase=phase;this.operation=operation;this.kit=kit;this.target=target;}
    static StoreOperationState none(){return new StoreOperationState(Phase.NONE,"","","");}
    boolean blocksInstall(){return phase==Phase.PREPARING||phase==Phase.MAY_HAVE_RUN||phase==Phase.FILES_CHECKED_START_UNKNOWN;}
    // Called after confirming the original vehicle, operation and connection.
    Phase observedResult(String observedKit,String manager){
        if(!blocksInstall() || !kit.matches("[0-9a-f]{64}"))return null;
        // The installer saves MAY_HAVE_RUN before sending its execution request.
        if(phase==Phase.PREPARING && !target.startsWith("BT:"))return Phase.FAILED_BEFORE_EXECUTION;
        if(!kit.equals(observedKit))return null;
        if("running".equals(manager))return Phase.COMPLETE;
        return "inactive".equals(manager)?Phase.ALREADY_INSTALLED:null;
    }
    boolean allowsManualStart(){return phase!=Phase.BASELINE_INTACT&&phase!=Phase.REMOVED&&(!blocksInstall()||phase==Phase.FILES_CHECKED_START_UNKNOWN);}
    String display(){
        return switch(phase){
            case COMPLETE->"Installation completed";
            case ALREADY_INSTALLED->"Selected Manager build already installed";
            case FAILED_BEFORE_EXECUTION,REJECTED_BEFORE_PUBLICATION,BASELINE_INTACT->"Ready to retry with Install / update";
            case FILES_CHECKED_START_UNKNOWN->"Files verified. Startup needs confirmation";
            case PREPARING,MAY_HAVE_RUN->"Installation needs verification. Reconnect and open Install / update";
            case REMOVED->"Store files removed";
            default->"";
        };
    }
    boolean canReplaceWith(StoreOperationState next){return !blocksInstall()||operation.equals(next.operation)
            ||phase==Phase.FILES_CHECKED_START_UNKNOWN&&next.phase==Phase.MAY_HAVE_RUN&&kit.equals(next.kit)&&target.equals(next.target);}
    StoreOperationState with(Phase next){return new StoreOperationState(next,operation,kit,target);}
    String encode(){return phase+"\n"+operation+"\n"+kit+"\n"+target;}
    static StoreOperationState decode(String text){
        if(text==null||text.isEmpty())return none();
        try{String[] f=text.split("\n",-1);if(f.length!=4||!f[1].matches("[0-9a-f]{32}")||!f[2].matches("[0-9a-f]{64}")||f[3].isBlank()||f[3].length()>256)throw new IllegalArgumentException();return new StoreOperationState(Phase.valueOf(f[0]),f[1],f[2],f[3]);}
        catch(RuntimeException invalid){return new StoreOperationState(Phase.MAY_HAVE_RUN,"","","");}
    }
}
