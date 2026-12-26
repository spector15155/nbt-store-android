"""Retained-work and package/receipt regression tests. No Android, network or HU."""
from pathlib import Path
import subprocess
import tempfile

ROOT = Path(__file__).resolve().parents[1]
JAVA = ROOT / "app/src/main/java/dev/nbt/workbench"

DRIVER = r'''
package dev.nbt.workbench;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

public final class UxOperationTest {
 static int cases;
 static void ok(boolean value,String name){if(!value)throw new AssertionError(name);cases++;System.out.println("PASS "+name);}
 static void pump(BlockingQueue<Runnable> events,java.util.function.BooleanSupplier until)throws Exception{long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(10);while(!until.getAsBoolean()){Runnable r=events.poll(100,TimeUnit.MILLISECONDS);if(r!=null)r.run();if(System.nanoTime()>deadline)throw new AssertionError("Event deadline");}}
 static long entries(Path p)throws Exception{try(var stream=Files.list(p)){return stream.count();}}
 public static void main(String[] args)throws Exception{
  BlockingQueue<Runnable> events=new LinkedBlockingQueue<>();RetainedTask task=new RetainedTask(events::add);
  ok(new RetainedTask.Snapshot(false,"Sync",null,false).message().isEmpty(),"empty task result");
  ok(new RetainedTask.Snapshot(false,"Sync","null",false).message().isEmpty(),"literal null result");
  ok(new RetainedTask.Snapshot(false,"Sync",null,true).message().contains("failed"),"missing failure reason");
  AtomicInteger jobs=new AtomicInteger(),continuations=new AtomicInteger(),newResults=new AtomicInteger();CountDownLatch entered=new CountDownLatch(1),release=new CountDownLatch(1);
  Object oldView=new Object(),newView=new Object();task.attach(oldView,s->{});
  ok(task.start("Install",()->{jobs.incrementAndGet();entered.countDown();release.await();return "acknowledged";},continuations::incrementAndGet),"start one job");
  if(!entered.await(5,TimeUnit.SECONDS))throw new AssertionError("Job did not start");
  ok(!task.start("Duplicate",()->"unsafe",null),"double tap cannot enqueue another mutation");
  task.detach(oldView);task.attach(newView,s->{if(!s.busy()&&"acknowledged".equals(s.message()))newResults.incrementAndGet();});
  ok(task.snapshot().busy(),"reattached view sees in-progress work");release.countDown();pump(events,()->!task.snapshot().busy());
  ok(jobs.get()==1&&newResults.get()==1,"view replacement receives one result without restarting job");
  ok(continuations.get()==0,"old confirmation continuation is not replayed after replacement");
  task.start("Failure",()->{throw new IOException("response lost");},continuations::incrementAndGet);pump(events,()->!task.snapshot().busy());
  ok(task.snapshot().failed()&&task.snapshot().message().contains("response lost")&&continuations.get()==0,"failure preserves unknown result without success continuation");
  task.close();
  String id="a".repeat(32),kit=Files.readString(Path.of(args[1])).trim();
  StoreOperationState state=new StoreOperationState(StoreOperationState.Phase.MAY_HAVE_RUN,id,kit,"10.0.0.1:22|SHA256:key");
  ok(StoreOperationState.decode(state.encode()).blocksInstall(),"process-death receipt still blocks new installation");
  ok(StoreOperationState.decode("broken").blocksInstall(),"malformed receipt fails closed");
  ok(!state.allowsManualStart(),"unknown completion denies manual start");
  StoreOperationState checked=state.with(StoreOperationState.Phase.FILES_CHECKED_START_UNKNOWN);
  ok(checked.blocksInstall()&&checked.allowsManualStart(),"file-only reconciliation cannot authorize reinstall or claim launch success");
  ok(!state.with(StoreOperationState.Phase.FAILED_BEFORE_EXECUTION).blocksInstall(),"failure before native execution permits explicit new attempt");
  ok(!state.with(StoreOperationState.Phase.REJECTED_BEFORE_PUBLICATION).blocksInstall(),"read-only rejection permits new explicit precheck");
  ok(!state.with(StoreOperationState.Phase.BASELINE_INTACT).blocksInstall()&&!state.with(StoreOperationState.Phase.BASELINE_INTACT).allowsManualStart(),"intact baseline permits update precheck but never launches old library");
  ok(!state.with(StoreOperationState.Phase.COMPLETE).blocksInstall(),"confirmed completion is distinct from unknown");
  StoreOperationState unrelated=new StoreOperationState(StoreOperationState.Phase.PREPARING,"b".repeat(32),kit,state.target);
  ok(!state.canReplaceWith(unrelated),"another transport cannot overwrite an unresolved receipt");
  ok(state.canReplaceWith(state.with(StoreOperationState.Phase.COMPLETE)),"same operation may save its confirmed response");
  ok(!checked.canReplaceWith(unrelated),"read-only file confirmation cannot authorize a new installation");
  ok(checked.canReplaceWith(unrelated.with(StoreOperationState.Phase.MAY_HAVE_RUN)),"reviewed exact target may record a separate explicit guarded start");
  android.content.Context context=new android.content.Context();StoreOperationJournal journal=new StoreOperationJournal(context);journal.save(state);
  context.getSharedPreferences("store-operation-state",0).fail=true;
  try{journal.save(state.with(StoreOperationState.Phase.COMPLETE));throw new AssertionError("Failed save accepted");}catch(IOException expected){}
  ok(journal.read().blocksInstall(),"failed disk save cannot expose an in-memory complete state");
  ok(new StoreOperationJournal(context).read().blocksInstall(),"persistence failure blocks every screen instance");
  context.getSharedPreferences("store-operation-state",0).fail=false;journal.save(checked);
  ok(journal.read().phase==StoreOperationState.Phase.FILES_CHECKED_START_UNKNOWN,"successful reconciliation save preserves launch uncertainty");
  try{journal.save(unrelated);throw new AssertionError("Concurrent install accepted");}catch(IOException expected){ok(true,"journal rejects a new install while reviewed launch is unknown");}
  journal.save(unrelated.with(StoreOperationState.Phase.MAY_HAVE_RUN));
  try{journal.save(state.with(StoreOperationState.Phase.COMPLETE));throw new AssertionError("Late response replaced newer operation");}catch(IOException expected){ok(journal.read().operation.equals(unrelated.operation),"late response cannot erase a newer operation");}
  android.content.Context legacy=new android.content.Context();legacy.getSharedPreferences("MainActivity",0).edit().putString("store_install_receipt","UNCONFIRMED\nlegacy operation").commit();
  ok(new StoreOperationJournal(legacy).read().blocksInstall(),"legacy unconfirmed receipt migrates without being cleared");
  String actualLegacy="UNCONFIRMED\noperation=735565bf6792426894d43c7a504d4b80\nkit="+kit;
  android.content.Context old=new android.content.Context();old.getSharedPreferences("MainActivity",0).edit().putString("store_install_receipt",actualLegacy).commit();
  old.getSharedPreferences("store-operation-state",0).edit().putString("state",new StoreOperationState(StoreOperationState.Phase.MAY_HAVE_RUN,"","","").encode()).commit();
  StoreOperationJournal recovered=new StoreOperationJournal(old);StoreOperationState recoveredState=recovered.read();
  ok(recoveredState.operation.equals("735565bf6792426894d43c7a504d4b80")&&recoveredState.kit.equals(kit)&&recoveredState.blocksInstall(),"real legacy operation ID and kit are recovered without clearing unknown completion");
  ok(old.getSharedPreferences("store-operation-state",0).getString("legacy_receipt","").equals(actualLegacy),"original legacy receipt is preserved");
  var reviewed=new StoreOperationState(StoreOperationState.Phase.BASELINE_INTACT,recoveredState.operation,kit,"new-entry|SHA256:new");
  old.getSharedPreferences("store-operation-state",0).fail=true;
  try{recovered.saveReview(recoveredState,reviewed);throw new AssertionError("Failed review save accepted");}catch(IOException expected){ok(recovered.read().blocksInstall(),"failed review persistence preserves the original blocking receipt");}
  old.getSharedPreferences("store-operation-state",0).fail=false;recovered.saveReview(recoveredState,reviewed);
  ok(!recovered.read().blocksInstall()&&old.getSharedPreferences("store-operation-state",0).getString("review_previous_state","").equals(recoveredState.encode()),"review archives old target before saving qualified new target");
  try{recovered.saveReview(recoveredState,reviewed);throw new AssertionError("Stale review accepted");}catch(IOException expected){ok(true,"stale review cannot overwrite a newer receipt");}
  android.content.Context broken=new android.content.Context();broken.getSharedPreferences("MainActivity",0).edit().putString("store_install_receipt",actualLegacy).commit();broken.getSharedPreferences("store-operation-state",0).edit().putString("state","unrelated corrupt state").commit();
  ok(new StoreOperationJournal(broken).read().operation.isEmpty(),"unrelated corrupt state cannot be replaced with a stale legacy receipt");
  var target=new StoreOperationState(StoreOperationState.Phase.MAY_HAVE_RUN,id,kit,"10.89.71.164:22|SHA256:original");
  ok(StoreReviewTarget.canAssociate(target,"10.89.71.231:22|SHA256:original",false),"address change with same verified key supports review");
  ok(!StoreReviewTarget.canAssociate(target,"10.89.71.231:22|SHA256:omap",false),"different node key does not silently associate the old operation");
  ok(StoreReviewTarget.canAssociate(target,"10.89.71.231:22|SHA256:omap",true),"explicit same-vehicle decision permits evidence-based review on another entry");
  ok(!StoreReviewTarget.canAssociate(new StoreOperationState(StoreOperationState.Phase.MAY_HAVE_RUN,id,kit,"BT:other"),"new|key",true),"Bluetooth receipt cannot be rebound as an ENET operation");
  ok(StoreReviewTarget.legacy(actualLegacy+"\nkit="+kit)==null,"duplicate legacy fields are refused");
  Path cache=Files.createDirectory(Path.of(args[2]).resolve("packages"));
  StorePackageSelection.Selected selected;try(InputStream in=Files.newInputStream(Path.of(args[0]))){selected=StorePackageSelection.importZip(in,cache.toFile(),kit);}
  long first=entries(cache);
  try(InputStream in=Files.newInputStream(Path.of(args[0]))){var again=StorePackageSelection.importZip(in,cache.toFile(),kit);ok(again.archive().equals(selected.archive())&&again.bundle().directory().equals(selected.bundle().directory())&&entries(cache)==first,"repeated selection reuses checked archive and extracted kit");}
  try(InputStream in=Files.newInputStream(Path.of(args[0]))){StorePackageSelection.importZip(in,cache.toFile(),"0".repeat(64));throw new AssertionError("Unsupported accepted");}catch(IOException expected){ok(entries(cache)==first,"unsupported ZIP leaves previous selection and no temporary copy");}
  try{StorePackageSelection.importZip(new ByteArrayInputStream(new byte[]{1,2,3}),cache.toFile(),kit);throw new AssertionError("Corrupt accepted");}catch(IOException expected){ok(entries(cache)==first,"corrupt ZIP leaves previous selection and no temporary copy");}
  ok(Arrays.equals(Files.readAllBytes(Path.of(args[0])),Files.readAllBytes(selected.archive().toPath())),"selected original ZIP bytes are unchanged");
  File quota=cache.resolve("selected-"+"f".repeat(64)+".zip").toFile();try(RandomAccessFile f=new RandomAccessFile(quota,"rw")){f.setLength(64L*1024*1024);}
  try(InputStream in=new SequenceInputStream(Files.newInputStream(Path.of(args[0])),new ByteArrayInputStream(new byte[]{0}))){StorePackageSelection.importZip(in,cache.toFile(),kit);throw new AssertionError("Quota ignored");}catch(IOException expected){ok(entries(cache)==first+1,"private storage bound rejects another ZIP without losing the selection or leaking staging");}finally{Files.delete(quota.toPath());}
  try{StoreKitSupport.read(new ByteArrayInputStream((kit+"x").getBytes()));throw new AssertionError("Bad pin accepted");}catch(IOException expected){ok(true,"malformed installer pin rejected");}
  System.out.println(cases+" UX operation cases passed");
 }
}
'''


