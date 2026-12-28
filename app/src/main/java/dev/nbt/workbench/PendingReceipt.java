package dev.nbt.workbench;

import android.content.SharedPreferences;
import java.util.Objects;

/** Store and each plugin have independent receipts. Plugin updates share a slot across versions. */
final class PendingReceipt {
    final CompanionClient.Offer offer; final String phase,reply,updated,query,leaseSession;
    PendingReceipt(CompanionClient.Offer offer,String phase,String reply,String updated,String query,String leaseSession) { this.offer=offer;this.phase=phase;this.reply=reply;this.updated=updated;this.query=query;this.leaseSession=leaseSession; }
    static PendingReceipt read(SharedPreferences p) {return read(p,"");}
    static PendingReceipt plugin(SharedPreferences p,String lease,String app){
        return read(p,pluginPrefix(lease,app));
    }
    private static String pluginPrefix(String lease,String app){
        return "plugin:"+lease+":"+app+":";
    }
    private static PendingReceipt read(SharedPreferences p,String prefix) {
        String operation=p.getString(prefix+"receipt_operation",null); if(operation==null)return null;
        try {
            CompanionClient.Offer offer=new CompanionClient.Offer(operation,p.getString(prefix+"receipt_digest",""),p.getInt(prefix+"receipt_size",0),
                    p.getString(prefix+"receipt_kind",""),p.getString(prefix+"receipt_app",""),p.getString(prefix+"receipt_version",""));
            String reply=p.getString(prefix+"receipt_reply","");
            if("nbtpkg".equals(offer.kind()) && CompanionReceiptState.serialConflict(reply))return null;
            return new PendingReceipt(offer,p.getString(prefix+"receipt_phase","UNKNOWN"),reply,p.getString(prefix+"receipt_updated",""),p.getString(prefix+"receipt_query",""),p.getString(prefix+"receipt_session",""));
        } catch(Exception e) { return new PendingReceipt(null,"CORRUPT","","","",""); }
    }
    static boolean sameState(PendingReceipt left,PendingReceipt right){
        return left==right || left!=null && right!=null && Objects.equals(left.offer,right.offer)
                && left.phase.equals(right.phase) && left.leaseSession.equals(right.leaseSession);
    }
    PendingReceipt withQuery(String response,String at) {
        String next=CompanionReceiptState.afterQuery(phase,response);
        return new PendingReceipt(offer,next,response==null?"":response,at,response==null?"":response,leaseSession);
    }
    boolean save(SharedPreferences prefs) {
        if(offer==null)return false;
        return write(prefs.edit()).commit();
    }
    private SharedPreferences.Editor write(SharedPreferences.Editor editor){
        String prefix="nbtpkg".equals(offer.kind())?pluginPrefix(leaseSession,offer.app()):"";
        return editor.putString(prefix+"receipt_operation",offer.operation()).putString(prefix+"receipt_digest",offer.digest()).putInt(prefix+"receipt_size",offer.size())
                .putString(prefix+"receipt_kind",offer.kind()).putString(prefix+"receipt_app",offer.app()).putString(prefix+"receipt_version",offer.version())
                .putString(prefix+"receipt_phase",phase).putString(prefix+"receipt_reply",reply).putString(prefix+"receipt_updated",updated).putString(prefix+"receipt_query",query).putString(prefix+"receipt_session",leaseSession);
    }

    // Move the old single slot before any Store operation can reuse it.
    static void migrate(SharedPreferences prefs){
        if(!"nbtpkg".equals(prefs.getString("receipt_kind","")))return;
        PendingReceipt legacy=read(prefs);
        if(legacy==null || legacy.offer==null)return;
        SharedPreferences.Editor edit=prefs.edit();
        legacy.write(edit).remove("receipt_operation").apply();
    }

    static boolean hasPendingPlugin(SharedPreferences prefs){
        for(String key:prefs.getAll().keySet()){
            if(key.startsWith("plugin:") && key.endsWith(":receipt_operation")){
                PendingReceipt r=read(prefs,key.substring(0,key.length()-"receipt_operation".length()));
                if(r!=null && !"COMPLETE".equals(r.phase))return true;
            }
        }
        return false;
    }

    boolean matchesStoreCommit(String session,String operation){
        return offer!=null && "store".equals(offer.kind()) && "COMMIT_SENT".equals(phase)
                && leaseSession.equals(session) && offer.operation().equals(operation);
    }
}
