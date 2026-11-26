"""Regression for MAY_HAVE_RUN with an intact predecessor, retaining the HU history."""
from pathlib import Path
import subprocess
import tempfile
import unittest

ROOT = Path(__file__).resolve().parents[1]
JAVA = ROOT / "app/src/main/java/dev/nbt/workbench"
DRIVER = r'''
package dev.nbt.workbench;
import java.util.*;
public class ReconciliationDriver {
 static int count;
 static void ok(boolean value){if(!value)throw new AssertionError("case "+count);count++;}
 static final String OP="1".repeat(32),KIT="2".repeat(64),TARGET="10.55.88.164:22|SHA256:original";
 static StoreOperationState receipt=new StoreOperationState(StoreOperationState.Phase.MAY_HAVE_RUN,OP,KIT,TARGET);
 static Map<String,String> history(){
  String fp="fbf96a078cfb92ba1dccdd0e1ac98565651a40890ee45450e3fea74df82408f2";
  Map<String,String> h=new HashMap<>();for(String name:QnxReadCommands.HISTORY_NAMES)h.put(name,"absent");
  h.put("device.conf.content","NBTPM-DEVICE-1 "+fp+" deny-local-packages\n");
  h.put("boot-trial.content",fp+"\n"+StoreBaseline.HASHES.get("NpmManager.manifest")+"\n"+StoreBaseline.HASHES.get("libNpmManager.so")+"\n");
  h.put("hmi-attempt.content",fp+"\n");
  h.put("boot-attempt.content","NBTPM-BOOT-ATTEMPT-1 "+fp+" 1795375041\n");
  h.put("store-unload-attempt.content","NBTPM-STORE-UNLOAD-1\n"+fp+"\n40dc2a49ba6145e8f928514d3b5b56ce407ede15f38924f7dbb1f2c38424e8e9\n404a6939f90acd3e57aa27887cc71cd46205afbc4fdf164395aeb401b0f21abd\n262200\n1794840794171998828\n");
  h.put("store-install-attempt.content","NBTPM-STORE-INSTALL-1\n"+StoreBaseline.HASHES.get("bootstrap.npm")+"\n"+"3".repeat(32)+"\n");
  for(String name:QnxReadCommands.HISTORY_NAMES)if(h.containsKey(name+".content"))h.put(name,"present");
  return h;
 }
 static StoreVerification.Result check(Map<String,String> h,boolean clear,String kit){return new StoreVerification.Result(false,kit,clear,h);}
 static String artifacts(){return "NBTPM-STORE-ARTIFACTS-1\noperation="+OP+"\nkit="+KIT+"\ntx=absent\nhistory=absent\nEND-NBTPM-STORE-ARTIFACTS\n";}
 static StoreOperationState.Phase review(StoreVerification.Result check,String artifacts,boolean confirmed,String target,boolean same){return StoreHistory.reviewedPhase(check,artifacts,confirmed,receipt,KIT,target,same);}
 public static void main(String[] args){
  Map<String,String> h=history(),original=Map.copyOf(h);StoreVerification.Result baseline=check(h,true,"BASELINE");
  StoreOperationState.Phase phase=review(baseline,artifacts(),true,TARGET,false);
  ok(phase==StoreOperationState.Phase.BASELINE_INTACT);
  ok(!receipt.with(phase).blocksInstall());ok(!receipt.with(phase).allowsManualStart());ok(h.equals(original));
  ok(review(baseline,artifacts().replace("tx=absent","tx=present"),true,TARGET,false)==null);
  ok(review(baseline,artifacts().replace(OP,"4".repeat(32)),true,TARGET,false)==null);
  ok(review(baseline,artifacts(),false,TARGET,false)==null);
  ok(review(baseline,artifacts().replace("history=absent","history=complete_other_"+"7".repeat(32)),true,TARGET,false)==StoreOperationState.Phase.BASELINE_INTACT);
  ok(review(baseline,artifacts().replace("history=absent","history=complete_other_"+OP),true,TARGET,false)==null);
  ok(review(baseline,artifacts().replace("history=absent","history=present"),true,TARGET,false)==null);
  ok(review(check(h,false,"BASELINE"),artifacts(),true,TARGET,false)==null);
  ok(review(check(h,true,"MIXED_OR_DIFFERENT"),artifacts(),true,TARGET,false)==null);
  ok(review(baseline,artifacts(),true,"other|SHA256:other",false)==null);
  ok(review(baseline,artifacts(),true,"other|SHA256:other",true)==StoreOperationState.Phase.BASELINE_INTACT);
  ok(review(baseline,artifacts(),true,"other|SHA256:original",false)==StoreOperationState.Phase.BASELINE_INTACT);
  ok(StoreHistory.reviewedPhase(baseline,artifacts(),true,receipt,"5".repeat(64),TARGET,false)==StoreOperationState.Phase.BASELINE_INTACT);
  ok(StoreHistory.reviewedPhase(baseline,artifacts(),false,receipt,"5".repeat(64),TARGET,false)==null);
  StoreOperationState bluetooth=new StoreOperationState(receipt.phase,OP,KIT,"BT:"+"6".repeat(64));
  ok(StoreHistory.reviewedPhase(baseline,artifacts(),true,bluetooth,KIT,TARGET,true)==null);
  h.put("store-unload-attempt.content",h.get("store-unload-attempt.content").replace("262200","invalid"));
  ok(review(baseline,artifacts(),true,TARGET,false)==null);h=history();
  h.put("store-unload-attempt.content",h.get("store-unload-attempt.content").replace("404a6939f90acd3e57aa27887cc71cd46205afbc4fdf164395aeb401b0f21abd",StoreBaseline.HASHES.get("libNpmManager.so")));
  ok(review(check(h,true,"BASELINE"),artifacts(),true,TARGET,false)==null);h=history();
  h.put("store-unload-attempt.content",h.get("store-unload-attempt.content").replace("40dc2a49ba6145e8f928514d3b5b56ce407ede15f38924f7dbb1f2c38424e8e9",StoreBaseline.HASHES.get("bootstrap.npm")).replace("404a6939f90acd3e57aa27887cc71cd46205afbc4fdf164395aeb401b0f21abd",StoreBaseline.HASHES.get("libNpmManager.so")));
  ok(review(check(h,true,"BASELINE"),artifacts(),true,TARGET,false)==StoreOperationState.Phase.BASELINE_INTACT);h=history();
  h.put("store-install-attempt.content",h.get("store-install-attempt.content").replace("3".repeat(32),OP));
  ok(review(check(h,true,"BASELINE"),artifacts(),true,TARGET,false)==null);
  h=history();String trial=h.get("boot-trial.content");
  h.put("boot-trial.content",trial.replace(StoreBaseline.HASHES.get("libNpmManager.so"),StoreBaseline.RECENT.get("libNpmManager.so")));
  h.put("store-install-attempt.content",h.get("store-install-attempt.content").replace(StoreBaseline.HASHES.get("bootstrap.npm"),StoreBaseline.RECENT.get("bootstrap.npm")));
  ok(review(check(h,true,"BASELINE"),artifacts(),true,TARGET,false)==StoreOperationState.Phase.BASELINE_INTACT);
  h.put("store-unload-attempt.content",h.get("store-unload-attempt.content").replace("40dc2a49ba6145e8f928514d3b5b56ce407ede15f38924f7dbb1f2c38424e8e9",StoreBaseline.RECENT.get("bootstrap.npm")).replace("404a6939f90acd3e57aa27887cc71cd46205afbc4fdf164395aeb401b0f21abd",StoreBaseline.RECENT.get("libNpmManager.so")));
  ok(review(check(h,true,"BASELINE"),artifacts(),true,TARGET,false)==StoreOperationState.Phase.BASELINE_INTACT);
  h.put("store-install-attempt.content",h.get("store-install-attempt.content").replace(StoreBaseline.RECENT.get("bootstrap.npm"),StoreBaseline.HASHES.get("bootstrap.npm")));
  ok(review(check(h,true,"BASELINE"),artifacts(),true,TARGET,false)==null);
  h.put("boot-trial.content",trial.replace(StoreBaseline.HASHES.get("libNpmManager.so"),"9".repeat(64)));
  ok(review(check(h,true,"BASELINE"),artifacts(),true,TARGET,false)==null);
  StoreVerification.Result current=new StoreVerification.Result(true,"CURRENT",true,Map.of());
  ok(StoreHistory.reviewedPhase(current,artifacts(),true,receipt,"5".repeat(64),TARGET,false)==null);
  phase=review(current,"unavailable",false,TARGET,false);
  ok(phase==StoreOperationState.Phase.FILES_CHECKED_START_UNKNOWN);ok(receipt.with(phase).blocksInstall());ok(receipt.with(phase).allowsManualStart());
  System.out.println(count+" reconciliation cases passed");
 }
}
class StoreVerification {
 record Result(boolean filesConfirmed,String kitState,boolean recoveryClear,Map<String,String> history){boolean baselineIntact(){return kitState.equals("BASELINE");}}
}
class QnxReadCommands {
 static final String[] HISTORY_NAMES={"store-unload-attempt","store-unload-ack","store-unload-result","store-install-attempt","boot-trial","boot-attempt","hmi-attempt","device.conf"};
}
'''


class StoreReconciliationTests(unittest.TestCase):
    def test_logged_predecessor_and_unresolved_artifacts(self):
        with tempfile.TemporaryDirectory(prefix="nbt-reconciliation-") as directory:
            driver = Path(directory) / "ReconciliationDriver.java"
            driver.write_text(DRIVER, encoding="utf-8")
            sources = [JAVA / (name + ".java") for name in
                       ("StoreHistory", "StoreBaseline", "StoreOperationState", "StoreReviewTarget")]
            subprocess.run(["javac", "--release", "17", "-encoding", "UTF-8", "-d", directory,
                            str(driver), *map(str, sources)], check=True, timeout=30)
            subprocess.run(["java", "-cp", directory, "dev.nbt.workbench.ReconciliationDriver"],
                           check=True, timeout=10)


if __name__ == "__main__":
    unittest.main()