def main():
    with tempfile.TemporaryDirectory(prefix="nbt-ux-state-") as tmp:
        folder = Path(tmp)
        driver = folder / "UxOperationTest.java"
        driver.write_text(DRIVER, encoding="utf-8")
        stub = folder / "android/content"
        stub.mkdir(parents=True)
        (stub / "Context.java").write_text('package android.content; public class Context { public static final int MODE_PRIVATE=0; private final java.util.Map<String,SharedPreferences> prefs=new java.util.HashMap<>(); public SharedPreferences getSharedPreferences(String n,int mode){return prefs.computeIfAbsent(n,k->new SharedPreferences());}}', encoding="utf-8")
        (stub / "SharedPreferences.java").write_text('package android.content; public class SharedPreferences { public boolean fail; private final java.util.Map<String,String> data=new java.util.HashMap<>(); public boolean contains(String k){return data.containsKey(k);} public String getString(String k,String d){return data.getOrDefault(k,d);} public long getLong(String k,long d){return Long.parseLong(getString(k,Long.toString(d)));} public Editor edit(){return new Editor();} public class Editor { private final java.util.Map<String,String> changes=new java.util.HashMap<>(); public Editor putLong(String k,long v){return putString(k,Long.toString(v));} public Editor putString(String k,String v){changes.put(k,v);return this;} public boolean commit(){data.putAll(changes);return !fail;}}}', encoding="utf-8")
        names = ["RetainedTask", "StoreActionSummary", "StoreOperationState", "StoreOperationJournal", "StoreReviewTarget", "StoreKitSupport", "StorePackageSelection", "ManagerBundle", "QnxReadCommands"]
        subprocess.run(["javac", "-encoding", "UTF-8", "-d", str(folder), str(driver), *map(str,stub.glob("*.java")), *[str(JAVA / (n + ".java")) for n in names]], check=True)
        import os, zipfile
        assets = ROOT / "app/src/main/assets"
        if os.environ.get("NBT_COMPONENTS"):
            with zipfile.ZipFile(os.environ["NBT_COMPONENTS"]) as components:
                for name in ("store/manager.zip", "store-install/kit.sha256"):
                    components.extract(name, folder)
            assets = folder
        subprocess.run(["java", "-cp", str(folder), "dev.nbt.workbench.UxOperationTest", str(assets / "store/manager.zip"), str(assets / "store-install/kit.sha256"), str(folder)], check=True)


if __name__ == "__main__":
    main()
