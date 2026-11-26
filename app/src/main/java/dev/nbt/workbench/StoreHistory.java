package dev.nbt.workbench;
import java.io.IOException;
import java.util.*;

/** Strict read-only marker frame; marker contents remain evidence, never shell input. */
final class StoreHistory {
    static Map<String,String> parse(String raw)throws IOException{
        String[] rows=raw.replace("\r\n","\n").split("\n",-1);Map<String,String> result=new LinkedHashMap<>();int i=0;
        if(rows.length<2||!rows[i++].equals("NBTPM-STORE-HISTORY-1"))throw new IOException("Missing store history frame");
        for(String name:QnxReadCommands.HISTORY_NAMES){
            if(i>=rows.length||!rows[i++].equals("item="+name)||i>=rows.length||!rows[i].startsWith("state="))throw new IOException("Incomplete store history item");
            String state=rows[i++].substring(6);if(!state.matches("present|absent|unsafe_symlink|unexpected_type|unavailable|oversized"))throw new IOException("Invalid history state");result.put(name,state);
            if(state.equals("present")){
                if(i>=rows.length||!rows[i++].equals("BEGIN-CONTENT"))throw new IOException("Missing history content boundary");
                StringBuilder content=new StringBuilder();while(i<rows.length&&!rows[i].equals("END-CONTENT")){content.append(rows[i++]).append('\n');if(content.length()>4096)throw new IOException("History content too large");}
                if(i>=rows.length||!rows[i++].equals("END-CONTENT"))throw new IOException("Incomplete history content");result.put(name+".content",content.toString());
            }
        }
        if(i>=rows.length||!rows[i++].equals("END-NBTPM-STORE-HISTORY"))throw new IOException("Missing history end");while(i<rows.length)if(!rows[i++].isEmpty())throw new IOException("Trailing history data");return result;
    }
    static String blockers(Map<String,String> values){StringBuilder out=new StringBuilder();for(String n:new String[]{"store-unload-attempt","store-unload-ack","store-unload-result","store-install-attempt"})if(!"absent".equals(values.get(n)))out.append(n).append('=').append(values.getOrDefault(n,"unavailable")).append('\n');return out.length()==0?"No store-specific history markers observed.":out.toString();}
    static boolean baselineBeforePublication(StoreVerification.Result check,String rawArtifacts,StoreOperationState receipt){
        if(!check.baselineIntact()||!check.recoveryClear())return false;
        String prefix="NBTPM-STORE-ARTIFACTS-1\noperation="+receipt.operation+"\nkit="+receipt.kit+"\ntx=absent\nhistory=";
        String normalized=rawArtifacts.replace("\r\n","\n"),suffix="\nEND-NBTPM-STORE-ARTIFACTS\n";
        if(!normalized.startsWith(prefix)||!normalized.endsWith(suffix))return false;
        String artifactState=normalized.substring(prefix.length(),normalized.length()-suffix.length());
        if(!artifactState.equals("absent")&&!(artifactState.matches("complete_other_[0-9a-f]{32}")&&!artifactState.substring(15).equals(receipt.operation)))return false;
        Map<String,String> h=check.history();String fp="fbf96a078cfb92ba1dccdd0e1ac98565651a40890ee45450e3fea74df82408f2";
        for(String name:QnxReadCommands.HISTORY_NAMES)if(!h.getOrDefault(name,"unavailable").matches("present|absent"))return false;
        if(!("NBTPM-DEVICE-1 "+fp+" deny-local-packages\n").equals(h.get("device.conf.content")))return false;
        Map<String,String> baseline=StoreBaseline.forTrial(h.get("boot-trial.content"),fp);if(baseline.isEmpty())return false;
        if(!(fp+"\n").equals(h.get("hmi-attempt.content")))return false;
        if(!h.getOrDefault("boot-attempt.content","").matches("NBTPM-BOOT-ATTEMPT-1 "+fp+" [1-9][0-9]{0,9}\n"))return false;
        String unload="NBTPM-STORE-UNLOAD-1\n"+fp+"\n"+StoreBaseline.HASHES.get("bootstrap.npm")+"\n"+StoreBaseline.HASHES.get("libNpmManager.so")+"\n";
        String recentUnload="NBTPM-STORE-UNLOAD-1\n"+fp+"\n"+StoreBaseline.RECENT.get("bootstrap.npm")+"\n"+StoreBaseline.RECENT.get("libNpmManager.so")+"\n";
        String release018Unload="NBTPM-STORE-UNLOAD-1\n"+fp+"\n"+StoreBaseline.RELEASE_018.get("bootstrap.npm")+"\n"+StoreBaseline.RELEASE_018.get("libNpmManager.so")+"\n";
        // Retained pre-upgrade trial from the supplied HU journal. This only resolves
        // the phone receipt; native review still requires a later, unmapped HMI.
        String earlierUnload="NBTPM-STORE-UNLOAD-1\n"+fp+"\n40dc2a49ba6145e8f928514d3b5b56ce407ede15f38924f7dbb1f2c38424e8e9\n404a6939f90acd3e57aa27887cc71cd46205afbc4fdf164395aeb401b0f21abd\n";
        if(!h.getOrDefault("store-unload-attempt.content","").matches("(?:"+unload+"|"+recentUnload+"|"+release018Unload+"|"+earlierUnload+")[1-9][0-9]{0,9}\n[1-9][0-9]{0,19}\n"))return false;
        if("present".equals(h.get("store-unload-ack"))&&!"NBTPM-STORE-UNLOAD-ACK-1\n".equals(h.get("store-unload-ack.content")))return false;
        if("present".equals(h.get("store-unload-result"))){
            if(!"present".equals(h.get("store-unload-ack")))return false;
            String[] r=h.getOrDefault("store-unload-result.content","").split("\n",-1);
            if(r.length!=5||!r[0].equals("NBTPM-STORE-UNLOAD-RESULT-1")||!r[1].matches("unmapped|still_mapped|unconfirmed")||!r[2].matches("0|[1-9][0-9]{0,3}")||!r[3].matches("0|[1-9][0-9]{0,2}")||!r[4].isEmpty()||Integer.parseInt(r[2])>1000||Integer.parseInt(r[3])>120)return false;
        }
        if("present".equals(h.get("store-install-attempt"))){String old=h.getOrDefault("store-install-attempt.content","");if(!old.matches("NBTPM-STORE-INSTALL-1\n"+baseline.get("bootstrap.npm")+"\n[0-9a-f]{32}\n")||old.contains(receipt.operation))return false;}
        return true;
    }
    static StoreOperationState.Phase reviewedPhase(StoreVerification.Result check,String artifacts,boolean artifactsConfirmed,
            StoreOperationState receipt,String selectedKit,String currentTarget,boolean sameVehicleConfirmed){
        if(!StoreReviewTarget.canAssociate(receipt,currentTarget,sameVehicleConfirmed))return null;
        if(artifactsConfirmed&&baselineBeforePublication(check,artifacts,receipt))return StoreOperationState.Phase.BASELINE_INTACT;
        return receipt.kit.equals(selectedKit)&&check.filesConfirmed()?StoreOperationState.Phase.FILES_CHECKED_START_UNKNOWN:null;
    }
}
