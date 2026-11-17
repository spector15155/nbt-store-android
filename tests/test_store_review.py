"""Read-only reconciliation and precheck framing; no Android, network or HU."""
from pathlib import Path
import subprocess
import tempfile
import unittest

ROOT=Path(__file__).resolve().parents[1]
JAVA=ROOT/'app/src/main/java/dev/nbt/workbench'
DRIVER=r'''
package dev.nbt.workbench;
import java.util.*;
public class ReviewDriver {
 static void ok(boolean b){if(!b)throw new AssertionError();}
 public static void main(String[] a)throws Exception{
  String fp="fbf96a078cfb92ba1dccdd0e1ac98565651a40890ee45450e3fea74df82408f2",kit="a".repeat(64),op="b".repeat(32);
  var receipt=new StoreOperationState(StoreOperationState.Phase.MAY_HAVE_RUN,op,kit,"key");
  Map<String,String> h=new LinkedHashMap<>();for(String n:QnxReadCommands.HISTORY_NAMES)h.put(n,"absent");
  h.put("device.conf.content","NBTPM-DEVICE-1 "+fp+" deny-local-packages\n");
  h.put("boot-trial.content",fp+"\n"+StoreBaseline.HASHES.get("NpmManager.manifest")+"\n"+StoreBaseline.HASHES.get("libNpmManager.so")+"\n");
  h.put("hmi-attempt.content",fp+"\n");h.put("boot-attempt.content","NBTPM-BOOT-ATTEMPT-1 "+fp+" 123\n");
  h.put("store-unload-attempt.content","NBTPM-STORE-UNLOAD-1\n"+fp+"\n"+StoreBaseline.HASHES.get("bootstrap.npm")+"\n"+StoreBaseline.HASHES.get("libNpmManager.so")+"\n123\n1000000000\n");
  for(String k:new ArrayList<>(h.keySet()))if(k.endsWith(".content"))h.put(k.replace(".content",""),"present");
  String artifacts="NBTPM-STORE-ARTIFACTS-1\noperation="+op+"\nkit="+kit+"\ntx=absent\nhistory=absent\nEND-NBTPM-STORE-ARTIFACTS\n";
  var check=new StoreVerification.Result("","",false,"BASELINE",true,h);
  ok(StoreHistory.baselineBeforePublication(check,artifacts,receipt));
  for(String old:new String[]{op,kit,"tx=absent","history=absent"})ok(!StoreHistory.baselineBeforePublication(check,artifacts.replace(old,"unexpected"),receipt));
  ok(!StoreHistory.baselineBeforePublication(new StoreVerification.Result("","",false,"MIXED",true,h),artifacts,receipt));
  ok(!StoreHistory.baselineBeforePublication(new StoreVerification.Result("","",false,"BASELINE",false,h),artifacts,receipt));
  for(String name:QnxReadCommands.HISTORY_NAMES){String prior=h.put(name,"unavailable");ok(!StoreHistory.baselineBeforePublication(check,artifacts,receipt));h.put(name,prior);}
  h.put("store-unload-result","present");h.put("store-unload-result.content","NBTPM-STORE-UNLOAD-RESULT-1\nunconfirmed\n1000\n120\n");
  ok(!StoreHistory.baselineBeforePublication(check,artifacts,receipt));
  h.put("store-unload-ack","present");h.put("store-unload-ack.content","NBTPM-STORE-UNLOAD-ACK-1\n");ok(StoreHistory.baselineBeforePublication(check,artifacts,receipt));
  h.put("store-unload-result.content","NBTPM-STORE-UNLOAD-RESULT-1\nunmapped\n1001\n120\n");ok(!StoreHistory.baselineBeforePublication(check,artifacts,receipt));
  StringBuilder frame=new StringBuilder("NBTPM-STORE-HISTORY-1\n");
  for(String n:QnxReadCommands.HISTORY_NAMES)frame.append("item=").append(n).append("\nstate=absent\n");frame.append("END-NBTPM-STORE-HISTORY\n");
  ok(StoreHistory.parse(frame.toString()).size()==8);
  for(String bad:new String[]{frame+"trailing",frame.toString().replace("item=boot-trial","item=boot-attempt"),frame.toString().replace("state=absent","state=unknown")})try{StoreHistory.parse(bad);throw new AssertionError();}catch(java.io.IOException expected){}
  try{StoreHistory.parse(frame.toString().replace("state=absent\n","state=present\nBEGIN-CONTENT\n"+"x".repeat(4097)+"\nEND-CONTENT\n"));throw new AssertionError();}catch(java.io.IOException expected){}
  String review="NBTPM-STORE-REVIEW-1\nstatus=ready\nkit_digest="+kit+"\nhmi_pid=123\nhmi_start_ns=1000000000\nhistorical_unload=1\npersistent_writes=0\nruntime_requests=0\nreason=\nEND-NBTPM-STORE-REVIEW\n";
  ok(StoreReview.parse(review,kit,123).get("status").equals("ready"));
  for(String bad:new String[]{review.replace("hmi_pid=123","hmi_pid=124"),review.replace(kit,"0".repeat(64)),review.replace("persistent_writes=0","persistent_writes=1"),review.replace("runtime_requests=0","runtime_requests=1"),review.replace("hmi_start_ns=1000000000","hmi_start_ns=0"),review+"trailing"})try{StoreReview.parse(bad,kit,123);throw new AssertionError();}catch(java.io.IOException expected){}
  System.out.println("Read-only review and reconciliation cases passed");
 }
}
'''

class ReviewTests(unittest.TestCase):
 def test_review_and_reconciliation_fail_closed(self):
  with tempfile.TemporaryDirectory() as directory:
   root=Path(directory);driver=root/'ReviewDriver.java';driver.write_text(DRIVER,encoding='utf-8')
   # The production collector is compiled with its existing read-only SSH double.
   import test_store_verification as verification
   stub=root/'VerificationDriver.java';stub.write_text(verification.STUBS,encoding='utf-8')
   names=['StoreReview','StoreHistory','StoreBaseline','StoreOperationState','StoreVerification','QnxReadCommands','MemorySummary']
   run=subprocess.run(['javac','-encoding','UTF-8','-d',directory,str(driver),str(stub),*[str(JAVA/(n+'.java')) for n in names]],capture_output=True,text=True)
   self.assertEqual(run.returncode,0,run.stderr)
   run=subprocess.run(['java','-cp',directory,'dev.nbt.workbench.ReviewDriver'],capture_output=True,text=True)
   self.assertEqual(run.returncode,0,run.stderr)

if __name__=='__main__':unittest.main()
