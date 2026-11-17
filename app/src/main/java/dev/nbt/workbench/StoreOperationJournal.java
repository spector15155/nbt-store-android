package dev.nbt.workbench;

import android.content.Context;
import android.content.SharedPreferences;
import java.io.IOException;

/** Separate from screen preferences; preserves legacy receipts rather than deleting them. */
final class StoreOperationJournal {
    private final SharedPreferences prefs;
    private static volatile StoreOperationState persistenceFailure;
    private static final Object LOCK=new Object();
    StoreOperationJournal(Context context){
        prefs=context.getSharedPreferences("store-operation-state",Context.MODE_PRIVATE);
        synchronized(LOCK){
            String raw=prefs.getString("state","");
            boolean placeholder=raw.equals(new StoreOperationState(StoreOperationState.Phase.MAY_HAVE_RUN,"","","").encode());
            if(!prefs.contains("state")||placeholder){
                String legacy=prefs.getString("legacy_receipt",context.getSharedPreferences("MainActivity",Context.MODE_PRIVATE).getString("store_install_receipt",""));
                if(legacy.startsWith("UNCONFIRMED")){
                    StoreOperationState recovered=StoreReviewTarget.legacy(legacy);
                    StoreOperationState next=recovered!=null?recovered:StoreOperationState.decode("legacy unknown");
                    if(!prefs.edit().putString("state",next.encode()).putString("legacy_receipt",legacy).putString("migration_previous_state",raw).commit())persistenceFailure=next;
                }
            }
        }
    }
    StoreOperationState read(){StoreOperationState failed=persistenceFailure;return failed!=null?failed:StoreOperationState.decode(prefs.getString("state",""));}
    void saveReview(StoreOperationState original,StoreOperationState reviewed)throws IOException{synchronized(LOCK){
        if(!read().encode().equals(original.encode())||!original.operation.equals(reviewed.operation)||!original.kit.equals(reviewed.kit)||!(reviewed.phase==StoreOperationState.Phase.BASELINE_INTACT||reviewed.phase==StoreOperationState.Phase.FILES_CHECKED_START_UNKNOWN))throw new IOException("Operation changed while reviewing. Original state retained.");
        if(!prefs.edit().putString("review_previous_state",original.encode()).putString("reviewed_at",java.time.Instant.now().toString()).putString("state",reviewed.encode()).commit()){persistenceFailure=original;throw new IOException("Cannot save review; operation remains blocked");}
        persistenceFailure=null;
    }}
    void save(StoreOperationState state)throws IOException{synchronized(LOCK){
        if(!read().canReplaceWith(state))throw new IOException("Another store operation is unresolved. No new mutation is allowed.");
        if(!prefs.edit().putString("state",state.encode()).commit()){persistenceFailure=state.with(StoreOperationState.Phase.MAY_HAVE_RUN);throw new IOException("Cannot save operation state. No new mutation is allowed.");}
        persistenceFailure=null;
    }}
}
