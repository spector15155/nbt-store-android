package dev.nbt.workbench;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

/** Catalog launcher. All vehicle operations use the enrolled TLS service; no implicit startup. */
public final class CompanionActivity extends Activity implements CompanionScreen.Listener {
    private static final int EXPORT_OWNER=508,IMPORT_OWNER=507;
    private static final int SAVE_LOG=502,SAVE_LAST=505, BLUETOOTH_PERMISSION=503, PICK_NBTPKG=504, PICK_RELEASE=506;
    private static final String PREFS="nbt_companion_activity";
    private CompanionSession session;
    private ExecutorService worker;
    private final Handler main=new Handler(Looper.getMainLooper());
    private final Runnable freshnessTick=this::checkConnectionFreshness;
    private CompanionScreen screen;
    private boolean installAgentAfterPermission;
    private boolean chooseHuAfterPermission;
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        session=(CompanionSession)getLastNonConfigurationInstance();boolean reattached=session!=null;
        if(session==null)session=new CompanionSession();EnetWorkspace.acquire(session.enetOwner);worker=session.task.executor;
        session.owner=new java.lang.ref.WeakReference<>(this);

        session.sessionLog=SessionLog.open(getFilesDir(),appVersion());
        if(session.catalog==null)session.catalog=new CatalogRepository();
        session.selectedAddress=getPreferences(MODE_PRIVATE).getString("selected_hu_address",null);
        PendingReceipt.migrate(prefs());
        if(!reattached)loadLease();
        screen=new CompanionScreen(this,this);
        screen.setUnstable(unstable());
        screen.setPluginChannel(repositories());
        setContentView(screen.getView());
        screen.setHeadUnit(getPreferences(MODE_PRIVATE).getString("selected_hu_name",""));
        screen.setConnection("Bluetooth is not connected",false,true);
        SharedPreferences settings=prefs();
        GitHubLimit.restore(settings.getLong("github_api_reset",0L),
                until->settings.edit().putLong("github_api_reset",until).apply());
        restoreInternetProxy();
        if(state!=null){int tab=state.getInt("store_tab",0);if(tab==1)screen.showInstall();else if(tab==2)screen.showLab();else if(tab==3)screen.showDebug();}
        prepareEnet();
        screen.setAgentState(session.lease!=null&&!session.lease.expired(),session.lease==null?"":leaseExpiry(session.lease));
        session.sessionLog.record("LIFECYCLE","Companion attached","controller="+session.id+" retained="+reattached+" busy="+session.task.snapshot().busy()+". No implicit agent startup or connection.");
        String savedArchive=state==null?null:state.getString("store_archive_path");
        session.task.attach(this,this::renderTask);
        if(!reattached){
            if(savedArchive!=null && state.getBoolean("local_store",false))session.deferredArchive=savedArchive;
            worker.execute(()->{
                try{
                    UpdateProvider.cleanupInstalled(this);
                    NativeRelease cached=restoreComponents();
                    if(cached!=null)postCurrent(current->{
                        if(cached==NativeRelease.current()){
                            current.showRelease(cached,false);
                            current.renderSession();
                        }
                    });
                }catch(IOException error){
                    session.sessionLog.record("RELEASE","Cached components unavailable",safeMessage(error));
                }
            });
            renderSession();
            refreshCatalog(false);
        }
        else{renderSession();if(session.navigation!=null)screen.restoreNavigation(session.navigation);}
        if(state!=null&&!reattached)screen.restoreNavigation(state.getBundle("navigation"));
        if(state==null&&!reattached&&Intent.ACTION_VIEW.equals(getIntent().getAction())){
            Uri incoming=getIntent().getData();
            if(incoming!=null&&"content".equals(incoming.getScheme())&&incoming.getAuthority()!=null
                    && !incoming.getAuthority().equals(getPackageName()+".update")){
                verifyLocalPackage(incoming,true);
            }
        }
    }

    private static final int INSTALL_PERMISSION=620;
    private static final String ANDROID_CHANNEL="android_previews";
    private boolean androidPreviews(){return prefs().getBoolean(ANDROID_CHANNEL,false);}
    private String phoneVersion;
    private void renderAndroidUpdate(){
        if(phoneVersion==null)phoneVersion=appVersion();
        screen.androidUpdate(phoneVersion,androidPreviews(),session.androidNote,session.androidRelease);
    }

    @Override public void onAndroidChannel(boolean enabled){
        if(!session.taskBusy){
            prefs().edit().putBoolean(ANDROID_CHANNEL,enabled).apply();
            session.androidRelease=null;
            session.androidNote="";
        }
        renderAndroidUpdate();
    }

    @Override public void onAndroidCheck(){
        if(session.taskBusy)return;
        boolean previews=androidPreviews();
        String installed=appVersion().replaceFirst("-dev$","");
        session.androidRelease=null;
        session.androidNote="Checking GitHub...";
        runWorker("Checking Android updates",()->{
            try{
                AndroidRelease next=AndroidRelease.check(session.catalog,previews);
                if(next==null)session.androidNote=previews?"No Android releases available.":"No stable release yet.";
                else if(AndroidRelease.compare(next.version,installed)<=0)
                    session.androidNote="No newer "+(previews?"":"stable ")+"version available.";
                else{
                    session.androidRelease=next;
                    session.androidNote=(next.preview?"Pre-release ":"Stable ")+next.version+" available.";
                }
                return session.androidNote;
            }catch(Exception e){session.androidNote="Could not check GitHub. Try again.";throw e;}
        },null);
    }

    @Override public void onAndroidInstall(){
        AndroidRelease next=session.androidRelease;
        if(next==null || session.taskBusy || next.preview&&!androidPreviews())return;
        if(!getPackageManager().canRequestPackageInstalls()){
            try{
                startActivityForResult(new Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:"+getPackageName())),INSTALL_PERMISSION);
            }catch(RuntimeException e){screen.showMessage("Allow installation from NBT Store in Android settings.");}
            return;
        }
        session.androidNote="Downloading "+next.version+"...";
        runWorker("Downloading Android update",()->{
            File part=File.createTempFile("update-",".apk",getCacheDir());
            try{
                next.download(session.catalog,part);
                UpdateProvider.verify(this,part,next);
                java.nio.file.Files.move(part.toPath(),UpdateProvider.apk(this).toPath(),
                        java.nio.file.StandardCopyOption.ATOMIC_MOVE,java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                session.androidNote="Verified "+next.version+". Confirm installation in Android.";
                session.openInstaller=true;
                return session.androidNote;
            }catch(Exception e){session.androidNote="Update failed. "+safeMessage(e);throw e;}
            finally{part.delete();}
        },null);
    }

    private void showAndroidInstaller(){
        WorkbenchSession wired=EnetWorkspace.peek();
        if(session.task.snapshot().busy() || (wired!=null && (wired.busy || wired.task.snapshot().busy() || wired.activeUnlock!=null))){
            screen.showMessage("Finish the current operation before updating the app.");
            return;
        }
        // Package replacement may terminate the process without calling onDestroy.
        if(wired!=null){
            wired.unlockGeneration++;
            wired.ssh.close();
            wired.sshNetwork=null;
            session.sessionLog.record("ENET","Session closed","Opening Android package installer");
            renderSession();
        }
        Intent intent=new Intent(Intent.ACTION_VIEW).setDataAndType(UpdateProvider.uri(this),UpdateProvider.MIME)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try{startActivity(intent);}
        catch(RuntimeException e){screen.showMessage("Android could not open the package installer.");}
    }

    private boolean unstable(){return prefs().getBoolean("unstable_releases",false);}
    private String previewKey(NativeRelease release){return "pre_release_"+release.hash;}
    private void markChannel(NativeRelease release,boolean preview){
        release.preview=preview;
        prefs().edit().putBoolean(previewKey(release),preview).apply();
    }

    @Override public void onUnstable(boolean enabled){
        if(session.taskBusy){screen.setUnstable(unstable());return;}
        prefs().edit().putBoolean("unstable_releases",enabled).apply();
        session.channelRevision++;
        session.releaseChecked=false;
        session.latestRelease=null;
        screen.setUnstable(enabled);
        renderSession();
        checkKitRelease();
        NativeRelease current=NativeRelease.current();
        screen.showMessage(enabled?"Stable and pre-release builds enabled.":
                current!=null && current.preview?"Stable only. Download stable to replace the saved pre-release.":"Stable releases only.");
    }

    private void showRelease(NativeRelease release,boolean reset){
        if(release!=null)release.preview=release.independent?release.agent.endsWith("-dev")||release.store.endsWith("-dev"):prefs().getBoolean(previewKey(release),false);
        if(reset){
            session.storeBundle=null;
            session.storeArchive=null;
            session.selectionError="";
            WorkbenchSession wired=EnetWorkspace.peek();
            if(wired!=null){wired.managerBundle=null;wired.selectedArchive=null;}
        }
        if(release==null){
            session.bundledVersion=session.bundledAgentVersion=session.bundledDigest="";
            session.storeVersion=session.deferredArchive==null?"":"Local ZIP";
            return;
        }
        session.bundledVersion=release.store;
        session.bundledAgentVersion=release.agent;
        session.bundledDigest=release.kit;
        session.storeVersion=session.deferredArchive==null?release.store:"Local ZIP";
    }

    private NativeRelease useComponents(SystemPackage part)throws IOException{
        try(InputStream core=getResources().openRawResource(R.raw.nbt_core);
            InputStream store=getResources().openRawResource(R.raw.nbt_store_hmi)){
            return NativeRelease.components(getFilesDir(),core,store,part);
        }
    }

    private NativeRelease restoreComponents()throws IOException{
        try{
            NativeRelease cached=NativeRelease.restore(getFilesDir());
            if(cached!=null)return cached;
        }catch(IOException damaged){
            session.sessionLog.record("RELEASE","Using offline components",safeMessage(damaged));
        }
        return useComponents(null);
    }

    private boolean needRelease(java.util.function.Consumer<CompanionActivity> resume){
        if(NativeRelease.current()!=null){
            if(session.bundledDigest.isEmpty())showRelease(NativeRelease.current(),false);
            return false;
        }
        if(!session.taskBusy){
            session.afterRelease=current->{
                current.showRelease(NativeRelease.current(),true);
                resume.accept(current);
            };
            runWorker("Checking offline components",()->{restoreComponents();return null;},null);
        }
        return true;
    }

    @Override public void onManageOpened(){
        if(session.kitChecking)return;
        long age=android.os.SystemClock.elapsedRealtime()-session.releaseCheckedAt;
        if(session.releaseChecked && age>=0 && age<GitHubLimit.REFRESH_MS)return;
        checkKitRelease();
    }

    @Override public void onRefreshComponents(){
        refreshFailed=false;
        session.channelRevision++;
        checkKitRelease();
        if(EnetWorkspace.connected() || session.bluetooth!=null&&session.bluetooth.isConnected())onReadHuOverview();
        waitForRefresh(true);
    }

    private static String githubMessage(String fallback){
        String limit=GitHubLimit.notice("api.github.com");
        return limit.isEmpty()?fallback:limit;
    }

    private void checkKitRelease(){
        if(NativeRelease.current()!=null && NativeRelease.current().independent){
            session.releaseChecked=true;
            session.releaseCheckedAt=android.os.SystemClock.elapsedRealtime();
            session.latestRelease=null;
            screen.setKitNotice("");
            return;
        }
        session.releaseCheckedAt=android.os.SystemClock.elapsedRealtime();
        session.releaseChecked=true;
        session.kitChecking=true;
        session.kitCheckFailed=false;
        screen.setKitNotice("Checking releases...");
        final boolean includePreviews=unstable();
        final int revision=session.channelRevision;
        session.catalogWorker.execute(()->{
            try{
                ReleaseChannel candidate=ReleaseChannel.resolve(includePreviews);
                NativeRelease latest=NativeRelease.latest(candidate.tag,candidate.preview);
                postCurrent(current->{
                    if(revision!=session.channelRevision)return;
                    NativeRelease active=NativeRelease.current();
                    if(active!=null && active.hash.equals(latest.hash) && active.version.equals(latest.version)){
                        markChannel(active,latest.preview);
                    }
                    session.latestRelease=latest;
                    current.screen.setKitNotice("");
                    current.renderSession();
                });
            }catch(IOException unavailable){
                session.sessionLog.record("RELEASE","Update check unavailable",safeMessage(unavailable));
                postCurrent(current->{
                    if(revision==session.channelRevision){
                        session.releaseChecked=false;
                        boolean noStable=!includePreviews&&"No public Store release found.".equals(unavailable.getMessage());
                        session.kitCheckFailed=!noStable;
                        current.screen.setKitNotice(noStable?"No stable release yet. Enable unstable releases to see pre-releases.":githubMessage("Could not check releases. Pull down to retry."));
                    }
                });
            }finally{
                postCurrent(current->{if(revision==session.channelRevision)session.kitChecking=false;});
            }
        });
    }

    @Override public void onDownloadRelease(){downloadRelease(null,null,null,null);}
    @Override public void onBluetoothUpgrade(boolean agent){
        NativeRelease target=session.latestRelease;
        BluetoothCompanion link=session.bluetooth;
        if(target==null || (target.preview&&!unstable()) || !target.newerThan(NativeRelease.current()) ||
                link==null || !link.isConnected() || EnetWorkspace.connected() || pendingInstall() ||
                session.deferredArchive!=null || session.taskBusy || session.task.snapshot().busy()){
            screen.showMessage("Refresh Manage HU before updating.");return;
        }
        if(agent && (link.storeOnly() || session.lease==null || !session.lease.persistent())){
            screen.showMessage("Agent updates require a permanent owner connection.");return;
        }
        BluetoothCompanion.Lease lease=session.lease;
        int revision=session.channelRevision;
        session.afterRelease=current->{
            NativeRelease saved=NativeRelease.current();
            current.showRelease(saved,true);
            current.renderSession();
            if(saved==null || !target.hash.equals(saved.hash) || revision!=session.channelRevision ||
                    link!=session.bluetooth || !link.isConnected() || session.lease!=lease ||
                    EnetWorkspace.connected() || current.pendingInstall()){
                current.screen.showMessage("Connection or release changed. Check Manage HU before updating.");return;
            }
            if(agent)current.updateBluetoothAgent();else current.onUpdateStore();
        };
        runWorker("Downloading "+target.version,()->{
            NativeRelease saved=NativeRelease.fetch(getFilesDir(),target,false);
            markChannel(saved,target.preview);
            return null;
        },null);
    }
    private boolean replaceableStoreUpload(PendingReceipt receipt){
        return pendingStore(receipt) && receipt.offer!=null &&
                CompanionReceiptState.canResumeTransfer(receipt.phase) &&
                !new StoreOperationJournal(getApplicationContext()).read().blocksInstall();
    }

    private boolean retireUpload(PendingReceipt upload){
        if(!PendingReceipt.sameState(upload,PendingReceipt.read(prefs())) || !replaceableStoreUpload(upload))return false;
        if(!prefs().edit().putString("superseded_store_upload",upload.offer.operation()).remove("receipt_operation").commit())return false;
        session.sessionLog.record("STORE","Replaced uncommitted upload",upload.offer.operation());
        return true;
    }

    private boolean pendingInstall(){
        PendingReceipt receipt=PendingReceipt.read(prefs());
        return receipt!=null&&!"COMPLETE".equals(receipt.phase)
                ||new StoreOperationJournal(getApplicationContext()).read().blocksInstall();
    }

    private boolean storageLocked(){
        WorkbenchSession wired=EnetWorkspace.peek();
        if(session.taskBusy||session.task.snapshot().busy()||session.catalogBusy||(wired!=null&&wired.busy)){
            screen.showMessage("Wait for the current task to finish.");return true;
        }
        if(pendingInstall() || PendingReceipt.hasPendingPlugin(prefs())){
            screen.showMessage("Finish the pending installation before removing downloads.");return true;
        }
        return false;
    }

    @Override public void onVersions(){
        DownloadDialog dialog=new DownloadDialog(this,"Choose a component","Open .nbtpkg",this::onPickNbtpkg);
        NativeRelease current=NativeRelease.current();
        for(String repo:List.of("nbt-core","nbt-store-hmi")){
            boolean core=repo.equals("nbt-core");
            Runnable open=()->componentVersions(repo,core?"NBT Core":"iDrive Store");
            dialog.row(core?"NBT Core":"iDrive Store",current==null?"Select version":"Selected "+(core?current.agent:current.store),open,"Versions",open);
        }
        dialog.row("Legacy releases","Saved downloads and .nbtkit files",this::legacyVersions,"Open",this::legacyVersions);
    }

    private void componentVersions(String repo,String title){
        boolean previews=unstable();
        DownloadDialog dialog=new DownloadDialog(this,title,"Open .nbtpkg",this::onPickNbtpkg);
        TextView status=dialog.note("Checking GitHub…");
        Runnable offline=()->loadComponent(repo,null);
        dialog.row("Included in this APK","Available offline",offline,"Use",offline);
        session.catalogWorker.execute(()->{
            try{
                List<ComponentRelease> releases=ComponentRelease.list(repo,previews);
                main.post(()->{
                    if(isDestroyed() || !dialog.dialog.isShowing())return;
                    status.setText(releases.isEmpty()?(previews?"No published versions.":"Enable pre-releases to see test versions."):"Choose a signed package.");
                    for(ComponentRelease r:releases){
                        Runnable get=()->loadComponent(repo,r);
                        dialog.row(r.tag(),r.preview()?"Pre-release":"Stable",get,"Download",get);
                    }
                });
            }catch(IOException e){main.post(()->status.setText("GitHub unavailable. You can use the offline version."));}
        });
    }

    private void loadComponent(String repo,ComponentRelease remote){
        if(session.taskBusy)return;
        runWorker("Checking signed component",()->{
            SystemPackage part;
            if(remote!=null)part=remote.fetch();
            else try(InputStream input=getResources().openRawResource(repo.equals("nbt-core")?R.raw.nbt_core:R.raw.nbt_store_hmi)){
                part=NativeRelease.verifySystem(input);
            }
            session.afterRelease=current->current.confirmSystemPackage(part);
            return null;
        },null);
    }

    private void legacyVersions(){
        boolean previews=unstable();
        DownloadDialog dialog=new DownloadDialog(this,"Store and agent","Import .nbtkit",this::onImportRelease);
        TextView status=dialog.note("Checking releases\u2026");
        worker.execute(()->{
            List<DownloadStorage.Item> kits=DownloadStorage.kits(getFilesDir());
            main.post(()->{
                if(isDestroyed()||!dialog.dialog.isShowing())return;
                for(DownloadStorage.Item item:kits){
                    if(item.kit==null)continue;
                    NativeRelease kit=item.kit;
                    dialog.row((kit.independent?"Core + Store":kit.version)+(item.selected()?" \u2713":""),
                            "Store "+kit.store+" \u00b7 Agent "+kit.agent+"\nOffline \u00b7 "+item.size(this),
                            ()->downloadRelease(item.files.get(0),null,null,null),"Delete",()->confirmRemoval(java.util.Collections.singletonList(item),false));
                }
            });
            session.catalogWorker.execute(()->{
                List<ReleaseChannel> remote=new ArrayList<>();
                try{remote.addAll(ReleaseChannel.versions(previews));}
                catch(IOException error){session.sessionLog.record("RELEASE","Cannot list versions",safeMessage(error));
                    main.post(()->status.setText(githubMessage("GitHub unavailable. Showing saved versions.")));return;}
                main.post(()->{
                    if(isDestroyed()||!dialog.dialog.isShowing())return;
                    status.setText(remote.isEmpty()?(previews?"No releases available.":"No stable releases. Enable unstable releases to see previews."):"Tap a version to use it for the next install.");
                    for(ReleaseChannel version:remote){
                        if(kits.stream().anyMatch(i->i.kit!=null&&version.tag.equals("v"+i.kit.version)))continue;
                        Runnable choose=()->downloadRelease(null,null,null,version);
                        dialog.row(version.tag.substring(1),version.preview?"Pre-release":"Stable",choose,"Download",choose);
                    }
                });
            });
        });
    }

    @Override public void onStorage(){showDownloads(null);}
    @Override public void onDeleteDownload(String key){showDownloads(key.substring(key.lastIndexOf('|')+1));}

    private void showDownloads(String digest){
        worker.execute(()->{
            List<DownloadStorage.Item> items=DownloadStorage.scan(this);
            main.post(()->{
                if(isDestroyed()||isFinishing())return;
                if(digest!=null){
                    items.removeIf(i->!i.key.equals(digest));
                    if(items.isEmpty()){forgetDownload(digest);renderSession();return;}
                    confirmRemoval(items,false);return;
                }
                long total=0;for(DownloadStorage.Item item:items)total+=item.bytes();
                DownloadDialog dialog=new DownloadDialog(this,"Storage","Clear downloads",
                        items.isEmpty()?null:()->confirmRemoval(items,true));
                dialog.note(items.isEmpty()?"No downloads on this phone.":android.text.format.Formatter.formatFileSize(this,total)+" on this phone");
                String group="";
                for(DownloadStorage.Item item:items){
                    if(!group.equals(item.group)){group=item.group;dialog.note(group).setTypeface(android.graphics.Typeface.DEFAULT_BOLD);}
                    dialog.row(item.label,item.size(this)+(item.selected()?" \u00b7 Selected":""),null,"Delete",
                            ()->confirmRemoval(java.util.Collections.singletonList(item),true));
                }
            });
        });
    }

    private void forgetDownload(String digest){
        session.downloads.keySet().removeIf(k->k.endsWith("|"+digest));
        if(session.nbtpkg!=null&&session.nbtpkg.sha256.equals(digest))session.nbtpkg=null;
    }

    private void confirmRemoval(List<DownloadStorage.Item> items,boolean storage){
        if(storageLocked())return;
        new StoreSheet(this).setTitle(items.size()==1?"Delete "+items.get(0).label+"?":"Clear downloads?")
                .setMessage("Only copies on this phone will be removed. Nothing changes on the HU.")
                .setNegativeButton("Cancel",null).setPositiveButton("Delete",(d,i)->{
                    if(storageLocked())return;
                    NativeRelease before=NativeRelease.current();
                    try{
                        for(DownloadStorage.Item item:items){
                            item.delete(prefs());forgetDownload(item.key);
                        }
                    }catch(IOException error){screen.showFailure("Could not remove all files. Check Storage.");}
                    if(before!=NativeRelease.current())showRelease(NativeRelease.current(),true);
                    renderSession();
                    if(storage)onStorage();
                }).show();
    }

    @Override public void onImportRelease(){
        if(session.taskBusy)return;
        Intent picker=new Intent(Intent.ACTION_OPEN_DOCUMENT);
        picker.addCategory(Intent.CATEGORY_OPENABLE);
        picker.setType("*/*");
        try{startActivityForResult(picker,PICK_RELEASE);}
        catch(android.content.ActivityNotFoundException e){screen.showMessage("No file picker available.");}
    }

    private void downloadRelease(File saved,Consumer<CompanionActivity> resume,Uri local,ReleaseChannel requested){
        WorkbenchSession wired=EnetWorkspace.peek();
        if(session.taskBusy || session.task.snapshot().busy() || (wired!=null&&wired.busy))return;
        PendingReceipt upload=PendingReceipt.read(prefs());
        // Selecting a signed release changes only the phone. A sent commit is reconciled at install time.
        boolean replaceUpload=resume==null && replaceableStoreUpload(upload);
        long generation=wired==null?-1:wired.ssh.generation();
        BluetoothCompanion link=session.bluetooth;
        session.afterRelease=current->{
            current.session.deferredArchive=null;
            current.showRelease(NativeRelease.current(),true);
            current.renderSession();
            if(resume==null)return;
            if(wired!=EnetWorkspace.peek() || (wired!=null&&generation!=wired.ssh.generation()) || link!=session.bluetooth){
                current.screen.showMessage("Connection changed. Try again.");
                return;
            }
            resume.accept(current);
        };
        final boolean includePreviews=unstable();
        runWorker(local!=null?"Verifying test release":saved!=null?"Checking saved download":"Getting Store components",()->{
            File dir=getFilesDir();
            NativeRelease release=resume==null?null:NativeRelease.current();
            if(local!=null){
                try(InputStream input=getContentResolver().openInputStream(local)){
                    if(input==null)throw new IOException("Cannot read the selected file.");
                    release=NativeRelease.importKit(dir,input);
                }
            }
            if(release==null){
                if(saved!=null)release=NativeRelease.choose(saved);
                else{
                    ReleaseChannel candidate=requested!=null?requested:ReleaseChannel.resolve(includePreviews);
                    NativeRelease latest=NativeRelease.latest(candidate.tag,candidate.preview);
                    release=requested!=null?NativeRelease.fetchSelected(dir,latest):NativeRelease.fetch(dir,latest,!includePreviews && resume==null);
                    markChannel(release,latest.preview);
                }
            }
            if(resume==null){
                NativeRelease.pin(dir,release);
                prefs().edit().putString("selected_release_hash",release.hash).apply();
            }
            if(replaceUpload)retireUpload(upload);
            return resume==null?(prefs().getBoolean(previewKey(release),false)?"Pre-release ":"Ready offline \u00b7 ")+release.version+" \u00b7 Store "+release.store+" \u00b7 Agent "+release.agent:null;
        },null);
    }

    private String appVersion() {
        try { return getPackageManager().getPackageInfo(getPackageName(),0).versionName; }
        catch(Exception e) { return "unknown"; }
    }

    private SharedPreferences prefs() { return getSharedPreferences(PREFS,MODE_PRIVATE); }
    private static String leaseExpiry(BluetoothCompanion.Lease lease){return lease.persistent()?"":formatUtc(lease.expiresUtcMillis());}

    private void loadLease() {
        SharedPreferences p=prefs(); String leaseId=p.getString("lease_session",null),pin=p.getString("lease_pin",null); long expiry=p.getLong("lease_expiry",0);
        try { session.lease=leaseId==null||pin==null?null:new BluetoothCompanion.Lease(leaseId,pin,expiry); }
        catch(IllegalArgumentException e) { session.lease=null; }
        if(session.lease!=null&&session.lease.expired()) { session.lease=null; p.edit().remove("lease_session").remove("lease_pin").remove("lease_expiry").apply(); }
    }

    private boolean saveLease(BluetoothCompanion.Lease value) {
        if(value==null) return false;
        session.lease=value;
        WorkbenchSession current=EnetWorkspace.peek();
        String host=current!=null&&EnetWorkspace.connected()?current.ssh.verifiedFingerprint():"";
        boolean saved=prefs().edit().putString("lease_host",host).putString("lease_session",value.session()).putString("lease_pin",value.serverCertificateSha256())
                .putLong("lease_expiry",value.expiresUtcMillis()).commit();
        screen.setAgentState(saved&&!value.expired(),leaseExpiry(value));
        session.sessionLog.record("COMPANION","Bluetooth enrollment",saved?(value.persistent()?"Installed agent enrollment retained across HU boots":"Session expires UTC "+leaseExpiry(value)):"Phone could not save enrollment receipt");
        return saved;
    }

    private void refreshCatalog(boolean force) {
        refreshSource(force?"*":"");
    }

    private List<CatalogSource> repositories(){
        return CatalogSource.read(prefs().getString("plugin.repositories",null));
    }

    @Override public void onPluginChannel(boolean enabled){
        saveRepositories(CatalogSource.withChannel(repositories(),enabled),enabled?"*":"");
    }

    private void saveRepositories(List<CatalogSource> sources,String refresh){
        prefs().edit().putString("plugin.repositories",CatalogSource.encode(sources)).apply();
        screen.setPluginChannel(sources);
        session.releases=new ArrayList<>();
        screen.showCatalog(session.releases,session.inventoryConfirmed?session.inventory:null,
                session.inventoryConfirmed);
        refreshSource(refresh);
    }

    @Override public void onRepositories(){
        new RepositoryDialog(this,session.catalog,repositories(),this::saveRepositories).show();
    }

    private void refreshSource(String refresh){
        if(session.catalogBusy){session.catalogRefresh=refresh;return;}
        session.catalogBusy=true;session.catalogFailed=false;screen.setCatalogLoading();
        session.catalogWorker.execute(()->{
            try{
                List<CatalogRelease> latest=session.catalog.load(new File(getFilesDir(),"repository-cache"),repositories(),refresh);
                session.sessionLog.record("CATALOG","Release catalog refreshed",session.catalog.refreshSummary());
                session.catalogNote=session.catalog.missingSource()?"Some apps are unavailable. Refresh to try again.":session.catalog.refreshSummary().startsWith("Offline cache:")?"Showing saved catalog. Refresh when online.":session.catalog.hasRejectedReleases()?"Some versions are incompatible or missing metadata. See Tools \u2192 Repositories.":"";session.releases=new ArrayList<>(latest);session.catalogLoaded=true;session.catalogFailed=false;
                session.downloads.clear();
                for(CatalogRelease release:latest){File cached=new File(getFilesDir(),"catalog-cache/"+release.cacheName());if(cached.isFile()&&cached.length()==release.assetSize&&sha256(cached).equals(release.assetDigest))session.downloads.put(release.key(),release.version);}
            }catch(Exception error){
                session.sessionLog.record("ERROR","Catalog refresh",safeMessage(error));
                session.catalogFailed=true;
            }finally{
                postCurrent(current->{
                    session.catalogBusy=false;
                    String next=session.catalogRefresh;session.catalogRefresh=null;
                    if(next!=null)current.refreshSource(next);
                    else current.renderSession();
                });
            }
        });
    }

    @Override public void onRefreshCatalog() { refreshFailed=false;refreshCatalog(true);waitForRefresh(false); }

    private boolean refreshFailed;
    private void waitForRefresh(boolean manage){
        main.postDelayed(()->{
            if(isFinishing()||isDestroyed())return;
            WorkbenchSession wired=EnetWorkspace.peek();
            if((manage?session.kitChecking:session.catalogBusy||pendingStoreReads>0) || session.taskBusy ||
                    session.task.snapshot().busy() || wired!=null&&wired.busy){
                waitForRefresh(manage);return;
            }
            boolean failed=manage?session.kitCheckFailed:session.catalogFailed||session.catalog.missingSource()
                    ||session.catalog.refreshSummary().startsWith("Offline cache:");
            screen.finishRefresh(manage,!failed&&!refreshFailed);
        },100);
    }

    @Override public void onOpenTetherSettings(){openTetherSettings();}
    private boolean hasEthernet(){
        android.net.ConnectivityManager cm=getSystemService(android.net.ConnectivityManager.class);
        if(cm!=null)for(android.net.Network network:cm.getAllNetworks()){
            android.net.NetworkCapabilities caps=cm.getNetworkCapabilities(network);
            if(caps!=null && caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_ETHERNET))return true;
        }
        return false;
    }
    private void cancelBluetooth(){
        foregroundRevision++;
        session.automaticBluetooth=false;
        session.userDisconnected=true;
        session.listenerRevision++;session.restartRequested=false;session.bluetoothAttempts=0;
        session.bluetoothNeedsAttention=true;session.bluetoothPhase=null;session.bluetoothStage="";
        BluetoothCompanion.stopListening();
        markDisconnected("Bluetooth disconnected");
    }
    @Override public void onConnectHu(){
        WorkbenchSession wired=EnetWorkspace.peek();
        if(session.taskBusy)return;
        if(InlineHu.connecting(wired)){hu().disconnect();return;}
        if(wired!=null && wired.busy)return;
        if(EnetWorkspace.connected()){session.userDisconnected=true;hu().disconnect();renderSession();return;}
        if(hasEthernet()){session.userDisconnected=false;hu().connect();return;}
        if((session.listening.get() && !session.userDisconnected) ||
                (session.bluetooth!=null && session.bluetooth.isConnected())){cancelBluetooth();return;}
        if(session.agentStopped){screen.showMessage("Connect ENET to start the agent.");return;}
        onCheckBluetooth();
    }
    private static boolean pendingStore(PendingReceipt receipt){
        return receipt!=null && !receipt.phase.equals("COMPLETE") &&
                (receipt.offer==null || receipt.offer.kind().equals("store"));
    }
    private void retireRemovedStoreReceipt(String leaseId)throws IOException{
        PendingReceipt receipt=PendingReceipt.read(prefs());
        if(!leaseId.isEmpty() && pendingStore(receipt) && receipt.offer!=null && receipt.leaseSession.equals(leaseId)){
            if(!prefs().edit().putString("removed_store_operation",receipt.offer.operation()).remove("receipt_operation").commit())
                throw new IOException("Store removed. Could not clear its previous installation receipt.");
        }
    }

    private boolean sameEnrolledCar(StoreOperationState previous){
        return session.lease!=null && session.lease.serverCertificateSha256().equals(prefs().getString("lease_pin","")) &&
                session.lease.session().equals(prefs().getString("lease_session","")) &&
                StoreReviewTarget.sameKey(previous.target,"enet|"+prefs().getString("lease_host",""));
    }

    private boolean matchesSelection(String digest){
        if(session.storeBundle!=null)return session.storeBundle.digest().equals(digest);
        return session.deferredArchive==null && !digest.isEmpty() && digest.equals(session.bundledDigest);
    }
    private boolean prepareKit(java.util.function.Consumer<CompanionActivity> action){
        if(needRelease(action))return false;
        if(session.storeBundle!=null)return true;
        if(session.taskBusy)return false;
        WorkbenchSession wired=EnetWorkspace.peek();
        long generation=wired==null?-1:wired.ssh.generation();
        BluetoothCompanion link=session.bluetooth;
        session.afterKitReady=current->{
            if(wired!=EnetWorkspace.peek() || (wired!=null && generation!=wired.ssh.generation()) ||
                    (link!=session.bluetooth && !EnetWorkspace.connected())){
                current.screen.showMessage("Connection changed. Try again.");
                return;
            }
            action.accept(current);
        };
        if(session.deferredArchive!=null)restoreLocalStore(session.deferredArchive);
        else useBundledStore(false);
        return false;
    }

    private boolean setupAfterPermission;

    @Override public void onSetup(){
        if(session.taskBusy || storeAccessOnly())return;
        if(!EnetWorkspace.connected() && pendingInstall()){screen.showMessage("Refresh the previous installation first.");return;}
        if(!EnetWorkspace.connected()){bluetoothSetup();return;}
        if(session.deferredArchive!=null){screen.showMessage("Select a signed Store and agent release for setup.");return;}
        if(!BluetoothCompanion.permitted(this)){
            setupAfterPermission=true;
            requestPermissions(new String[]{Manifest.permission.BLUETOOTH_CONNECT},BLUETOOTH_PERMISSION);return;
        }
        if(!prepareKit(CompanionActivity::onSetup))return;
        WorkbenchSession wired=EnetWorkspace.peek();
        if(wired.busy)return;
        if(checkBeforeSetup(CompanionActivity::onSetup))return;
        if(session.lease!=null && !session.lease.persistent() && !session.lease.expired()){
            screen.showMessage("Stop the temporary Bluetooth agent first.");return;
        }
        NativeRelease release=NativeRelease.current();
        long generation=wired.ssh.generation();
        if(hu().checkPendingLifecycle(()->postCurrent(CompanionActivity::onSetup)))return;
        hu().readOverview(info->{
            if(!sameSetup(wired,generation,release))return;
            session.wiredOverviewGeneration=generation;
            showWiredOverview(info);
            String summary="NBT Core "+release.agent+" and optional iDrive Store "+release.store+
                ". Install missing components, update older versions and start stopped services. "+
                "This phone will be enrolled if needed. Keep ENET connected.\n\n"+
                "Autostart now: Store "+info.storeAutostart()+", agent "+info.agentAutostart()+".";
            android.widget.CheckBox store=new android.widget.CheckBox(this);
            store.setText("Include iDrive Store (leave unchecked to keep it unchanged)");
            store.setChecked(true);
            java.util.function.Consumer<Boolean> begin=auto->{
                if(sameSetup(wired,generation,release))
                    new SetupRun(wired,generation,release,new HuSetup(auto,store.isChecked())).refresh();
            };
            android.widget.Switch toggle=new android.widget.Switch(this);
            toggle.setText("Start both when the HU boots");
            toggle.setChecked(info.storeAutostart().equals("on") && info.agentAutostart().equals("on"));
            int pad=Math.round(24*getResources().getDisplayMetrics().density);
            toggle.setPadding(pad,pad/2,pad,pad/2);
            boolean[] changed={false};
            toggle.setOnCheckedChangeListener((button,value)->changed[0]=true);
            boolean preserve=!info.storeAutostart().equals(info.agentAutostart()) || info.storeAutostart().equals("unknown");
            if(preserve)summary+="\nExisting settings are kept unless you change the switch.";
            android.widget.LinearLayout choices=new android.widget.LinearLayout(this);
            choices.setOrientation(android.widget.LinearLayout.VERTICAL);
            choices.addView(store);choices.addView(toggle);
            store.setOnCheckedChangeListener((button,include)->{
                toggle.setText(include?"Start both when the HU boots":"Start Core when the HU boots");
                toggle.setChecked(info.agentAutostart().equals("on") && (!include || info.storeAutostart().equals("on")));
                changed[0]=false;
            });
            AlertDialog.Builder setupDialog=new StoreSheet(this).setTitle("Set up NBT Core").setMessage(summary).setView(choices)
                .setPositiveButton("Apply",(d,w)->begin.accept((store.isChecked()?preserve:info.agentAutostart().equals("unknown"))&&!changed[0]?null:Boolean.valueOf(toggle.isChecked())))
                .setNegativeButton("Cancel",null);
            if(!info.storeAbsent()){
                setupDialog.setNeutralButton("Replace Store",(d,w)->{
                    if(!sameSetup(wired,generation,release))return;
                    boolean auto=toggle.isChecked();
                    new StoreSheet(this).setTitle("Replace Store files?")
                        .setMessage("Close Store in iDrive. Verified Store files will be removed before installation. If interrupted, run setup again. Plugins and Bluetooth enrollment are kept.")
                        .setNegativeButton("Cancel",null).setPositiveButton("Reinstall",(dialog,which)->{
                            if(!sameSetup(wired,generation,release))return;
                            hu().removeKit(false,()->{
                                if(sameSetup(wired,generation,release))
                                    new SetupRun(wired,generation,release,new HuSetup(preserve&&!changed[0]?null:Boolean.valueOf(auto))).refresh();
                            });
                        }).show();
                });
            }
            android.app.AlertDialog dialog=setupDialog.show();
            android.widget.Button replace=dialog.getButton(android.app.AlertDialog.BUTTON_NEUTRAL);
            if(replace!=null)store.setOnClickListener(v->replace.setEnabled(store.isChecked()));
        });
    }

    private boolean sameSetup(WorkbenchSession wired,long generation,NativeRelease release){
        boolean valid=!isDestroyed()&&!isFinishing() && wired==EnetWorkspace.peek() && EnetWorkspace.connected()
                && generation==wired.ssh.generation() && !wired.busy && !session.taskBusy && !storeAccessOnly()
                && release!=null && NativeRelease.current()==release && session.deferredArchive==null
                && session.storeBundle!=null && release.kit.equals(session.storeBundle.digest()) && !pendingInstall();
        if(!valid)screen.showMessage("Setup paused. Check the connection, release and pending operations.");
        return valid;
    }

    private final class SetupRun {
        final WorkbenchSession wired;
        final long generation;
        final NativeRelease release;
        final HuSetup plan;
        final InlineHu actions;
        boolean listening;
        SetupRun(WorkbenchSession wired,long generation,NativeRelease release,HuSetup plan){
            this.wired=wired;this.generation=generation;this.release=release;this.plan=plan;
            actions=new InlineHu(CompanionActivity.this,wired,this::refresh);
        }
        void refresh(){
            if(!sameSetup(wired,generation,release))return;
            session.wiredOverviewGeneration=-1;
            actions.readOverview(this::advance);
        }
        void advance(HuOverview info){
            if(!sameSetup(wired,generation,release))return;
            session.wiredOverviewGeneration=generation;
            showWiredOverview(info);
            boolean owner=session.lease!=null && session.lease.persistent() &&
                    wired.ssh.verifiedFingerprint().equals(prefs().getString("lease_host",""));
            HuSetup.Step step=plan.next(info,release.kit,release.store,release.agent,owner);
            session.sessionLog.record("SETUP","Next step",step.name());
            switch(step){
                case INSTALL_AGENT -> {
                    if(session.listening.get()){
                        session.listenerRevision++;session.bluetoothAttempts=0;session.restartRequested=false;
                        BluetoothCompanion.stopListening();
                    }
                    actions.installAgent(value->{
                        if(!sameSetup(wired,generation,release))return;
                        if(!saveLease(value)){showFailure("Could not save phone enrollment. Check the agent before continuing.");return;}
                        session.bluetoothPairingProblem=false;session.bluetoothPhase=null;session.agentState=null;
                        closeBluetooth();agentReady();
                    });
                }
                case START_AGENT -> actions.startAgent(session.lease.session(),false,this::agentReady);
                case INSTALL_STORE -> actions.install(session.storeBundle);
                case START_STORE -> {
                    if(new StoreOperationJournal(getApplicationContext()).read().allowsManualStart())
                        actions.startInstalled(session.storeBundle);
                    else screen.showMessage("Check the previous Store operation before starting.");
                }
                case AGENT_AUTO -> actions.agentControl(plan.auto?"enable":"disable",state->{session.agentState=state;refresh();});
                case STORE_AUTO -> actions.storeAutostart(plan.auto);
                case REVIEW -> screen.showMessage("Setup could not verify the next step. Open Component controls for status, or use Remove Store + Bluetooth over ENET.");
                case READY -> {
                    screen.showMessage(!plan.includeStore?"Core running. Store unchanged. Autostart: "+info.agentAutostart(): "Store and agent running. Autostart: Store "+info.storeAutostart()+", agent "+info.agentAutostart()+". Check Store in iDrive.");
                    if(listening){
                        if(session.selectedAddress==null)chooseBluetoothHeadUnit();else resumePublishedListener();
                    }
                }
            }
        }
        void agentReady(){
            listening=true;session.agentStopped=false;session.bluetoothNeedsAttention=false;refresh();
        }
    }

    private void bluetoothSetup(){
        BluetoothCompanion link=session.bluetooth;
        HuOverview info=session.bluetoothOverview;
        HuOverview.Version support=HuOverview.compare(info.agentVersion(),"0.2.31-dev");
        if(link==null || !link.isConnected() || link.storeOnly() || session.lease==null || !session.lease.persistent()
                || !session.bluetoothOverviewRead || info.storeKit().isEmpty()
                || support==HuOverview.Version.OLDER || support==HuOverview.Version.UNKNOWN){
            screen.showMessage("Connect the owner phone over ENET or refresh Bluetooth details.");return;
        }
        java.util.function.Consumer<Boolean> apply=enabled->{
            if(link!=session.bluetooth || EnetWorkspace.connected() || pendingInstall() || info!=session.bluetoothOverview)return;
            runWorker("Updating autostart",()->{
                String wanted=enabled?"on":"off";
                boolean agentSent=false,storeSent=false;
                for(int pass=0;pass<3;pass++){
                    if(link!=session.bluetooth || !link.isConnected() || EnetWorkspace.connected())throw new IOException("Connection changed. Refresh HU details.");
                    HuOverview live=link.call(()->HuOverview.parse(link.client().manageAgent("details").message()),15000);
                    if(!info.storeKit().equals(live.storeKit()) || !info.agentVersion().equals(live.agentVersion()) ||
                            live.storeAutostart().equals("unknown") || live.agentAutostart().equals("unknown"))
                        throw new IOException("HU state changed or unknown. Refresh HU details.");
                    if(!agentSent && !storeSent && !wanted.equals(live.agentAutostart())){
                        agentSent=true;
                        link.call(()->link.client().manageAgent(enabled?"enable":"disable"),15000);continue;
                    }
                    if(!wanted.equals(live.agentAutostart()))break;
                    if(!storeSent && !wanted.equals(live.storeAutostart())){
                        storeSent=true;
                        link.call(()->link.client().applyAction(info.storeKit(),enabled?"store-auto-on":"store-auto-off",null),130000);
                        continue;
                    }
                    if(!wanted.equals(live.storeAutostart()))break;
                    session.bluetoothOverview=live;session.lastObservedOverview=live;
                    return "Store and Bluetooth autostart: "+wanted;
                }
                throw new IOException("Autostart change incomplete. Refresh HU details.");
            },()->session.bluetoothOverviewRead=false);
        };
        new StoreSheet(this).setTitle("Autostart both components?")
            .setMessage("Store: "+info.storeAutostart()+" · Bluetooth: "+info.agentAutostart()+". Disabling both may require ENET after reboot.")
            .setPositiveButton("Enable both",(d,w)->apply.accept(true))
            .setNeutralButton("Disable both",(d,w)->apply.accept(false))
            .setNegativeButton("Cancel",null).show();
    }

    private boolean checkBeforeSetup(Consumer<CompanionActivity> next){
        if(!pendingInstall())return false;
        WorkbenchSession wired=EnetWorkspace.peek();
        if(wired==null || !EnetWorkspace.connected() || wired.busy)return true;
        PendingReceipt receipt=PendingReceipt.read(prefs());
        StoreOperationJournal journal=new StoreOperationJournal(getApplicationContext());
        StoreOperationState previous=journal.read();
        if(replaceableStoreUpload(receipt)){
            if(!retireUpload(receipt)){screen.showMessage("Could not save the selected version. Try again.");return true;}
            return false;
        }
        if(!previous.blocksInstall() || !StoreReviewTarget.identified(previous)){
            // The journal and Bluetooth receipt are separate durable writes. A process
            // exit between them can leave an acknowledged install marked COMMIT_SENT.
            if(receipt!=null && session.lease!=null && previous.phase==StoreOperationState.Phase.COMPLETE
                    && previous.target.equals("BT:"+session.lease.serverCertificateSha256())
                    && receipt.matchesStoreCommit(session.lease.session(),previous.operation)){
                if(receipt.withQuery("complete",Instant.now().toString()).save(prefs()))return false;
                screen.showMessage("Could not save the confirmed Store result.");return true;
            }
            screen.showMessage("Reconnect to the original HU to check the previous installation.");return true;
        }
        long generation=wired.ssh.generation();
        ManagerBundle.ImportedBundle selected=session.storeBundle;
        Runnable resume=()->postCurrent(current->{
            if(wired==EnetWorkspace.peek() && generation==wired.ssh.generation() && EnetWorkspace.connected()
                    && selected==session.storeBundle && !current.pendingInstall())next.accept(current);
        });
        String target=wired.ssh.verifiedEndpoint()+"|"+wired.ssh.verifiedFingerprint();
        if(previous.target.startsWith("BT:")){
            if(session.lease==null || !previous.target.equals("BT:"+session.lease.serverCertificateSha256())
                    || !wired.ssh.verifiedFingerprint().equals(prefs().getString("lease_host",""))
                    || pendingStore(receipt) && !receipt.matchesStoreCommit(session.lease.session(),previous.operation)){
                screen.showMessage("Reconnect to the original Bluetooth agent to check the last install.");return true;
            }
        }else if(pendingStore(receipt) || !StoreReviewTarget.canAssociate(previous,target,false)){
            screen.showMessage("Check the previous installation on its original HU.");return true;
        }
        hu().readOverview(info->{
            if(wired!=EnetWorkspace.peek() || !EnetWorkspace.connected() || generation!=wired.ssh.generation()
                    || selected!=session.storeBundle || !previous.encode().equals(journal.read().encode())
                    || !PendingReceipt.sameState(receipt,PendingReceipt.read(prefs())))return;
            session.wiredOverviewGeneration=generation;
            showWiredOverview(info);
            StoreOperationState.Phase phase=previous.observedResult(info.storeKit(),info.managerState());
            if(phase!=null){
                try{
                    if(pendingStore(receipt) && !receipt.withQuery("complete",Instant.now().toString()).save(prefs()))
                        throw new IOException("Could not save the previous Bluetooth result.");
                    journal.save(previous.with(phase));
                    resume.run();
                }catch(IOException error){showFailure(error.getMessage());}
            }else if(previous.target.startsWith("BT:")){
                screen.showMessage("The last Bluetooth install is unconfirmed. Reconnect over Bluetooth to check it.");
            }else if(previous.phase==StoreOperationState.Phase.MAY_HAVE_RUN && previous.kit.equals(selected.digest())
                    && (info.storeAbsent() || !info.storeKit().isEmpty() && !info.storeKit().equals(previous.kit))){
                new StoreSheet(this).setTitle("Resume Store installation?")
                    .setMessage("The last installation stopped before the selected Store was detected. Check the HU and continue only if it confirms that recovery is safe.")
                    .setNegativeButton("Cancel",null).setPositiveButton("Continue",(d,w)->{
                        if(wired==EnetWorkspace.peek() && generation==wired.ssh.generation() && EnetWorkspace.connected()
                                && !wired.busy && !session.taskBusy && selected==session.storeBundle
                                && previous.encode().equals(journal.read().encode()) && !pendingStore(PendingReceipt.read(prefs())))
                            new InlineHu(this,wired,resume).install(selected);
                    }).show();
            }else hu().reviewForSelection(selected,resume);
        });
        return true;
    }

    @Override public void onInstallStore(){installStore(false);}
    @Override public void onReinstallStore(){installStore(true);}
    private void installStore(boolean reinstall){
        if(reinstall&&(!EnetWorkspace.connected()||!matchesSelection(currentWiredOverview().storeKit())))return;
        if(!prepareKit(CompanionActivity::onInstallStore))return;
        if(session.taskBusy)return;
        StoreOperationState prior=new StoreOperationJournal(getApplicationContext()).read();
        if(!reinstall && EnetWorkspace.connected() && (pendingStore(PendingReceipt.read(prefs())) ||
                prior.phase==StoreOperationState.Phase.PREPARING || !prior.kit.equals(session.storeBundle.digest()))
                && checkBeforeSetup(CompanionActivity::onInstallStore))return;
        PendingReceipt receipt=PendingReceipt.read(prefs());
        if(pendingStore(receipt) && !new StoreOperationJournal(getApplicationContext()).read().blocksInstall()){
            screen.showMessage("Reconnect over Bluetooth to check the previous store installation.");
            return;
        }
        if(!reinstall && !new StoreOperationJournal(getApplicationContext()).read().blocksInstall() &&
                matchesSelection(currentWiredOverview().storeKit())){
            screen.showMessage("Installed \u00b7 "+session.storeVersion);
            return;
        }
        // A lost SSH exit status can leave the receipt pending after publication.
        // Never repeat preparation recovery when the target kit is already present.
        if(matchesSelection(currentWiredOverview().storeKit()) &&
                new StoreOperationJournal(getApplicationContext()).read().phase==StoreOperationState.Phase.MAY_HAVE_RUN){
            hu().review(session.storeBundle);return;
        }
        hu().install(session.storeBundle);
    }
    @Override public void onStoreAutostart(boolean enabled){
        if(!EnetWorkspace.connected()){
            if(session.bluetoothOverview.storeAutostart().equals(enabled?"off":"on"))
                storeAction(enabled?"store-auto-on":"store-auto-off");
            return;
        }
        WorkbenchSession enet=EnetWorkspace.peek();
        if(session.taskBusy||enet==null||enet.busy||!EnetWorkspace.connected())return;
        HuOverview state=currentWiredOverview();
        if(!state.storeAutostart().equals(enabled?"off":"on"))return;
        invalidateAutostartState();
        hu().storeAutostart(enabled);
    }
    @Override public void onRemoveKit(){
        WorkbenchSession wired=EnetWorkspace.peek();
        if(session.taskBusy || wired!=null && wired.busy){
            String action=wired!=null&&wired.busy?wired.task.snapshot().label():session.task.snapshot().label();
            new StoreSheet(this).setTitle("HU operation in progress")
                .setMessage(action+". No removal has been sent. Wait for this step to finish, then tap Remove again.")
                .setPositiveButton("OK",null).show();return;
        }
        if(wired==null || !EnetWorkspace.connected()){
            new StoreSheet(this).setTitle("Connect ENET for removal")
                .setMessage("Removal stops Bluetooth. Connect the Ethernet cable to the parked vehicle, connect to the HU and tap Remove again.")
                .setNegativeButton("Cancel",null).setPositiveButton("Connect",(d,w)->{
                    if(!EnetWorkspace.connected() && hasEthernet())onConnectHu();
                    else if(!EnetWorkspace.connected())screen.showMessage("Connect the Ethernet cable first.");
                }).show();
            return;
        }
        long generation=wired.ssh.generation();
        String host=wired.ssh.verifiedFingerprint();
        new StoreSheet(this).setTitle("Remove Store and Bluetooth?")
            .setMessage("Return to a standard iDrive screen. Store will be unloaded, then the agent and its phone pairing will be removed. Plugins and operation history stay on the HU. Keep ENET connected.")
            .setNegativeButton("Cancel",null).setPositiveButton("Remove",(d,w)->{
                if(wired!=EnetWorkspace.peek() || !EnetWorkspace.connected() || generation!=wired.ssh.generation()
                        || session.taskBusy || wired.busy){screen.showMessage("Connection changed or busy. Tap Remove again.");return;}
                hu().removeKit(true,()->postCurrent(current->{
                    if(!host.isEmpty() && host.equals(current.prefs().getString("lease_host",""))){
                        try{current.retireRemovedStoreReceipt(current.prefs().getString("lease_session",""));}
                        catch(IOException error){current.showFailure(error.getMessage());}
                        current.clearAgentEnrollment();
                        current.prefs().edit().remove("lease_host").remove("store_only_session").apply();
                    }
                    session.agentState=null;
                    session.wiredOverviewGeneration=generation;
                    session.wiredOverview=new HuOverview("","unknown","Absent","unknown",false,true,0,"absent","unknown");
                    session.lastObservedOverview=session.wiredOverview;
                    current.renderSession();
                }));
            }).show();
    }
    @Override public void onRemoveStoreFiles(){
        if(session.taskBusy)return;
        if(EnetWorkspace.connected())hu().removeStoreFiles();else storeAction("store-remove");
    }
    @Override public void onRestartStore(){
        if(session.taskBusy || new StoreOperationJournal(getApplicationContext()).read().blocksInstall())return;
        if(!EnetWorkspace.connected()){
            if(session.status==null || session.status.storeMapping()!=1)return;
            storeAction("store-restart");return;
        }
        if(!matchesSelection(currentWiredOverview().storeKit()) || !currentWiredOverview().managerState().equals("running")){
            screen.showMessage("Choose the installed Store version and refresh HU details.");return;
        }
        if(prepareKit(CompanionActivity::onRestartStore))hu().restartInstalled(session.storeBundle);
    }
    @Override public void onStopStore(){storeAction("store-stop");}
    private void storeAction(String action){
        BluetoothCompanion link=session.bluetooth;
        HuOverview info=session.bluetoothOverview;
        if(session.taskBusy || link==null || !link.isConnected() || !session.bluetoothOverviewRead || info.storeKit().isEmpty())return;
        if(HuOverview.compare(info.agentVersion(),"0.2.21-dev")==HuOverview.Version.OLDER){
            screen.showMessage("Update the Bluetooth agent to manage the store.");return;
        }
        Runnable send=()->{
            if(link!=session.bluetooth || !link.isConnected() || EnetWorkspace.connected() || info!=session.bluetoothOverview)return;
            runWorker(action.equals("store-restart")?"Restarting Store":action.equals("store-stop")?"Stopping store":action.equals("store-remove")?"Removing store":"Updating store settings",()->{
                boolean removing=action.equals("store-remove");
                StoreOperationJournal journal=new StoreOperationJournal(getApplicationContext());
                StoreOperationState original=journal.read();
                if(removing){
                    CompanionClient.Status live=link.call(()->link.client().status(),15000);
                    if(!live.storeDigest().equals(info.storeKit()))throw new IOException("Store changed. Refresh Manage HU.");
                    if(live.storeMapping()==1)
                        link.call(()->link.client().applyAction(info.storeKit(),"store-stop",null),130000);
                }
                String message=link.call(()->link.client().applyAction(info.storeKit(),action,null),130000);
                if(removing){
                    String target="BT:"+session.lease.serverCertificateSha256();
                    boolean same=original.target.equals(target) || sameEnrolledCar(original);
                    if(!original.blocksInstall() || same)
                        journal.confirmedRemoval(original,ManagerSetup.newOperation(),info.storeKit(),target);
                    retireRemovedStoreReceipt(session.lease.session());
                    session.bluetoothOverviewRead=false;session.inventoryConfirmed=false;
                    session.status=link.call(()->link.client().status(),15000);
                }
                session.refreshAfterAction=true;
                return message;
            },()->{if(!link.isConnected()&&session.bluetooth==link)markBluetoothFailure("Store action not confirmed. Reconnect and try again.");});
        };
        if(!action.equals("store-remove")){send.run();return;}
        new StoreSheet(this).setTitle("Remove store?")
            .setMessage("Stop and remove Store? Plugins and the Bluetooth agent stay installed.")
            .setNegativeButton("Cancel",null).setPositiveButton("Remove",(d,w)->send.run()).show();
    }
    @Override public void onStartInstalledStore(){if(!session.taskBusy&&prepareKit(CompanionActivity::onStartInstalledStore))hu().startInstalled(session.storeBundle);}
    private void restoreInternetProxy(){
        SharedPreferences saved=getPreferences(MODE_PRIVATE);
        String host=saved.getString("relay_proxy_host","").trim();
        String port=saved.getString("relay_proxy_port","").trim();
        boolean enabled=saved.getBoolean("internet_proxy_enabled",!host.isEmpty());
        try{InternetProxy.configure(host,port,enabled);}
        catch(IllegalArgumentException invalid){
            enabled=false;
            InternetProxy.configure("","",false);
            screen.showMessage("Proxy settings are invalid. Review them in Tools.");
        }
        screen.setProxy(host,port,enabled);
    }

    @Override public void onSaveProxy(String host,String port,boolean enabled){
        InternetProxy.configure(host,port,enabled);
        getPreferences(MODE_PRIVATE).edit().putString("relay_proxy_host",host)
                .putString("relay_proxy_port",port).putBoolean("internet_proxy_enabled",enabled).apply();
        screen.setProxy(host,port,enabled);
        screen.showMessage(enabled?"HTTP proxy enabled for internet requests.":"HTTP proxy disabled.");
    }
    private void openTetherSettings(){
        if(session.taskBusy)return;
        String[] actions={"android.settings.TETHER_SETTINGS","com.android.settings.TETHER_SETTINGS",android.provider.Settings.ACTION_WIRELESS_SETTINGS,android.provider.Settings.ACTION_SETTINGS};
        for(String action:actions){
            try{
                Intent settings=new Intent(action);settings.putExtra(":settings:fragment_args_key","enable_ethernet_tethering");
                startActivity(settings);session.sessionLog.record("SETTINGS","Opened Ethernet tethering settings",action);
                screen.showMessage("In phone settings, look for Hotspot & tethering > Ethernet tethering. Return here and press Connect to HU. The app does not toggle tethering.");return;
            }catch(android.content.ActivityNotFoundException | SecurityException ignored){}
        }
        screen.showMessage("This phone exposes no supported Settings shortcut. Open Settings > Hotspot & tethering and look for Ethernet tethering manually.");
    }
    String proxyHost(){return screen.proxyHost();}
    String proxyPort(){return screen.proxyPort();}
    @Override public void onCheckBluetooth(){
        session.automaticBluetooth=false;
        session.userDisconnected=false;
        if(session.agentStopped){
            if(EnetWorkspace.connected())onStartAgent();else screen.showMessage("Connect ENET to start the agent.");
            return;
        }
        if(session.taskBusy)return;
        if(session.lease!=null && session.lease.expired())session.lease=null;
        BluetoothCompanion connection=session.bluetooth;
        if(connection==null||!connection.isConnected()){
            if(!BluetoothCompanion.permitted(this)){
                if(session.bluetoothPermissionDenied&&!shouldShowRequestPermissionRationale(Manifest.permission.BLUETOOTH_CONNECT))
                    startActivity(new Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,Uri.parse("package:"+getPackageName())));
                else requestPermissions(new String[]{Manifest.permission.BLUETOOTH_CONNECT},BLUETOOTH_PERMISSION);
                return;
            }
            if(session.bluetoothPairingProblem&&!pairingReady()){
                startActivity(new Intent(android.provider.Settings.ACTION_BLUETOOTH_SETTINGS));return;
            }
            session.bluetoothPairingProblem=false;session.bluetoothNeedsAttention=false;
            if(session.selectedAddress==null)chooseBluetoothHeadUnit();
            else{
                session.lastBluetoothProgress=null;session.bluetoothPhase=null;
                bluetoothProgress("Connecting to the paired head unit");
                restartBluetoothListener();
            }
            return;
        }
        runWorker("Checking Bluetooth connection",()->{
            session.status=connection.call(()->connection.client().status(),15000);
            return "Bluetooth connection verified. The head unit replied over the authenticated Bluetooth link.";
        },()->markBluetoothFailure("Bluetooth connection check failed."));
    }
    private boolean storeAccessOnly(){
        BluetoothCompanion link=session.bluetooth;
        if(link!=null && link.isConnected())return link.storeOnly();
        return session.lease!=null && session.lease.session().equals(prefs().getString("store_only_session",""));
    }
    @Override public void onStartAgent(){startAgent(false);}
    @Override public void onRestartAgent(){startAgent(true);}
    private void startAgent(boolean restart){
        if(storeAccessOnly()){screen.showMessage("Import an owner key in Tools to manage the agent.");return;}
        BluetoothCompanion.Lease enrollment=session.lease;
        if(session.taskBusy || enrollment==null || !enrollment.persistent() || !EnetWorkspace.connected()){
            screen.showMessage("Connect over ENET with the enrolled phone.");
            return;
        }
        if(restart){
            session.listenerRevision++;session.bluetoothAttempts=0;session.restartRequested=false;
            BluetoothCompanion.stopListening();closeBluetooth();
        }
        hu().startAgent(enrollment.session(),restart,()->{
            if(session.lease!=enrollment)return;
            session.agentStopped=false;
            session.bluetoothNeedsAttention=false;
            session.wiredOverviewGeneration=-1;
            postCurrent(CompanionActivity::onReadHuOverview);
            bluetoothProgress("Agent started. Waiting for Bluetooth.");
            if(session.selectedAddress==null)chooseBluetoothHeadUnit();
            else resumePublishedListener();
            renderSession();
        });
    }

    private void updateBluetoothAgent(){
        BluetoothCompanion link=session.bluetooth;
        BluetoothCompanion.Lease lease=session.lease;
        if(link!=null && link.isConnected() && !session.bluetoothOverviewRead){
            requestBluetoothOverview(link);
            return;
        }
        if(link==null || !link.isConnected() || link.storeOnly() || lease==null || !lease.persistent()){
            screen.showMessage("Connect and refresh HU details first.");
            return;
        }
        PendingReceipt previous=PendingReceipt.read(prefs());
        if(previous!=null && !previous.phase.equals("COMPLETE") ||
                new StoreOperationJournal(getApplicationContext()).read().blocksInstall()){
            screen.showMessage("Finish the previous installation first.");
            return;
        }
        String version=session.bundledAgentVersion;
        String installed=session.bluetoothOverview.agentVersion();
        if(HuOverview.compare(installed,version)!=HuOverview.Version.OLDER ||
                HuOverview.compare(installed,"0.2.18-dev")==HuOverview.Version.OLDER){
            screen.showMessage("Use ENET for the first agent upgrade.");
            return;
        }
        runWorker("Updating Bluetooth agent",()->{
            session.task.message("Installing \u00b7 2% \u00b7 1/4 Checking agent");
            File archive=File.createTempFile("agent-", ".pkg",getCacheDir());
            try{
                try(FileOutputStream output=new FileOutputStream(archive)){
                    byte[] buffer=new byte[32768];
                    for(String asset:new String[]{"companion/agent.bin","companion/agent.sig"}){
                        try(InputStream input=NativeRelease.open(asset)){
                            for(int n;(n=input.read(buffer))!=-1;)output.write(buffer,0,n);
                        }
                    }
                }
                String digest=sha256(archive);
                String key="agent_update_"+lease.session();
                String operation=prefs().getString(key,"");
                if(!digest.equals(prefs().getString(key+"_digest","")) || !operation.matches("[0-9a-f]{32}")){
                    operation=ManagerSetup.newOperation();
                    if(!prefs().edit().putString(key,operation).putString(key+"_digest",digest).commit())
                        throw new IOException("Unable to save agent transfer progress");
                }
                CompanionClient.Offer offer=new CompanionClient.Offer(operation,digest,(int)archive.length(),
                        "agent","NbtCompanion",version);
                int[] last={-1};
                link.call(()->{
                    link.client().transfer(offer,archive,n->{
                        int percent=15+(int)(55L*n/offer.size());
                        if(percent!=last[0]){
                            session.task.message("Installing \u00b7 "+percent+"% \u00b7 2/4 Sending agent");
                            last[0]=percent;
                        }
                    });
                    return null;
                },180000);
                if(session.bluetooth!=link || session.lease!=lease || lease.expired())
                    throw new IOException("Connection changed before the agent update");
                if(!prefs().edit().putString(key+"_pending",version).commit())
                    throw new IOException("Unable to save update receipt");
                session.task.message("Installing \u00b7 75% \u00b7 3/4 Restarting agent");
                try{
                    String reply=link.call(()->link.client().commit(offer),30000);
                    if(!reply.trim().equals("restarting"))throw new IOException("Unexpected agent update reply");
                }catch(java.io.EOFException disconnected){
                    // The old process can exit before its commit reply reaches the phone.
                    // Keep the receipt until confirmAgentUpdate reads the running version.
                    session.sessionLog.record("BLUETOOTH","Agent restart","EOF after commit. Checking version on reconnect.");
                    return "Waiting for Bluetooth to verify the agent update.";
                }catch(CompanionClient.ReplyException denied){
                    prefs().edit().remove(key+"_pending").apply();
                    throw denied;
                }finally{
                    if(prefs().contains(key+"_pending"))postCurrent(current->{
                        if(current.session.lease!=lease || current.session.bluetooth!=link)return;
                        current.closeBluetooth();
                        current.session.inventoryConfirmed=false;
                        current.session.bluetoothNeedsAttention=false;
                        current.renderSession();
                        current.restartBluetoothListener();
                    });
                }
                return "Agent restarting. Waiting for Bluetooth.";
            }finally{archive.delete();}
        },null);
    }

    private void confirmAgentUpdate(BluetoothCompanion link){
        BluetoothCompanion.Lease lease=session.lease;
        if(lease==null || session.bluetooth!=link)return;
        String key="agent_update_"+lease.session();
        String expected=prefs().getString(key+"_pending","");
        if(expected.isEmpty())return;
        if(session.taskBusy){
            main.postDelayed(()->postCurrent(current->current.confirmAgentUpdate(link)),500);
            return;
        }
        runWorker("Checking agent update",()->{
            session.task.message("Installing \u00b7 95% \u00b7 4/4 Checking agent");
            HuOverview state=link.call(()->HuOverview.parse(link.client().manageAgent("details").message()),30000);
            if(session.lease!=lease || session.bluetooth!=link)return null;
            session.bluetoothOverview=state;
            session.lastObservedOverview=state;
            session.bluetoothOverviewRead=true;
            prefs().edit().remove(key).remove(key+"_pending").remove(key+"_digest").apply();
            if(!expected.equals(state.agentVersion()))
                throw new IOException("Agent update unconfirmed. Running "+state.agentVersion()+", expected "+expected+".");
            session.task.message("Installing \u00b7 100% \u00b7 4/4 Agent updated");
            return "Bluetooth agent updated \u00b7 "+expected;
        },null);
    }

    @Override public void onInstallAgent(){
        if(storeAccessOnly()){screen.showMessage("Import an owner key in Tools to manage the agent.");return;}
        if(needRelease(CompanionActivity::onInstallAgent))return;
        if(!EnetWorkspace.connected()){
            if(!session.taskBusy)updateBluetoothAgent();
            return;
        }
        if(session.taskBusy)return;
        if(!BluetoothCompanion.permitted(this)){installAgentAfterPermission=true;requestPermissions(new String[]{Manifest.permission.BLUETOOTH_CONNECT},BLUETOOTH_PERMISSION);return;}
        if(session.lease!=null&&!session.lease.persistent()&&!session.lease.expired()){screen.showMessage("Stop the temporary Bluetooth agent before installing the persistent agent.");return;}
        if(session.listening.get()){
            session.listenerRevision++;session.bluetoothAttempts=0;session.restartRequested=false;
            BluetoothCompanion.stopListening();
        }
        hu().installAgent(value->{if(saveLease(value)){
            session.bluetoothNeedsAttention=false;session.bluetoothPairingProblem=false;session.bluetoothPhase=null;
            session.agentState=null;
            session.agentStopped=false;
            session.wiredOverviewGeneration=-1;
            closeBluetooth();renderSession();
            postCurrent(CompanionActivity::onReadHuOverview);
            if(session.selectedAddress==null)chooseBluetoothHeadUnit();
            else resumePublishedListener();
        }});
    }
    private void resumePublishedListener(){
        session.automaticBluetooth=false;
        // Keep the advertised channel and any return connection already queued by the HU.
        session.userDisconnected=false;
        session.bluetoothAttempts=1;
        if(!session.listening.get())ensureListening();
        else session.restartRequested=true;
    }
    private void restartBluetoothListener(){
        session.automaticBluetooth=false;
        session.userDisconnected=false;
        session.listenerRevision++;
        session.bluetoothAttempts=1;
        session.bluetoothNeedsAttention=false;
        session.restartRequested=session.listening.get();
        BluetoothCompanion.stopListening();
        ensureListening();
    }
    @Override public void onChooseBluetoothHeadUnit(){
        if(session.taskBusy)return;
        if(!BluetoothCompanion.permitted(this)){
            chooseHuAfterPermission=true;
            requestPermissions(new String[]{Manifest.permission.BLUETOOTH_CONNECT},BLUETOOTH_PERMISSION);return;
        }
        chooseBluetoothHeadUnit();
    }
    private void chooseBluetoothHeadUnit(){
        try{
            java.util.List<BluetoothCompanion.HeadUnit> devices=BluetoothCompanion.pairedHeadUnits(this);
            if(devices.isEmpty()){showPairingProblem("Pair the head unit in Android Bluetooth settings first.");return;}
            String[] labels=new String[devices.size()];
            for(int i=0;i<labels.length;i++)labels[i]=devices.get(i).name()+"  ("+devices.get(i).address()+")";
            new StoreSheet(this).setTitle("Select paired vehicle")
                .setItems(labels,(d,index)->{
                    session.selectedAddress=devices.get(index).address();
                    session.bluetoothPairingProblem=false;session.bluetoothNeedsAttention=false;
                    getPreferences(MODE_PRIVATE).edit().putString("selected_hu_address",session.selectedAddress)
                        .putString("selected_hu_name",devices.get(index).name()).apply();
                    screen.setHeadUnit(devices.get(index).name());
                    bluetoothProgress("Paired HU selected: "+devices.get(index).name());
                    closeBluetooth();
                    restartBluetoothListener();
                }).setNegativeButton("Cancel",null).show();
        }catch(Exception failure){showPairingProblem(safeMessage(failure));}
    }
    private boolean pairingReady(){
        try{
            List<BluetoothCompanion.HeadUnit> devices=BluetoothCompanion.pairedHeadUnits(this);
            return session.selectedAddress==null?!devices.isEmpty():devices.stream().anyMatch(d->d.address().equalsIgnoreCase(session.selectedAddress));
        }catch(Exception unavailable){return false;}
    }
    private void showPairingProblem(String reason){
        session.bluetoothPairingProblem=true;session.bluetoothNeedsAttention=true;
        bluetoothProgress(reason);
        showFailure(reason);
    }
    @Override public void onStartSsh(){
        if(session.bluetooth!=null && session.bluetooth.storeOnly()){screen.showMessage("SSH requires owner access.");return;}
        if(session.taskBusy)return;BluetoothCompanion connection=session.bluetooth;
        if(connection==null||!connection.isConnected()){screen.showMessage("Connect to the Bluetooth agent first.");return;}
        runWorker("Starting stock SSH over Bluetooth",()->{
            String result=connection.call(()->connection.client().startSsh(),30000);
            postCurrent(owner->{
                if(connection==session.bluetooth && owner.hasEthernet() && !EnetWorkspace.connected())
                    owner.hu().connectAfterStart();
            });
            return result;
        },()->markBluetoothFailure("SSH start reply was not confirmed. Check the connection before another request."));
    }
    @Override public void onAgentAutostart(boolean enabled){
        if(storeAccessOnly()){screen.showMessage("Import an owner key in Tools to manage the agent.");return;}
        WorkbenchSession enet=EnetWorkspace.peek();
        if(session.taskBusy||(enet!=null&&enet.busy))return;
        if(!EnetWorkspace.connected())return;
        HuOverview state=currentWiredOverview();
        if(!state.agentAutostart().equals(enabled?"off":"on")||state.agentVersion().equals("Absent"))return;
        if(enabled && HuOverview.compare(state.agentVersion(),"0.2.31-dev")==HuOverview.Version.OLDER){
            screen.showMessage("Update the agent for separate autostart settings.");return;
        }
        manageAgent(enabled?"enable":"disable");
    }
    @Override public void onRemoveAgent(){
        WorkbenchSession current=EnetWorkspace.peek();
        if(session.taskBusy||current==null||!EnetWorkspace.connected())return;
        long generation=current.ssh.generation();
        new StoreSheet(this).setTitle("Remove Bluetooth agent?")
            .setMessage("Removes the installed agent and its phone enrollment, and disconnects Bluetooth. The store and stock SSH stay installed. Installing the agent again requires ENET SSH access.")
            .setNegativeButton("Cancel",null).setPositiveButton("Remove agent",(d,w)->{if(current==EnetWorkspace.peek()&&generation==current.ssh.generation())manageAgent("remove");}).show();
    }
    private void manageAgent(String action){
        if(!"remove".equals(action) && storeAccessOnly()){screen.showMessage("Import an owner key in Tools to manage the agent.");return;}
        WorkbenchSession enet=EnetWorkspace.peek();
        if(session.taskBusy||(enet!=null&&enet.busy))return;
        if(!EnetWorkspace.connected())return;
        invalidateAutostartState();
        hu().agentControl(action,result->{session.agentState=result;if(!result.installed())clearAgentEnrollment();renderSession();postCurrent(CompanionActivity::onReadHuOverview);});
    }
    private void invalidateAutostartState(){
        session.wiredOverviewGeneration=-1;
        session.bluetoothOverviewRead=false;
        session.bluetoothOverview=HuOverview.empty();
        renderAutostartState();
    }
    private void clearAgentEnrollment(){
        session.listenerRevision++;
        session.agentStopped=false;
        BluetoothCompanion.stopListening();closeBluetooth();session.lease=null;session.inventoryConfirmed=false;session.inventory=Map.of();
        prefs().edit().remove("lease_session").remove("lease_pin").remove("lease_expiry").apply();
        try{CompanionCredentials.forget(this);}catch(Exception error){session.sessionLog.record("ERROR","Clear removed agent identity",safeMessage(error));}
    }
    @Override public void onReviewOperation(){
        StoreOperationState previous=new StoreOperationJournal(getApplicationContext()).read();
        if(previous.target.startsWith("BT:")){
            BluetoothCompanion connection=session.bluetooth;
            if(connection==null||!connection.isConnected()){screen.showMessage("The car has not connected yet, so the previous Bluetooth operation was not queried.");return;}
            runWorker("Checking previous Bluetooth operation",()->queryUncertainOperation(connection),null);
        }else hu().review(session.storeBundle);
    }
    @Override public void onCheckStore(){if(!session.taskBusy&&prepareKit(CompanionActivity::onCheckStore)){if(session.storeBundle!=null)EnetWorkspace.peek().managerBundle=session.storeBundle;hu().checkStore();}}
    @Override public void onOperationStatus(){if(!session.taskBusy)hu().operationStatus();}
    private void prepareEnet(){
        WorkbenchSession enet=EnetWorkspace.peek();if(enet==null)return;
        if(enet.sessionLog==null)enet.sessionLog=session.sessionLog;
        if(enet.hostTrust==null)enet.hostTrust=new SshTrustStore(this);
        enet.appVersion=appVersion();
        if(enet.enetEvidence==null)enet.enetEvidence=new EnetEvidence(getFilesDir(),enet.appVersion);
        enet.ssh.observeCommands((label,result)->{if(enet.sessionLog!=null)enet.sessionLog.record("SSH",label,"Exit: "+result.exitCode()+"\nSTDOUT:\n"+result.output()+"\nSTDERR:\n"+result.stderr());});
        enet.task.attach(session.enetOwner,snap->{
            enet.busy=snap.busy();if(!snap.busy())enet.unlocking=false;
            if(snap.failed())refreshFailed=true;
            boolean removal=snap.label().equals("Removing Store and Bluetooth")||snap.label().equals("Preparing Store reinstall");
            if(snap.busy()||!session.task.snapshot().busy())screen.setBusy(snap.busy(),snap.busy()?
                    removal&&!snap.message().isEmpty()?snap.message():progressLabel(snap):"");
            if(!snap.busy() && snap.message()!=null&&!snap.message().isEmpty()){
                if(snap.failed())showFailure(snap.message());else screen.showMessage(snap.message());
            }
            renderSession();
        });
    }
    private InlineHu hu(){prepareEnet();return new InlineHu(this,EnetWorkspace.peek(),()->postCurrent(CompanionActivity::onReadHuOverview));}

    @Override public void onActivityResult(int requestCode,int resultCode,Intent data) {
        super.onActivityResult(requestCode,resultCode,data);
        if(requestCode==INSTALL_PERMISSION){
            if(getPackageManager().canRequestPackageInstalls())onAndroidInstall();
            else screen.showMessage("Enable installation from NBT Store to update this app.");
            return;
        }
        if(requestCode==PICK_RELEASE){
            if(resultCode==RESULT_OK && data!=null && data.getData()!=null)
                downloadRelease(null,null,data.getData(),null);
            return;
        }
        if(requestCode==EXPORT_OWNER || requestCode==IMPORT_OWNER){
            if(resultCode==RESULT_OK && data!=null && data.getData()!=null)
                ownerPassword(requestCode==EXPORT_OWNER,data.getData());
            return;
        }
        if(requestCode==SAVE_LOG||requestCode==SAVE_LAST) {
            if(resultCode!=RESULT_OK||data==null||data.getData()==null) { session.sessionLog.record("EXPORT","Session log export cancelled",""); return; }
            Uri uri=data.getData();
            runWorker("Saving session log",()->{
                try(OutputStream output=getContentResolver().openOutputStream(uri,"wt")) { if(output==null)throw new IOException("Cannot open selected destination"); session.sessionLog.exportTo(output,diagnosticSummary(),requestCode==SAVE_LAST?1:0); output.flush(); }
                return "Log saved.";
            },null);
            return;
        }

        if(requestCode==PICK_NBTPKG){
            if(resultCode!=RESULT_OK||data==null||data.getData()==null){screen.showMessage("No .nbtpkg selected.");return;}
            verifyLocalPackage(data.getData(),false);
        }
    }

    private void verifyLocalPackage(Uri uri,boolean external){
        runWorker("Verifying .nbtpkg",()->{
            if(external){
                String column=android.provider.OpenableColumns.DISPLAY_NAME;
                String name=uri.getLastPathSegment();
                try(android.database.Cursor cursor=getContentResolver().query(uri,new String[]{column},null,null,null)){
                    if(cursor!=null&&cursor.moveToFirst()&&cursor.getColumnIndex(column)>=0)
                        name=cursor.getString(cursor.getColumnIndexOrThrow(column));
                }
                if(name==null||!name.toLowerCase(Locale.ROOT).endsWith(".nbtpkg"))
                    throw new IOException("Choose a .nbtpkg file to open in NBT Store.");
            }
            File dir=new File(getFilesDir(),"nbtpkg-cache");
            try(InputStream in=getContentResolver().openInputStream(uri)){
                if(in==null)throw new IOException("Cannot open selected document");
                try(java.io.BufferedInputStream buffered=new java.io.BufferedInputStream(in)){
                    if(SystemPackage.system(buffered)){
                        SystemPackage part=NativeRelease.verifySystem(buffered);
                        session.afterRelease=current->current.confirmSystemPackage(part);
                        return null;
                    }
                    return verifyPlugin(buffered,dir);
                }
            }
        },null);
    }

    private void confirmSystemPackage(SystemPackage part){
        boolean core=part.id.equals("nbt-core");
        new StoreSheet(this).setTitle((core?"NBT Core ":"iDrive Store ")+part.version)
            .setMessage("Signature verified. Save this version on the phone? You can start installation after saving.")
            .setNegativeButton("Cancel",null).setPositiveButton("Use version",(d,w)->{
                WorkbenchSession target=EnetWorkspace.peek();
                if(session.taskBusy || target!=null && target.busy){
                    screen.showMessage("Wait for the HU operation to finish before changing components.");return;
                }
                session.afterRelease=current->{
                    current.session.latestRelease=null;
                    current.session.channelRevision++;
                    current.session.kitChecking=false;
                    current.session.deferredArchive=null;
                    current.showRelease(NativeRelease.current(),true);
                    current.renderSession();
                    if(!EnetWorkspace.connected() && (current.session.bluetooth==null || !current.session.bluetooth.isConnected())){
                        current.screen.showMessage("Saved offline. Connect ENET to install it.");return;
                    }
                    boolean wired=EnetWorkspace.connected();
                    WorkbenchSession hu=EnetWorkspace.peek();
                    long generation=wired?hu.ssh.generation():-1;
                    BluetoothCompanion link=current.session.bluetooth;
                    NativeRelease selected=NativeRelease.current();
                    new StoreSheet(current).setTitle("Install "+(core?"NBT Core":"iDrive Store")+" "+part.version+"?")
                        .setMessage(core?"Install only Core. Store stays unchanged.":"Install only Store on the connected HU. Core stays unchanged.")
                        .setNegativeButton("Later",null).setPositiveButton("Install",(dialog,which)->{
                            if(selected!=NativeRelease.current() || wired!=EnetWorkspace.connected() ||
                                    (wired?(hu!=EnetWorkspace.peek() || generation!=hu.ssh.generation() || hu.busy):
                                            (link!=current.session.bluetooth || link==null || !link.isConnected()))){
                                current.screen.showMessage("Connection or selection changed. Open installation again.");return;
                            }
                            if(core)current.onInstallAgent();
                            else if(EnetWorkspace.connected())current.onInstallStore();
                            else current.onUpdateStore();
                        }).show();
                };
                runWorker("Saving signed component",()->{useComponents(part);return null;},null);
            }).show();
    }

    private String verifyPlugin(InputStream in,File dir)throws Exception{
                NbtpkgArchive.Verified verified=NbtpkgArchive.verify(in,dir);
                prefs().edit().remove("auto_"+verified.sha256).apply();
                session.nbtpkg=verified;
                session.sessionLog.record("NBTPKG","Local package verified",verified.summary());
                session.openVerifiedPackage=true;
                if(verified.manifest.laterFormat) return "Package verified with later-format fields. Install is blocked until those fields are supported.\n"+verified.summary();
                return "Package verified.\n"+verified.summary();
    }

    @Override public void onRequestPermissionsResult(int requestCode,String[] permissions,int[] grantResults) {
        super.onRequestPermissionsResult(requestCode,permissions,grantResults);
        if(requestCode==BLUETOOTH_PERMISSION) {
            boolean install=installAgentAfterPermission,choose=chooseHuAfterPermission;
            installAgentAfterPermission=false;chooseHuAfterPermission=false;
            session.bluetoothPermissionDenied=grantResults.length==0||grantResults[0]!=android.content.pm.PackageManager.PERMISSION_GRANTED;
            boolean setup=setupAfterPermission;setupAfterPermission=false;
            if(!session.bluetoothPermissionDenied){if(setup)onSetup();else if(install)onInstallAgent();else if(choose)chooseBluetoothHeadUnit();else onCheckBluetooth();}
            else showFailure("Allow Nearby devices in Android to check the Bluetooth connection.");
            renderLinkDetails(EnetWorkspace.connected(),false);
        }
    }

    private void ensureListening() {
        if(EnetWorkspace.connected() && !prefs().getString("lease_host","").isEmpty() &&
                !prefs().getString("lease_host","").equals(EnetWorkspace.peek().ssh.verifiedFingerprint()))return;
        if(isFinishing()||session.pausedAt!=0||session.userDisconnected||session.agentStopped||(session.lease!=null&&session.lease.expired())||session.bluetoothNeedsAttention)return;
        if(session.bluetooth!=null&&session.bluetooth.isConnected())return;
        if(!BluetoothCompanion.permitted(this))return;
        if(session.bluetoothAttempts<=0 || session.selectedAddress==null)return;
        if(!session.listening.compareAndSet(false,true))return;
        int revision=++session.listenerRevision;
        boolean automatic=session.automaticBluetooth;
        session.restartRequested=false;
        session.bluetoothAttempts--;postCurrent(CompanionActivity::renderSession);
        BluetoothCompanion.Lease lease=session.lease;
        String target=session.selectedAddress;
        session.sessionLog.record("BLUETOOTH","Waiting for the car",target.isEmpty()?"Listening for NbtStoreDebug":"Publishing NbtStoreDebug and signaling the paired HU");
        long listenStart=System.nanoTime();
        session.sessionLog.record("BLUETOOTH","Listener mode",automatic?"Automatic, 22 seconds":"Manual, 40 seconds");
        new Thread(()->{
            boolean listenAgain=false;
            try{
                BluetoothCompanion received;
                for(int attempt=0;;attempt++){
                    try{
                        received=BluetoothCompanion.acceptFromCar(getApplicationContext(),lease,target,
                        line->session.sessionLog.record("BLUETOOTH","RFCOMM",line),
                        stage->{if(session.lease==lease && session.listenerRevision==revision){
                            if(stage==BluetoothCompanion.Stage.CERTIFICATE)
                                session.sessionLog.elapsed("HU answered over Bluetooth",listenStart);
                            session.bluetoothPhase=stage;
                            if(stage!=BluetoothCompanion.Stage.NO_REPLY)session.lastBluetoothProgress=stage;
                            bluetoothProgress(stage.label);
                            if(!automatic && stage==BluetoothCompanion.Stage.NO_REPLY)postCurrent(current->{
                                if(session.listenerRevision==revision && session.bluetoothPhase==stage && session.bluetoothAttempts==0)current.showFailure("The HU did not call back. Wake it and retry Bluetooth, or connect over ENET to check the agent.");
                            });
                        }},!automatic);
                        break;
                    }catch(BluetoothCompanion.MissingGreeting lost){
                        if(attempt!=0 || session.listenerRevision!=revision || session.lease!=lease || session.userDisconnected)throw lost;
                        session.sessionLog.record("BLUETOOTH","Retrying callback","No agent greeting. Keeping the published Store listener.");
                    }
                }
                BluetoothCompanion connection=received;
                if(session.lease!=lease||(lease!=null&&lease.expired())||session.listenerRevision!=revision){
                    connection.close();
                    return;
                }
                main.post(()->{
                    CompanionActivity current=session.owner.get();
                    if(current==null || current.isDestroyed() || current.isFinishing() ||
                            session.lease!=lease || session.listenerRevision!=revision || (lease!=null&&lease.expired())){
                        connection.close();
                        return;
                    }
                    current.finishLink(connection,listenStart);
                });
            }catch(Exception failure){
                String reason=safeMessage(failure);
                session.sessionLog.record("BLUETOOTH","Still waiting",reason);
                listenAgain=reason.contains("has not opened the link yet");
                if(session.listenerRevision!=revision)return;
                if(automatic && session.bluetoothPhase!=BluetoothCompanion.Stage.CERTIFICATE){
                    // Passive reconnect is one attempt. Preserve explicit errors for manual operations.
                    listenAgain=false;
                    session.bluetoothAttempts=0;
                    session.bluetoothPhase=null;
                    session.bluetoothStage="";
                    return;
                }
                if(session.lease==lease&&(lease==null||!lease.expired())&&!listenAgain){
                    session.bluetoothNeedsAttention=true;
                    if(reason.startsWith("Pair the selected HU")||reason.startsWith("Turn on Bluetooth"))
                        postCurrent(current->current.showPairingProblem(reason));
                    else if(session.bluetoothPhase==BluetoothCompanion.Stage.CERTIFICATE){
                        bluetoothProgress("Secure Bluetooth verification failed. Check this HU and its enrollment over ENET.");
                        markBluetoothFailure("The secure Bluetooth check failed: "+reason);
                    }else{
                        bluetoothProgress("Bluetooth could not connect. Retry for the saved HU.");
                        markBluetoothFailure("Bluetooth connection failed: "+reason);
                    }
                }
            }finally{
                boolean retry=listenAgain;
                main.post(()->{
                    session.listening.set(false);postCurrent(CompanionActivity::renderSession);
                    if(retry || session.restartRequested)postCurrent(CompanionActivity::ensureListening);
                });
            }
        },"companion-listen").start();
    }

    private void bluetoothProgress(String message){
        session.bluetoothStage=message;
        session.sessionLog.record("BLUETOOTH","Connection stage",message);
        postCurrent(current->current.renderLinkDetails(EnetWorkspace.connected(),session.bluetooth!=null&&session.bluetooth.isConnected()));
    }

    @Override public void onReadHuOverview(){
        WorkbenchSession enet=EnetWorkspace.peek();
        if(session.taskBusy||(enet!=null&&enet.busy))return;
        invalidateAutostartState();
        if(EnetWorkspace.connected()){
            long generation=enet.ssh.generation();
            Runnable refresh=()->postCurrent(current->{
                if(EnetWorkspace.peek()==enet && EnetWorkspace.connected() && generation==enet.ssh.generation())
                    current.requestWiredOverview(enet);
            });
            if(!hu().checkPendingLifecycle(refresh))requestWiredOverview(enet);
            return;
        }
        BluetoothCompanion connection=session.bluetooth;
        if(connection!=null&&connection.isConnected()){
            requestBluetoothOverview(connection);
        }else screen.showMessage("Connect to the head unit to refresh its details.");
    }
    private void requestBluetoothOverview(BluetoothCompanion connection){
        runWorker("Reading HU details over Bluetooth",()->{
            CompanionClient.Status status=connection.call(()->connection.client().status(),15000);
            HuOverview observed=readBluetoothOverview(connection,status);
            if(connection==session.bluetooth&&connection.isConnected()){
                session.status=status;
                reconcileInstalledStore(connection,status);
                if(observed.storeAbsent() && status.storeDigest().isEmpty() && session.lease!=null && !connection.storeOnly()){
                    StoreOperationJournal journal=new StoreOperationJournal(getApplicationContext());
                    StoreOperationState previous=journal.read();
                    if(previous.phase==StoreOperationState.Phase.FILES_CHECKED_START_UNKNOWN && sameEnrolledCar(previous))
                        journal.confirmedRemoval(previous,ManagerSetup.newOperation(),previous.kit,"BT:"+session.lease.serverCertificateSha256());
                }
                session.bluetoothOverview=observed;
                session.bluetoothOverviewRead=true;
                session.lastObservedOverview=observed;
                PendingReceipt receipt=PendingReceipt.read(prefs());
                if(!connection.storeOnly() && receipt!=null && receipt.offer!=null &&
                        "store".equals(receipt.offer.kind()) && "COMMIT_SENT".equals(receipt.phase))
                    queryUncertainOperation(connection);
            }
            return null;
        },null);
    }
    private void requestWiredOverview(WorkbenchSession enet){
        long generation=enet.ssh.generation();
        hu().readOverview(info->{
            if(EnetWorkspace.peek()!=enet||!EnetWorkspace.connected()||generation!=enet.ssh.generation())return;
            session.wiredOverviewGeneration=generation;
            showWiredOverview(info);
        });
    }

    private HuOverview readBluetoothOverview(BluetoothCompanion connection,CompanionClient.Status status)throws Exception{
        return connection.call(()->{
            try{return HuOverview.parse(connection.client().manageAgent("details").message());}
            catch(IOException unsupported){
                session.sessionLog.record("BLUETOOTH","HU details unavailable",safeMessage(unsupported));
                try{
                    CompanionClient.AgentState state=connection.client().manageAgent("status");
                    return new HuOverview(status.storeDigest(),"unknown",state.installed()?"Unreported":"Absent",
                            state.installed()?state.autostart()?"on":"off":"unknown",false);
                }catch(IOException unavailable){return new HuOverview(status.storeDigest(),"unknown","","unknown",false);}
            }
        },15000);
    }

    private void finishLink(BluetoothCompanion connection,long listenStart){
        if(session.lease==null){
            session.lease=connection.negotiatedLease();
            // Store only public server identity metadata, never a privilege flag.
            saveLease(session.lease);
        }
        prefs().edit().putString("store_only_session",connection.storeOnly()?session.lease.session():"").apply();
        String peer=connection.peerAddress();
        if(!peer.isEmpty())session.selectedAddress=peer;
        session.bluetoothOverviewRead=false;
        session.bluetoothOverview=HuOverview.empty();
        session.agentState=null;
        session.inventory=Map.of();
        session.inventoryConfirmed=false;
        session.status=connection.initialStatus();
        session.agentStopped=false;
        session.bluetoothAttempts=0;
        session.nextPing=android.os.SystemClock.elapsedRealtime()+30000;
        session.automaticBluetooth=false;
        session.bluetooth=connection;
        if(!EnetWorkspace.connected())getPreferences(MODE_PRIVATE).edit().putString("last_route","Bluetooth").apply();
        session.sessionLog.elapsed("Store ready over Bluetooth",listenStart);
        postCurrent(current->{
            if(connection!=session.bluetooth)return;
            current.renderSession();
            if(!connection.storeOnly())current.confirmAgentUpdate(connection);
            current.refreshVisibleBluetoothData(connection);
        });
    }

    private void refreshVisibleBluetoothData(BluetoothCompanion link){
        if(link!=session.bluetooth || !link.isConnected() || session.taskBusy || session.task.snapshot().busy()
                || session.pausedAt!=0 || (screen.selectedTab()!=0 && EnetWorkspace.connected()))return;
        if(screen.selectedTab()==1 && !session.bluetoothOverviewRead)requestBluetoothOverview(link);
        else if(screen.selectedTab()==0)onStoreVisible();
    }

    private WorkbenchSession inventoryOwner;
    private long inventoryEpoch=-1;
    private boolean wiredPluginsCurrent(){
        return inventoryOwner!=null && inventoryOwner==EnetWorkspace.peek() && EnetWorkspace.connected()
                && inventoryOwner.ssh.generation()==inventoryEpoch && session.pluginLink==null;
    }

    private static String wiredPluginRequest(WorkbenchSession owner,long epoch,String op,
            CompanionClient.Plugin plugin,String action)throws Exception{
        SshClient ssh=owner.ssh;
        ssh.requireWiredInstall();
        if(owner!=EnetWorkspace.peek() || epoch!=ssh.generation())throw new IOException("ENET connection changed.");
        SshClient.Result node=ssh.execute(BootstrapPreflight.NODE_PROBE,null,15000);
        if(node.exitCode()!=0)throw new IOException("Cannot identify the connected head unit.");
        boolean remote=QnxReadCommands.throughOmap(BootstrapPreflight.omapCommand(node.output()));
        String command=CompanionRamTarget.pluginCommand(remote,op,action,plugin==null?"":plugin.id(),
                plugin==null?0:plugin.source(),plugin==null?"":plugin.version());
        ssh.requireWiredInstall();
        if(owner!=EnetWorkspace.peek() || epoch!=ssh.generation())throw new IOException("ENET connection changed.");
        SshClient.Result answer=ssh.execute(command,null,plugin==null?15000:45000);
        if(owner!=EnetWorkspace.peek() || epoch!=ssh.generation())throw new IOException("ENET changed. Refresh installed apps.");
        String output=answer.output().replace("\r\n","\n");
        if(answer.exitCode()!=0 || plugin!=null && !("\n"+output+"\n").contains("\nstatus=complete\n")){
            String detail=(answer.stderr()+"\n"+output).trim();
            if(plugin==null)throw new IOException("Update Store on the HU to read plugins over ENET. "+detail);
            int status=output.indexOf("status=");
            if(status>=0)detail=output.substring(status).split("\n",2)[0];
            throw new IOException("HU did not confirm "+action+". "+detail.substring(0,Math.min(detail.length(),240)));
        }
        return output;
    }

    private void readWiredPlugins(boolean requested,boolean manage){
        WorkbenchSession wired=EnetWorkspace.peek();
        if(wired==null || wired.busy || session.taskBusy || pendingStoreReads>0)return;
        long epoch=wired.ssh.generation();
        pendingStoreReads++;
        nextStoreSync=android.os.SystemClock.elapsedRealtime()+10000;
        worker.execute(()->{
            try{
                String request=ManagerSetup.newOperation();
                var fresh=CompanionClient.wiredInventory(wiredPluginRequest(wired,epoch,request,null,"inventory"),request);
                postCurrent(owner->{
                    if(wired!=EnetWorkspace.peek() || epoch!=wired.ssh.generation() || !EnetWorkspace.connected())return;
                    owner.inventoryOwner=wired;owner.inventoryEpoch=epoch;
                    owner.applyInventory(null,request,fresh);
                    if(manage)owner.showPlugins(null,request,fresh);
                    else if(requested && fresh.omitted()>0)owner.screen.showMessage("Some installed plugins could not be read.");
                });
            }catch(Exception e){
                session.sessionLog.record("ENET","Plugin list",safeMessage(e));
                postCurrent(owner->{
                    if(wired!=EnetWorkspace.peek() || epoch!=wired.ssh.generation())return;
                    session.inventoryConfirmed=false;session.inventory=Map.of();
                    owner.screen.showInventory(null,false);owner.screen.refreshPluginDetails();
                    if(requested)owner.showFailure(safeMessage(e));
                });
            }finally{main.post(()->pendingStoreReads--);}
        });
    }

    private int pendingStoreReads;
    private long nextStoreSync;
    @Override public void onStoreVisible(){syncPlugins(false,false,null);}
    @Override public void onRefreshInventory(){syncPlugins(true,false,null);}
    @Override public void onManagePlugins(){syncPlugins(true,true,null);}

    // Serialise reads with mutations on the existing worker. A passive snapshot
    // must not replace a newer action or follow the user to another vehicle.
    private void syncPlugins(boolean requested,boolean manage,CompanionClient.Offer installed){
        if(EnetWorkspace.connected() && installed==null){readWiredPlugins(requested,manage);return;}
        BluetoothCompanion link=session.bluetooth;
        if(link==null || !link.isConnected()){
            if(requested)screen.showMessage("Connect to the car to read installed plugins.");
            return;
        }
        if(!requested && (pendingStoreReads>0 || session.pausedAt!=0 || session.taskBusy ||
                session.task.snapshot().busy() || screen.selectedTab()!=0))return;
        if(pendingStoreReads>0 && installed==null && (!manage || pendingStoreReads>=2))return;
        final int revision=foregroundRevision;
        pendingStoreReads++;
        nextStoreSync=android.os.SystemClock.elapsedRealtime()+10000;
        worker.execute(()->{
            try{
                if(session.bluetooth!=link || (!requested && session.task.snapshot().busy()))return;
                CompanionClient.Status known=session.status;
                CompanionClient.Status status=known!=null && !requested && !manage && installed==null?known:
                        link.call(()->link.client().status(),15000);
                CompanionClient.Inventory fresh=link.call(()->link.client().inventory(),15000);
                if(requested || !fresh.equals(session.pluginList)){
                    session.sessionLog.record("BLUETOOTH","Plugin list","Received "+fresh.plugins().size()+", omitted "+fresh.omitted());
                    for(CompanionClient.Plugin p:fresh.plugins())
                        session.sessionLog.record("BLUETOOTH","Plugin",p.id()+" source="+p.source()+" version="+p.version()+" enabled="+p.enabled()+" autostart="+p.autostart());
                }
                postCurrent(owner->{
                    if(session.bluetooth!=link || !link.isConnected() || EnetWorkspace.connected() ||
                       (!requested && (owner!=this || revision!=foregroundRevision || session.task.snapshot().busy())))return;
                    session.status=status;
                    owner.applyInventory(link,status.storeDigest(),fresh);
                    if(manage)owner.showPlugins(link,status.storeDigest(),fresh);
                    if(installed!=null){
                        String id=installed.app();
                        for(CatalogRelease release:session.releases)if(release.id.equals(id)){id=release.huId;break;}
                        Map<String,String> versions=pluginVersions(fresh);
                        String actual=versions.getOrDefault(id,versions.get(installed.app()));
                        if(!installed.version().equals(actual))owner.showFailure("HU accepted "+installed.app()+" "+installed.version()+
                                (actual==null?" but it is missing from the plugin list.":" but reports version "+actual+".")+" Refresh the list.");
                        else owner.screen.showMessage("Installed "+installed.app()+" "+actual);
                    }else if(requested && fresh.omitted()!=0){
                        owner.refreshFailed=true;
                        owner.screen.showMessage("Some installed plugins could not be read.");
                    }
                });
            }catch(Exception error){
                session.sessionLog.record("BLUETOOTH","Store sync unavailable",safeMessage(error));
                postCurrent(owner->{
                    if(session.bluetooth!=link || (!requested && session.task.snapshot().busy()))return;
                    session.inventoryConfirmed=false;
                    owner.screen.showInventory(null,false);
                    owner.screen.refreshPluginDetails();
                    if(requested){
                        owner.refreshFailed=true;
                        owner.showFailure(installed!=null?"The installation could not be verified. Refresh installed apps.":
                                "Could not read installed plugins. Check Bluetooth and refresh.");
                    }
                });
            }finally{main.post(()->pendingStoreReads--);}
        });
    }

    private void applyInventory(BluetoothCompanion link,String kit,CompanionClient.Inventory fresh){
        boolean changed=session.pluginLink!=link || !fresh.equals(session.pluginList)
                || !session.inventoryConfirmed || !kit.equals(session.pluginKit);
        session.pluginList=fresh;session.pluginLink=link;session.pluginKit=kit;
        session.inventory=pluginVersions(fresh);
        session.inventoryConfirmed=fresh.omitted()==0 || !fresh.plugins().isEmpty();
        screen.showInventory(session.inventory,session.inventoryConfirmed);
        if(changed)screen.refreshPluginDetails();
    }

    private static Map<String,String> pluginVersions(CompanionClient.Inventory list){
        Map<String,String> versions=new HashMap<>();
        for(var plugin:list.plugins()){
            if(plugin.source()==0)versions.put(plugin.id(),plugin.version());
            else versions.putIfAbsent(plugin.id(),plugin.version());
        }
        return Map.copyOf(versions);
    }

    private static String pluginName(CompanionClient.Plugin plugin){
        return plugin.id().equals("NbtAad")?"Android Auto":plugin.id();
    }
    private void showPlugins(BluetoothCompanion link,String kit,CompanionClient.Inventory list){
        if(link==null?!wiredPluginsCurrent():link!=session.bluetooth || !link.isConnected())return;
        if(list.plugins().isEmpty()){
            screen.showMessage(list.omitted()==0?"No plugins found.":"Could not read the plugins on this HU.");
            return;
        }
        List<String> rows=new ArrayList<>();
        for(CompanionClient.Plugin plugin:list.plugins()){
            String version=plugin.version().equals("unknown")?"Version unavailable":plugin.version();
            if(plugin.kind()==2){rows.add(pluginName(plugin)+" \u00b7 "+version+"\nInstalled program");continue;}
            rows.add(pluginName(plugin)+" \u00b7 "+version+"\n"+(plugin.source()==0?"Application":"Data")+
                " \u00b7 "+(plugin.enabled()==1?"Enabled":plugin.enabled()==0?"Disabled":"State unavailable")+
                (plugin.autostart()==1?" \u00b7 Autostart on":plugin.autostart()==0?" \u00b7 Autostart off":""));
        }
        new StoreSheet(this).setTitle(list.omitted()==0?"Plugins":"Plugins \u00b7 "+list.omitted()+" unreadable")
            .setItems(rows.toArray(new String[0]),(dialog,index)->pluginMenu(link,kit,list.plugins().get(index)))
            .setNegativeButton("Close",null).show();
    }
    @Override public CompanionClient.Plugin pluginState(String id){
        CompanionClient.Inventory list=session.pluginList;
        if(!session.inventoryConfirmed || list==null || (EnetWorkspace.connected()?!wiredPluginsCurrent():session.pluginLink==null || session.pluginLink!=session.bluetooth))return null;
        CompanionClient.Plugin fallback=null;
        for(CompanionClient.Plugin p:list.plugins())if(p.id().equals(id)){
            if(p.source()==0)return p;
            fallback=p;
        }
        return fallback;
    }
    @Override public void onPluginAction(CompanionClient.Plugin plugin,String action){
        if(!plugin.equals(pluginState(plugin.id())) || session.taskBusy){
            screen.showMessage("Refresh installed apps before changing this plugin.");return;
        }
        pluginMenu(session.pluginLink,session.pluginKit,plugin,action);
    }

    private void pluginMenu(BluetoothCompanion link,String kit,CompanionClient.Plugin plugin){
        pluginMenu(link,kit,plugin,null);
    }
    private void pluginMenu(BluetoothCompanion link,String kit,CompanionClient.Plugin plugin,String requested){
        if(!kit.equals(session.pluginKit) || !plugin.equals(pluginState(plugin.id())) ||
                (link==null?!wiredPluginsCurrent():link!=session.bluetooth || !link.isConnected())){
            screen.showMessage("Refresh installed apps before changing this plugin.");return;
        }
        if(plugin.kind()==2){screen.showMessage(pluginName(plugin)+" "+plugin.version()+" is installed. Running state unavailable.");return;}
        Map<String,String> options=new java.util.LinkedHashMap<>();
        if(plugin.source()==0 && plugin.enabled()==1){
            options.put("Start now","start");options.put("Stop now","stop");
        }
        if(plugin.enabled()<2){
            if(plugin.enabled()==1)options.put("Disable","disable");else options.put("Enable","enable");
        }
        if(plugin.kind()!=3 && plugin.autostart()<2){
            if(plugin.autostart()==1)options.put("Turn off autostart","auto-off");else options.put("Turn on autostart","auto-on");
        }
        if(plugin.enabled()<2)options.put("Remove plugin","remove");
        if(options.isEmpty()){screen.showMessage("Plugin state unavailable. Refresh the list.");return;}
        if(requested!=null){
            if(options.containsValue(requested))confirmPluginAction(link,kit,plugin,requested);
            else screen.showMessage("This action is unavailable for this plugin.");
            return;
        }
        String[] labels=options.keySet().toArray(new String[0]);
        new StoreSheet(this).setTitle(pluginName(plugin)).setItems(labels,(d,i)->
            confirmPluginAction(link,kit,plugin,options.get(labels[i]))).setNegativeButton("Cancel",null).show();
    }
    private void confirmPluginAction(BluetoothCompanion link,String kit,CompanionClient.Plugin plugin,String action){
        if(!"remove".equals(action)){applyPlugin(link,kit,plugin,action);return;}
        new StoreSheet(this).setTitle("Remove "+pluginName(plugin)+"?")
            .setMessage(plugin.kind()==3?"Remove the installed package files? Stop the plugin first.":"Move the plugin folder to a backup on this HU? Separate programs and settings will be kept.")
            .setNegativeButton("Cancel",null).setPositiveButton("Remove",(dialog,w)->applyPlugin(link,kit,plugin,action)).show();
    }
    private void applyPlugin(BluetoothCompanion link,String kit,CompanionClient.Plugin plugin,String action){
        if(!kit.equals(session.pluginKit) || !plugin.equals(pluginState(plugin.id())) || session.taskBusy)return;
        if(link==null){
            if(!wiredPluginsCurrent() || inventoryOwner.busy)return;
            WorkbenchSession wired=inventoryOwner;
            long epoch=inventoryEpoch;
            runWorker(pluginName(plugin)+" \u00b7 "+action,()->{
                wiredPluginRequest(wired,epoch,ManagerSetup.newOperation(),plugin,action);
                try{
                    String request=ManagerSetup.newOperation();
                    var fresh=CompanionClient.wiredInventory(wiredPluginRequest(wired,epoch,request,null,"inventory"),request);
                    postCurrent(owner->{
                        if(wired==EnetWorkspace.peek() && wired.ssh.generation()==epoch && EnetWorkspace.connected()){
                            owner.inventoryOwner=wired;owner.inventoryEpoch=epoch;owner.applyInventory(null,request,fresh);
                        }
                    });
                }catch(Exception e){
                    session.sessionLog.record("ENET","After plugin action",safeMessage(e));
                    return "HU accepted the action. Refresh installed apps to check the result.";
                }
                return "HU accepted "+action+" for "+pluginName(plugin)+".";
            },null);
            return;
        }
        if(link!=session.bluetooth || !link.isConnected() || session.taskBusy)return;
        runWorker(pluginName(plugin)+" \u00b7 "+action,()->{
            String result=link.call(()->link.client().applyAction(kit,action,plugin),130000);
            if(link==session.bluetooth){
                try{
                    CompanionClient.Inventory updated=link.call(()->link.client().inventory(),30000);
                    postCurrent(owner->{if(link==session.bluetooth)owner.applyInventory(link,kit,updated);});
                    if(updated.omitted()!=0)return "Plugin changed. Some entries could not be read.";
                }catch(IOException error){
                    postCurrent(owner->{if(link==session.bluetooth){
                        session.inventoryConfirmed=false;
                        owner.screen.showInventory(null,false);
                        owner.screen.refreshPluginDetails();
                    }});
                    return "Plugin changed. Refresh to confirm its state.";
                }
            }
            return result;
        },()->markBluetoothFailure("Plugin action not confirmed. Check its state before trying again."));
    }
    private boolean retireUnstartedStore(BluetoothCompanion link,PendingReceipt receipt,String result)throws IOException{
        if(receipt==null || receipt.offer==null || !CompanionReceiptState.storeDidNotStart(result) || link!=session.bluetooth || link.storeOnly()
                || session.lease==null || !receipt.leaseSession.equals(session.lease.session())
                || !"COMMIT_SENT".equals(receipt.phase) || !"store".equals(receipt.offer.kind())
                || !PendingReceipt.sameState(receipt,PendingReceipt.read(prefs())))return false;
        StoreOperationJournal journal=new StoreOperationJournal(getApplicationContext());
        StoreOperationState state=journal.read();
        if(!state.operation.equals(receipt.offer.operation()) || !state.target.equals("BT:"+session.lease.serverCertificateSha256())
                || (state.phase!=StoreOperationState.Phase.MAY_HAVE_RUN && state.phase!=StoreOperationState.Phase.FAILED_BEFORE_EXECUTION))return false;
        journal.save(state.with(StoreOperationState.Phase.FAILED_BEFORE_EXECUTION));
        if(!prefs().edit().putString("unstarted_store_operation",state.operation).remove("receipt_operation").commit())
            throw new IOException("Refresh Manage HU to finish checking the previous install.");
        session.sessionLog.record("STORE","Installer did not start",state.operation+"\n"+result);
        session.refreshAfterAction=true;
        return true;
    }

    private void reconcileInstalledStore(BluetoothCompanion link,CompanionClient.Status live)throws IOException{
        if(link!=session.bluetooth || !link.isConnected() || link.storeOnly() || session.lease==null ||
                session.lease.expired() || live.storeDigest().isEmpty() || live.storeMapping()==2)return;
        StoreOperationJournal journal=new StoreOperationJournal(getApplicationContext());
        StoreOperationState state=journal.read();
        if(!state.blocksInstall() || !state.kit.equals(live.storeDigest()) ||
                !(state.target.equals("BT:"+session.lease.serverCertificateSha256()) || sameEnrolledCar(state)))return;
        PendingReceipt receipt=PendingReceipt.read(prefs());
        if(pendingStore(receipt)){
            if(receipt.offer==null || !receipt.offer.operation().equals(state.operation) ||
                    !receipt.leaseSession.equals(session.lease.session()) || !"COMMIT_SENT".equals(receipt.phase))return;
            if(!receipt.withQuery("complete",Instant.now().toString()).save(prefs()))throw new IOException("Could not save Store status.");
        }
        // Verified files permit package management even when Store was intentionally left stopped.
        journal.save(state.with(live.storeMapping()==1?StoreOperationState.Phase.COMPLETE:StoreOperationState.Phase.ALREADY_INSTALLED));
        session.sessionLog.record("STORE","Verified installed Store on this HU",state.operation);
    }

    private String queryUncertainOperation(BluetoothCompanion connection) {
        return queryUncertainOperation(connection,PendingReceipt.read(prefs()));
    }

    private String queryUncertainOperation(BluetoothCompanion connection,PendingReceipt receipt) {
        if(receipt==null||receipt.phase.equals("COMPLETE"))return "";
        if(receipt.offer==null)return "A saved operation receipt is malformed. It cannot be replayed or queried; inspect the session log before another update.";
        if(session.lease==null||!receipt.leaseSession.equals(session.lease.session())) return "Previous operation belongs to another Bluetooth agent. No query or replay was attempted; inspect the phone receipt and HU state over ENET.";
        try {
            StoreOperationJournal storeJournal="store".equals(receipt.offer.kind())?new StoreOperationJournal(getApplicationContext()):null;
            StoreOperationState prior=storeJournal==null?StoreOperationState.none():storeJournal.read();
            if("COMMIT_SENT".equals(receipt.phase) && "store".equals(receipt.offer.kind()) &&
                    prior.operation.equals(receipt.offer.operation()) && prior.target.equals("BT:"+session.lease.serverCertificateSha256())){
                CompanionClient.Status live=connection.call(()->connection.client().status(),15000);
                if(connection==session.bluetooth && prior.kit.equals(live.storeDigest()) && !prior.kit.isEmpty() &&
                        prior.encode().equals(storeJournal.read().encode())){
                    storeJournal.save(prior.with(StoreOperationState.Phase.COMPLETE));
                    if(!receipt.withQuery("complete",Instant.now().toString()).save(prefs()))throw new IOException("Could not save Store status.");
                    session.status=live;
                    session.refreshAfterAction=true;
                    return "Store installation verified on the HU.";
                }
            }
            String result=connection.call(()->connection.client().operation(receipt.offer),30000);
            if(retireUnstartedStore(connection,receipt,result))
                return "Store files unchanged. Update the agent first, then retry Store.";
            PendingReceipt queried=receipt.withQuery(result,Instant.now().toString());
            if(storeJournal!=null && queried.phase.equals("COMPLETE")){
                StoreOperationState s=storeJournal.read();
                if(s.operation.equals(receipt.offer.operation())&&s.target.equals("BT:"+session.lease.serverCertificateSha256()))
                    storeJournal.save(s.with(StoreOperationState.Phase.COMPLETE));
            }
            if(!queried.save(prefs()))return "State queried but the phone receipt update failed; no operation was replayed.";
            if("nbtpkg".equals(receipt.offer.kind()) && CompanionReceiptState.serialConflict(result))
                return "Package not installed. "+result.substring(result.indexOf("serialServices")).trim()+". Retry Install after updating the agent.";
            if(queried.phase.equals("COMPLETE")&&receipt.offer.kind().equals("nbtpkg"))session.refreshPluginsAfterCommit=receipt.offer;
            session.sessionLog.record("BLUETOOTH","Queried prior operation",receipt.offer.operation()+"\nHU state: "+result);
            return "Operation "+receipt.offer.operation()+" ("+receipt.offer.app()+" "+receipt.offer.version()+")\n"+result.trim();
        } catch(Exception e) {
            if(receipt.phase.equals("TRANSFER_INTENT")||receipt.phase.equals("RECEIVING")) {
                PendingReceipt failed=new PendingReceipt(receipt.offer,"QUERY_FAILED",safeMessage(e),Instant.now().toString(),safeMessage(e),receipt.leaseSession);
                failed.save(prefs());
            }
            session.sessionLog.record("BLUETOOTH","Prior operation query failed",receipt.offer.operation()+"\n"+safeMessage(e));
            return receipt.offer.operation()+" could not be queried. No transfer or commit was retried.";
        }
    }

    private void markBluetoothFailure(String message) {
        BluetoothCompanion previous=session.bluetooth; session.bluetooth=null; session.status=null; session.inventoryConfirmed=false; session.inventory=Map.of();
        if(previous!=null)previous.close();
        postCurrent(current->{current.renderSession();current.showFailure(message+" The previous HU snapshot is stale.");});
    }

    @Override public void onDownload(String appId) { prepareCatalog(appId,false); }
    private void prepareCatalog(String appId,boolean install) {
        BluetoothCompanion link=session.bluetooth;
        if(install && link!=null && link.isConnected() && link.storeOnly()){
            screen.showMessage("Import the owner key in Tools to install plugins.");return;
        }
        if(install && (link==null || !link.isConnected())){
            screen.showMessage("Connect an owner phone over Bluetooth to install plugins.");return;
        }
        if(session.taskBusy)return;
        CatalogRelease release=null; for(CatalogRelease candidate:session.releases)if(candidate.key().equals(appId)){release=candidate;break;}
        if(release==null){screen.showMessage("This release is no longer in the current catalog. Refresh before downloading.");return;}
        CatalogRelease selected=release;
        if(session.catalogBusy || repositories().stream().noneMatch(src->src.enabled && src.location.equals(selected.repository)
                && (!selected.prerelease || src.unstable))){
            screen.showMessage("Wait for the catalog to refresh.");return;
        }
        if(install){
            String trusted=prefs().getString("plugin.origin."+selected.id,
                    selected.id.equals(CatalogRelease.AA_ID)?CatalogSource.AA:selected.id.equals("aa-tile")?CatalogSource.STORE:"");
            if(!trusted.equalsIgnoreCase(selected.repository)){
                new StoreSheet(this).setTitle(trusted.isEmpty()?"Trust this plugin source?":"Change plugin source?")
                        .setMessage(selected.id+" "+selected.version+"\n\n"+selected.downloadUrl+
                                (trusted.isEmpty()?"":"\n\nPrevious source: "+trusted)+
                                "\n\nThis package can run code on the head unit. Continue only if you trust the publisher.")
                        .setNegativeButton("Cancel",null).setPositiveButton("Trust source",(d,w)->{
                            prefs().edit().putString("plugin.origin."+selected.id,selected.repository).apply();
                            prepareCatalog(appId,true);
                        }).show();
                return;
            }
        }
        session.downloading=true;
        runWorker("Downloading and verifying "+selected.name,()->{try{
            File cache=new File(getFilesDir(),"catalog-cache");
            if(!cache.isDirectory()&&!cache.mkdirs())throw new IOException("Cannot create private catalog cache");
            boolean existed=new File(cache,selected.cacheName()).exists()||new File(getFilesDir(),"nbtpkg-cache/nbtpkg-"+selected.assetDigest+".nbtpkg").exists();
            File asset=session.catalog.downloadAsset(selected,cache,session.cancelDownload::get,
                    n->session.task.message("Downloading "+selected.name+": "+n+" / "+selected.assetSize+" bytes"));
            if(session.cancelDownload.get())throw new IOException("Download cancelled");
            File packages=new File(getFilesDir(),"nbtpkg-cache");
            NbtpkgArchive.Verified plan=NbtpkgArchive.verify(new FileInputStream(asset),packages);
            if(!selected.assetDigest.equals(plan.sha256) || !selected.id.equals(plan.manifest.id) ||
                    !selected.version.equals(plan.manifest.version) || plan.manifest.laterFormat)
                throw new IOException("Package identity, version or manifest does not match the catalog");
            if(session.cancelDownload.get())throw new IOException("Download cancelled");
            if(install){
                session.catalogInstall=plan;
                session.catalogLink=link;
            }
            DownloadStorage.remember(prefs(),selected,install,existed);
            if(install && !PendingReceipt.hasPendingPlugin(prefs())){
                for(String digest:DownloadStorage.prune(this,prefs(),selected.id,selected.assetDigest))forgetDownload(digest);
            }
            session.downloads.put(selected.key(),selected.version);
            main.post(()->{if(!isFinishing()&&!isDestroyed())screen.setDownloaded(selected.key(),selected.version);});
            session.sessionLog.record("CATALOG","Package downloaded and verified",selected.downloadUrl+"\nAsset SHA-256: "+selected.assetDigest+"\nBytes: "+selected.assetSize);
            return install?null:"Downloaded "+selected.name+" "+selected.version+". Verified and saved on this phone.";
            }catch(Exception error){if(session.cancelDownload.get())return "Download cancelled. Previous verified downloads are kept. No vehicle operation was involved.";throw error;}finally{session.downloading=false;}
        },null);
    }

    @Override public void onInstall(String appId){prepareCatalog(appId,true);}
    @Override public void onUpdate(String appId) { onInstall(appId); }
    @Override public void onRemove(String appId) { onManagePlugins(); }

    @Override public void onPickNbtpkg(){
        if(session.taskBusy){screen.showMessage("Wait for the current operation to finish.");return;}
        Intent picker=new Intent(Intent.ACTION_OPEN_DOCUMENT);picker.addCategory(Intent.CATEGORY_OPENABLE);picker.setType("*/*");
        picker.putExtra(Intent.EXTRA_MIME_TYPES,new String[]{"application/octet-stream","application/zip","*/*"});
        try{startActivityForResult(picker,PICK_NBTPKG);}catch(Exception e){screen.showMessage("Could not open a document picker: "+safeMessage(e));}
    }

    @Override public void onInstallNbtpkg(){installPackage(session.nbtpkg);}
    private void installPackage(NbtpkgArchive.Verified pkg){
        if(session.bluetooth!=null && session.bluetooth.storeOnly()){screen.showMessage("Local packages require owner access.");return;}
        if(session.taskBusy){screen.showMessage("Wait for the current operation to finish.");return;}
        BluetoothCompanion connection=session.bluetooth;
        if(pkg==null){screen.showMessage("Choose and verify a .nbtpkg first.");return;}
        if(pkg.manifest.laterFormat){screen.showMessage("This package declares later-format fields. Install is refused.");return;}
        if(connection==null||!connection.isConnected()||session.lease==null||session.lease.expired()){
            screen.showMessage("Connect to the HU over Bluetooth before installing a .nbtpkg.");
            return;
        }
        if(pkg.size>CompanionProtocol.MAX_ARCHIVE){screen.showMessage("This package exceeds the Bluetooth offer limit.");return;}
        String leaseId=session.lease.session();
        PendingReceipt old=PendingReceipt.plugin(prefs(),leaseId,pkg.manifest.id);
        if(old!=null && old.offer==null){screen.showMessage("Cannot read the last operation for this plugin.");return;}
        if(old!=null&&!old.phase.equals("COMPLETE")&&old.offer!=null&&old.offer.kind().equals("nbtpkg")){
            if(!Objects.equals(old.leaseSession,session.lease.session())){screen.showMessage("A previous nbtpkg operation belongs to another Bluetooth agent.");return;}
            if(CompanionReceiptState.canResumeTransfer(old.phase)&&!old.phase.equals("TRANSFERRED")&&old.offer.digest().equals(pkg.sha256)&&old.offer.size()==pkg.size){
                startNbtpkgTransfer(connection,old.offer,pkg);return;
            }
            if(old.phase.equals("TRANSFERRED")&&old.offer.digest().equals(pkg.sha256)){runWorker("Installing package",()->commitNbtpkg(connection,old.offer),null);return;}
            if(!CompanionReceiptState.canResumeTransfer(old.phase)){
                runWorker("Checking previous package",()->queryUncertainOperation(connection,old),null);return;
            }
        }
        CompanionClient.Offer offer;
        try{offer=new CompanionClient.Offer(ManagerSetup.newOperation(),pkg.sha256,(int)pkg.size,"nbtpkg",pkg.manifest.id,pkg.manifest.version);}
        catch(IllegalArgumentException e){screen.showMessage("This package cannot be offered: "+safeMessage(e));return;}
        StringBuilder plan=new StringBuilder();
        plan.append(pkg.summary()).append("\n\nPlacements:\n");
        for(NbtpkgManifest.Placement p:pkg.manifest.placements) plan.append("  ").append(p.dest).append('\n');
        if(!pkg.manifest.serialServices.isEmpty()){
            plan.append("\nSerial services:\n");
            for(NbtpkgManifest.SerialService s:pkg.manifest.serialServices) plan.append("  ").append(s.name).append(" / ").append(s.program).append('\n');
        }
        plan.append("\n").append(pkg.manifest.needsRebootNote());
        new StoreSheet(this).setTitle("Install "+pkg.manifest.name+"?")
                .setMessage(plan.toString())
                .setNegativeButton("Cancel",null)
                .setPositiveButton("Install",(d,w)->{
                    if(session.taskBusy||connection!=session.bluetooth||!connection.isConnected()||session.lease==null||session.lease.expired()||
                            !leaseId.equals(session.lease.session()) ||
                            !PendingReceipt.sameState(old,PendingReceipt.plugin(prefs(),leaseId,offer.app()))){screen.showMessage("Connection or installation changed. Try again.");return;}
                    PendingReceipt receipt=new PendingReceipt(offer,"TRANSFER_INTENT","",Instant.now().toString(),"",session.lease.session());
                    if(!receipt.save(prefs())){screen.showMessage("Phone could not save the operation receipt. Nothing was sent.");return;}
                    startNbtpkgTransfer(connection,offer,pkg);
                }).show();
    }

    private void startNbtpkgTransfer(BluetoothCompanion connection,CompanionClient.Offer offer,NbtpkgArchive.Verified pkg){
        File archive=pkg.file;
        runWorker("Transferring nbtpkg",()->{
            session.sessionLog.record("NBTPKG","Bluetooth offer",offer.operation()+"\n"+offer.app()+" "+offer.version()+"\nSHA-256: "+offer.digest()+"\nSize: "+offer.size());
            int[] percent={-1};
            connection.call(()->{connection.client().transfer(offer,archive,n->{
                int value=(int)(100L*n/offer.size());
                if(value!=percent[0]){percent[0]=value;session.task.message("Transfer \u00b7 "+value+"%");}
            });return null;},180000);
            PendingReceipt transferred=new PendingReceipt(offer,"TRANSFERRED","",Instant.now().toString(),"",session.lease.session());
            if(!transferred.save(prefs()))throw new IOException("Could not save transfer progress. No install command was sent.");
            return commitNbtpkg(connection,offer);
        },()->{if(connection==session.bluetooth&&!connection.isConnected())markBluetoothFailure("Bluetooth disconnected. Tap Install again after reconnecting.");});
    }

    private String commitNbtpkg(BluetoothCompanion connection,CompanionClient.Offer offer)throws Exception{
        if(connection!=session.bluetooth||!connection.isConnected()||session.lease==null||session.lease.expired())
            throw new IOException("Bluetooth changed before installation. Reconnect and tap Install again.");
        String sessionId=session.lease.session();
        PendingReceipt prior=PendingReceipt.plugin(prefs(),sessionId,offer.app());
        if(prior==null||!offer.equals(prior.offer)||!"TRANSFERRED".equals(prior.phase)||!sessionId.equals(prior.leaseSession))
            throw new IOException("Package or connection changed. No install command was sent.");
        PendingReceipt sent=new PendingReceipt(offer,"COMMIT_SENT","",Instant.now().toString(),"",sessionId);
        if(!sent.save(prefs()))throw new IOException("Could not save the receipt. No install command was sent.");
        session.task.message("Installing "+offer.app());
        String reply;
        try{reply=connection.call(()->connection.client().commit(offer),180000);}
        catch(CompanionClient.ReplyException refused){
            if(CompanionReceiptState.serialConflict(refused.getMessage()) && PendingReceipt.sameState(sent,PendingReceipt.plugin(prefs(),sessionId,offer.app()))){
                if(!sent.withQuery(refused.getMessage(),Instant.now().toString()).save(prefs()))
                    throw new IOException("Could not save package rejection.",refused);
                throw new IOException("Package not installed. "+refused.getMessage(),refused);
            }
            throw refused;
        }
        PendingReceipt completed=new PendingReceipt(offer,CompanionReceiptState.afterQuery("COMMIT_SENT",reply),reply,Instant.now().toString(),"",sessionId);
        boolean saved=completed.save(prefs());
        session.sessionLog.record("NBTPKG","Bluetooth commit response",offer.operation()+"\nHU state: "+reply+"\nPhone receipt saved: "+saved);
        if(!saved)throw new IOException("Could not save the HU response. Tap Install again to check the result.");
        if(!completed.phase.equals("COMPLETE"))throw new IOException("Installation not confirmed by HU: "+reply);
        session.refreshPluginsAfterCommit=offer;
        return "Installed "+offer.app()+" "+offer.version();
    }

    private void useBundledStore(boolean announce) {
        session.selectionError="";
        runWorker("Verifying downloaded store kit",()->{
            File cache=getDir("companion-store",MODE_PRIVATE);
            BundledStore.Loaded loaded=BundledStore.load(NativeRelease.open("store/manager.zip"),NativeRelease.open("store/metadata.properties"),cache);
            File raw=new File(cache,"bundled-"+loaded.digest()+".zip");
            copyVerified(NativeRelease.open("store/manager.zip"),raw,65L*1024*1024,loaded.digest());
            ManagerBundle.revalidate(loaded.bundle());StoreKitSupport.require(loaded.bundle().digest(),StoreKitSupport.read(NativeRelease.open("store-install/kit.sha256")));session.selectionError="";session.storeBundle=loaded.bundle(); session.storeArchive=raw; session.storeVersion=loaded.version();
            session.bundledVersion=loaded.version();session.bundledDigest=loaded.bundle().digest();
            main.post(()->{if(!isFinishing()&&!isDestroyed())screen.setStoreKit("Downloaded \u00b7 "+loaded.version()+"\nVerified for offline use");});
            session.sessionLog.record("STORE","Downloaded store kit ready",loaded.version()+"\nArchive SHA-256: "+loaded.digest());
            return announce?"Downloaded version selected. Open the ENET installer to continue.":null;
        },null);
    }

    private void restoreLocalStore(String path){
        screen.setStoreKit("Restoring selected ZIP...");
        runWorker("Checking selected ZIP",()->{
            File archive=new File(path);File folder=getDir("companion-store",MODE_PRIVATE).getCanonicalFile();
            if(java.nio.file.Files.isSymbolicLink(archive.toPath())||!folder.equals(archive.getCanonicalFile().getParentFile())||!archive.isFile()||archive.length()>65L*1024*1024)throw new IOException("The selected ZIP is unavailable. Open store setup and choose the ZIP again.");
            ManagerBundle.ImportedBundle imported;try(InputStream in=new FileInputStream(archive)){imported=StorePackageSelection.importZip(in,folder,StoreKitSupport.read(NativeRelease.open("store-install/kit.sha256"))).bundle();}
            ManagerBundle.revalidate(imported);StoreKitSupport.require(imported.digest(),StoreKitSupport.read(NativeRelease.open("store-install/kit.sha256")));session.selectionError="";session.storeBundle=imported;session.storeArchive=archive;session.storeVersion="local-"+sha256(archive).substring(0,12);
            main.post(()->{if(!isDestroyed())screen.setStoreKit("Local ZIP \u00b7 verified\nSelected package restored");});return null;
        },()->{screen.setStoreKit("Selected ZIP unavailable \u00b7 choose it again");screen.showMessage("The previous ZIP could not be restored. Open store setup to choose it again or select the downloaded version. Nothing was sent to the HU.");});
    }

    private void resolveForBluetoothInstall(BluetoothCompanion link){
        ManagerBundle.ImportedBundle selected=session.storeBundle;
        BluetoothCompanion.Lease lease=session.lease;
        if(lease==null || link.storeOnly() || EnetWorkspace.connected()){
            screen.showMessage("Reconnect the owner phone over Bluetooth to check the last install.");return;
        }
        runWorker("Checking previous Store installation",()->{
            CompanionClient.Status live=link.call(()->link.client().status(),15000);
            if(link!=session.bluetooth || lease!=session.lease || !link.isConnected())throw new IOException("Bluetooth connection changed.");
            reconcileInstalledStore(link,live);
            String result=pendingStore(PendingReceipt.read(prefs()))?queryUncertainOperation(link):"";
            if(pendingInstall())return result.isEmpty()?"Previous install still unconfirmed. Reconnect to the original HU.":result;
            CompanionClient.Status refreshed=link.call(()->link.client().status(),15000);
            if(link!=session.bluetooth || lease!=session.lease || !link.isConnected())throw new IOException("Bluetooth connection changed.");
            session.status=refreshed;
            session.refreshAfterAction=false;
            session.afterKitReady=current->{
                if(link==session.bluetooth && link.isConnected() && lease==session.lease && !EnetWorkspace.connected()
                        && selected==session.storeBundle && !current.pendingInstall())current.onUpdateStore();
            };
            return null;
        },null);
    }

    @Override public void onUpdateStore() {
        if(!prepareKit(CompanionActivity::onUpdateStore))return;
        if(session.taskBusy) { screen.showMessage("Wait for the current operation to finish."); return; }
        StoreOperationState previous=new StoreOperationJournal(getApplicationContext()).read();
        if(previous.blocksInstall()){
            BluetoothCompanion link=session.bluetooth;
            if(link!=null && link.isConnected() && (previous.target.startsWith("BT:") || sameEnrolledCar(previous))){
                resolveForBluetoothInstall(link);
            }else screen.showMessage("Reconnect using the transport that started the installation to check its result.");
            return;
        }
        BluetoothCompanion connection=session.bluetooth; CompanionClient.Status observed=session.status;
        if(session.storeArchive==null||session.storeBundle==null) { screen.showMessage("Choose and verify the downloaded store kit or a local store ZIP first."); return; }
        if(connection==null||!connection.isConnected()||observed==null) { screen.showMessage("Connect to the enrolled HU before offering a store kit."); return; }
        PendingReceipt old=PendingReceipt.read(prefs());
        boolean resume=pendingStore(old);
        if(resume && (old.offer==null || !old.offer.kind().equals("store") ||
                session.lease==null || !old.leaseSession.equals(session.lease.session()))){
            screen.showMessage("Check the previous operation on its original connection.");
            return;
        }
        if(resume && !CompanionReceiptState.canResumeTransfer(old.phase)){
            resolveForBluetoothInstall(connection);
            return;
        }
        if(!resume && matchesSelection(observed.storeDigest())){
            screen.showMessage("Installed \u00b7 "+session.storeVersion);
            return;
        }
        File archive=session.storeArchive;
        ManagerBundle.ImportedBundle kit=session.storeBundle;
        BluetoothCompanion.Lease lease=session.lease;
        String version=session.storeVersion;
        Runnable install=()->{
                    if(session.taskBusy || lease==null || lease!=session.lease || lease.expired() ||
                            connection!=session.bluetooth || !connection.isConnected() || kit!=session.storeBundle){
                        screen.showMessage("Connection or package changed. Open installation again.");return;
                    }
                    runWorker("Installing store over Bluetooth",()->installBluetoothStore(connection,lease,kit,archive,version,old),
                            ()->{if(!connection.isConnected() && connection==session.bluetooth)
                                markBluetoothFailure("Bluetooth disconnected. Reconnect to check the installation result.");});
        };
        install.run();
    }

    private String installBluetoothStore(BluetoothCompanion connection,BluetoothCompanion.Lease lease,
            ManagerBundle.ImportedBundle kit,File archive,String version,PendingReceipt expected)throws Exception{
        session.task.message("Installing \u00b7 2% \u00b7 1/4 Checking Store");
        PendingReceipt latest=PendingReceipt.read(prefs());
        if(!PendingReceipt.sameState(latest,expected))
            throw new IOException("Previous operation changed. Check its result.");
        if(lease!=session.lease || connection!=session.bluetooth || lease.expired())
            throw new IOException("Bluetooth session changed.");
        CompanionClient.Status live=connection.call(()->connection.client().status(),15000);
        boolean resume=latest!=null&&!latest.phase.equals("COMPLETE") && latest.offer!=null && latest.offer.kind().equals("store");
        if(!resume && kit.digest().equals(live.storeDigest())){
            session.status=live;
            return "Installed \u00b7 "+version;
        }
        if(live.storeMapping()==2 || !live.mutationsAvailable()){
            session.sessionLog.record("BLUETOOTH","Store update blocked",
                    "hmiPid="+live.hmiPid()+" mapping="+live.storeMapping()+" verified="+!live.storeDigest().isEmpty()+
                    " mutations="+live.mutationsAvailable()+" agent="+session.bluetoothOverview.agentVersion());
            if(live.hmiPid()==0)throw new IOException("The agent could not identify the running HMI. Refresh Manage HU and retry.");
            if(live.storeMapping()==2)throw new IOException("Store state is unknown. Update the agent first, then refresh Manage HU.");
            if(live.storeDigest().isEmpty())throw new IOException("The agent could not verify the installed Store. Update the agent first, then retry Store.");
            throw new IOException("This Bluetooth session cannot install updates. Reconnect and retry.");
        }
        ManagerBundle.revalidate(kit);
        long size=archive.length();
        if(size<1 || size>CompanionProtocol.MAX_ARCHIVE)throw new IOException("Invalid store archive size.");
        CompanionClient.Offer offer=new CompanionClient.Offer(resume?latest.offer.operation():ManagerSetup.newOperation(),
                sha256(archive),(int)size,"store","NpmManager",version);
        if(resume && !offer.equals(latest.offer))throw new IOException("Select the package used for the previous installation.");
        String id=lease.session();
        if(!resume || !latest.phase.equals("TRANSFERRED")){
            saveStorePhase(offer,"TRANSFER_INTENT","",id);
            long start=System.nanoTime();
            int[] percent={-1};
            connection.call(()->{connection.client().transfer(offer,archive,n->{
                int value=15+(int)(55L*n/offer.size());
                if(value!=percent[0]){percent[0]=value;session.task.message("Installing \u00b7 "+value+"% \u00b7 2/4 Sending Store");}
            });return null;},180000);
            session.sessionLog.elapsed("Store transfer over Bluetooth "+offer.operation(),start);
            saveStorePhase(offer,"TRANSFERRED","",id);
        }
        if(lease!=session.lease || lease.expired() || connection!=session.bluetooth || !connection.isConnected())
            throw new IOException("Connection changed. Reconnect to check the staged installation.");
        StoreOperationJournal journal=new StoreOperationJournal(getApplicationContext());
        StoreOperationState intent=new StoreOperationState(StoreOperationState.Phase.MAY_HAVE_RUN,offer.operation(),
                kit.digest(),"BT:"+lease.serverCertificateSha256());
        saveStorePhase(offer,"COMMIT_SENT","",id);
        journal.save(intent);
        session.task.message("Installing \u00b7 75% \u00b7 3/4 Installing Store");
        long start=System.nanoTime();
        String reply=connection.call(()->connection.client().commit(offer),180000);
        session.sessionLog.elapsed("HU store commit reply "+offer.operation(),start);
        if(retireUnstartedStore(connection,PendingReceipt.read(prefs()),reply))
            throw new IOException("Store installation did not start. "+reply.substring(reply.indexOf('\n')+1).trim());
        session.task.message("Installing \u00b7 95% \u00b7 4/4 Checking result");
        String phase=CompanionReceiptState.afterQuery("COMMIT_SENT",reply);
        if(phase.equals("COMPLETE"))journal.save(intent.with(StoreOperationState.Phase.COMPLETE));
        saveStorePhase(offer,phase,reply,id);
        session.sessionLog.record("STORE","Bluetooth installation result",offer.operation()+"\\n"+reply);
        if(connection==session.bluetooth && phase.equals("COMPLETE")){
            session.task.message("Installing \u00b7 100% \u00b7 4/4 Store ready");
            session.status=null;
            session.bluetoothOverview=HuOverview.empty();
            session.bluetoothOverviewRead=false;
            session.refreshAfterAction=true;
        }
        return phase.equals("COMPLETE")?"Store installation complete.":"HU installation result: "+reply;
    }

    private void saveStorePhase(CompanionClient.Offer offer,String phase,String reply,String sessionId)throws IOException{
        PendingReceipt receipt=new PendingReceipt(offer,phase,reply,Instant.now().toString(),"",sessionId);
        if(!receipt.save(prefs()))throw new IOException("Could not save the installation receipt. Check the operation before retrying.");
    }

    @Override public void onCancelDownload(){if(session.downloading){session.cancelDownload.set(true);session.catalog.cancelDownload();session.task.message("Cancelling download. No vehicle operation is involved.");}}
    @Override public void onOwnerKey(boolean export){
        BluetoothCompanion link=session.bluetooth;
        if(session.taskBusy || link==null || !link.isConnected() || export==link.storeOnly())return;
        if(!link.supportsOwnerBackup()){screen.showMessage("Update the Bluetooth agent before exporting a key.");return;}
        Intent picker=new Intent(export?Intent.ACTION_CREATE_DOCUMENT:Intent.ACTION_OPEN_DOCUMENT);
        picker.addCategory(Intent.CATEGORY_OPENABLE);
        picker.setType(export?"application/octet-stream":"*/*");
        if(export)picker.putExtra(Intent.EXTRA_TITLE,"NBT-Store-"+System.currentTimeMillis()+".nbtkey");
        try{startActivityForResult(picker,export?EXPORT_OWNER:IMPORT_OWNER);}
        catch(android.content.ActivityNotFoundException e){screen.showMessage("No file picker available.");}
    }
    private android.widget.EditText passwordField(String hint){
        var field=new android.widget.EditText(this);
        field.setHint(hint);field.setSingleLine(true);field.setSaveEnabled(false);
        field.setInputType(android.text.InputType.TYPE_CLASS_TEXT|android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
        field.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        return field;
    }
    private void ownerPassword(boolean export,Uri file){
        BluetoothCompanion link=session.bluetooth;
        BluetoothCompanion.Lease lease=session.lease;
        if(link==null || !link.isConnected() || lease==null || export==link.storeOnly()){
            screen.showMessage("Reconnect to the HU and select the file again.");return;
        }
        var fields=new android.widget.LinearLayout(this);fields.setOrientation(android.widget.LinearLayout.VERTICAL);
        int pad=(int)(24*getResources().getDisplayMetrics().density);fields.setPadding(pad,0,pad,0);
        var password=passwordField("Password");var confirm=passwordField("Repeat password");
        fields.addView(password);if(export)fields.addView(confirm);
        var dialog=new StoreSheet(this).setTitle(export?"Export owner key":"Import owner key")
            .setMessage(export?"Use at least 12 characters. This replaces any unused backup. Keep the password separate from the file.":
                "This phone will also have owner access, including SSH. The backup can be used once.")
            .setView(fields).setNegativeButton("Cancel",null).setPositiveButton(export?"Export":"Import",null).create();
        dialog.setOnDismissListener(d->{password.getText().clear();confirm.getText().clear();});
        dialog.show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
            if(password.length()<12 || password.length()>256){password.setError("Use 12 to 256 characters");return;}
            if(export && !android.text.TextUtils.equals(password.getText(),confirm.getText())){confirm.setError("Passwords do not match");return;}
            if(session.taskBusy || session.task.snapshot().busy() || link!=session.bluetooth || lease!=session.lease || !link.isConnected()){
                dialog.dismiss();screen.showMessage("Connection changed. Try again.");return;
            }
            char[] chars=new char[password.length()];password.getText().getChars(0,chars.length,chars,0);
            dialog.dismiss();
            runWorker(export?"Exporting owner key":"Importing owner key",()->{
                try{
                    String value;
                    if(export){
                        String key=OwnerKeyBackup.randomKey();
                        byte[] encoded=OwnerKeyBackup.encode(chars,lease.session(),lease.serverCertificateSha256(),key);
                        try(OutputStream out=getContentResolver().openOutputStream(file,"wt")){
                            if(out==null)throw new IOException("Cannot write backup");
                            out.write(encoded);out.flush();
                        }
                        value=OwnerKeyBackup.digest(key);
                    }else{
                        try(InputStream in=getContentResolver().openInputStream(file)){
                            if(in==null)throw new IOException("Cannot open backup");
                            value=OwnerKeyBackup.decode(in,chars,lease.session(),lease.serverCertificateSha256());
                        }
                    }
                    if(link!=session.bluetooth || lease!=session.lease || !link.isConnected())throw new IOException("HU connection changed");
                    link.call(()->{link.client().ownerKey(export,value);return null;},30000);
                    if(!export)prefs().edit().remove("store_only_session").apply();
                    return export?"Owner key exported. Keep the file and password separate.":"Owner access restored. The previous phone keeps access.";
                }finally{java.util.Arrays.fill(chars,'\0');}
            },null);
        });
    }
    @Override public void onOpenLog(){openLog(0);}
    private void openLog(int filter) {
        if(session.taskBusy)return;
        runWorker("Opening session log",()->{
            WorkbenchSession wired=EnetWorkspace.peek();
            if(filter==0 && wired!=null && !wired.busy && EnetWorkspace.connected()){
                long epoch=wired.ssh.generation();
                try{
                    var node=wired.ssh.execute(BootstrapPreflight.NODE_PROBE,null,3000);
                    if(node.exitCode()==0 && wired.ssh.generation()==epoch && wired==EnetWorkspace.peek()){
                        boolean remote=QnxReadCommands.throughOmap(BootstrapPreflight.omapCommand(node.output()));
                        var log=wired.ssh.execute(CompanionRamTarget.storeLog(remote),null,4000);
                        if(wired.ssh.generation()==epoch && log.exitCode()==0 && !log.output().isBlank())
                            session.sessionLog.record("ENET","Store reader and plugin actions",log.output());
                    }
                }catch(Exception e){session.sessionLog.record("ENET","Store log unavailable",safeMessage(e));}
            }
            File copy=File.createTempFile("session-view-", ".log",getCacheDir());
            try(FileOutputStream output=new FileOutputStream(copy)){
                session.sessionLog.exportTo(output,diagnosticSummary(),filter);
            }catch(IOException failure){
                copy.delete();
                throw failure;
            }
            main.post(()->{
                CompanionActivity current=session.owner.get();
                if(current==null || current.isFinishing() || current.isDestroyed()){copy.delete();return;}
                current.showLog(copy,filter);
            });
            return null;
        },null);
    }

    private void showLog(File copy,int filter){
        TextView view=new TextView(this);
        view.setTextIsSelectable(true);
        view.setTextSize(13);
        view.setTextColor(0xfff1f5fa);
        view.setPadding(24,20,24,20);
        ScrollView scroll=new ScrollView(this);
        scroll.addView(view);
        android.widget.LinearLayout panel=new android.widget.LinearLayout(this);
        panel.setOrientation(android.widget.LinearLayout.VERTICAL);
        android.widget.LinearLayout pages=new android.widget.LinearLayout(this);
        android.widget.Button older=new android.widget.Button(this),newer=new android.widget.Button(this);
        older.setText("Older");
        newer.setText("Newer");
        pages.addView(older,new android.widget.LinearLayout.LayoutParams(0,-2,1));
        pages.addView(newer,new android.widget.LinearLayout.LayoutParams(0,-2,1));
        String[] filters={"All events","Last app session","Bluetooth","ENET","Installation","Errors"};
        android.widget.Button select=new android.widget.Button(this);
        select.setText(filters[filter]+" \u25be");
        panel.addView(select);
        panel.addView(pages);
        panel.addView(scroll,new android.widget.LinearLayout.LayoutParams(-1,0,1));
        AlertDialog dialog=new StoreSheet(this).setTitle("Session log").setView(panel)
                .setNegativeButton("Close",null)
                .setNeutralButton("Save last session",(d,w)->saveLog(true))
                .setPositiveButton("Save full log",(d,w)->saveLog(false)).create();
        select.setOnClickListener(v->new StoreSheet(this).setSingleChoiceItems(filters,filter,(d,index)->{
            d.dismiss();if(index!=filter){dialog.dismiss();openLog(index);}
        }).show());
        dialog.setOnDismissListener(d->copy.delete());
        dialog.show();
        class Pages {
            static final int SIZE=16384;
            final int count=Math.max(1,(int)((copy.length()+SIZE-1)/SIZE));
            int page=count-1;
            void show(int index){
                if(index<0 || index>=count)return;
                try(java.io.RandomAccessFile file=new java.io.RandomAccessFile(copy,"r")){
                    long start=boundary(file,(long)index*SIZE);
                    long end=boundary(file,Math.min(file.length(),(long)(index+1)*SIZE));
                    byte[] data=new byte[(int)(end-start)];
                    file.seek(start);
                    file.readFully(data);
                    view.setText(new String(data,java.nio.charset.StandardCharsets.UTF_8));
                    dialog.setTitle("Session log \u00b7 "+(index+1)+" / "+count);
                    older.setEnabled(index>0);
                    newer.setEnabled(index+1<count);
                    pages.setVisibility(count>1?View.VISIBLE:View.GONE);
                    page=index;
                    scroll.post(()->scroll.fullScroll(index==count-1?View.FOCUS_DOWN:View.FOCUS_UP));
                }catch(IOException error){view.setText("Could not read log. Reopen Tools and try again.");}
            }
            long boundary(java.io.RandomAccessFile file,long offset)throws IOException{
                file.seek(offset);
                while(offset<file.length() && (file.read()&0xc0)==0x80)offset++;
                return offset;
            }
        }
        Pages viewer=new Pages();
        older.setOnClickListener(v->viewer.show(viewer.page-1));
        newer.setOnClickListener(v->viewer.show(viewer.page+1));
        viewer.show(viewer.page);
    }

    private String diagnosticSummary(){
        HuOverview observed=session.lastObservedOverview;
        String phase=session.bluetoothPhase==null?"Not started":session.bluetoothPhase.name();
        return 
                "APK: "+appVersion()+"\nManager downloaded: "+session.bundledVersion+"\nAgent downloaded: "+session.bundledAgentVersion+
                "\nManager last verified on HU: "+HuOverview.storeVersion(observed.storeKit(),session.bundledDigest,session.bundledVersion)+
                "\nAgent last verified on HU: "+(observed.agentVersion().isEmpty()?"Unverified":observed.agentVersion())+
                "\nCurrent route: "+currentRoute()+"\nBluetooth phase: "+phase+
                "\nLast completed Bluetooth step: "+(session.lastBluetoothProgress==null?"Unverified":session.lastBluetoothProgress.label)+
                "\nBluetooth detail: "+session.bluetoothStage+
                "\nLast failure: "+(session.lastFailure.isEmpty()?"None logged in this view":session.lastFailure);
    }

    private String currentRoute(){
        boolean bluetooth=session.bluetooth!=null&&session.bluetooth.isConnected();
        return EnetWorkspace.connected()?(bluetooth?"ENET and Bluetooth":"ENET"):
                bluetooth?"Bluetooth":session.listening.get()||session.bluetoothPhase!=null?"Bluetooth attempt":"Disconnected";
    }

    private long lastAgentLog=System.nanoTime()-15000000000L;
    private void showFailure(String message){
        session.lastFailure=message;
        session.sessionLog.record("ERROR","Visible failure","Route: "+currentRoute()+"\n"+message);
        screen.showFailure(message);
        WorkbenchSession wired=EnetWorkspace.peek();
        BluetoothCompanion.Lease enrollment=session.lease;
        if(wired==null || wired.busy || enrollment==null || !EnetWorkspace.connected() || System.nanoTime()-lastAgentLog<15000000000L)return;
        long epoch=wired.ssh.generation();
        lastAgentLog=System.nanoTime();
        worker.execute(()->{
            try{
                if(wired.busy||wired.ssh.generation()!=epoch||session.lease!=enrollment)return;
                SshClient.Result node=wired.ssh.execute(BootstrapPreflight.NODE_PROBE,null,4000);
                if(node.exitCode()!=0||wired.busy||wired.ssh.generation()!=epoch)return;
                boolean remote=QnxReadCommands.throughOmap(BootstrapPreflight.omapCommand(node.output()));
                SshClient.Result tail=wired.ssh.execute(CompanionRamTarget.agentLog(enrollment.session(),remote),null,5000);
                if(wired.ssh.generation()==epoch && tail.exitCode()==0 && !tail.output().isEmpty())
                    session.sessionLog.record("AGENT LOG","Recent Bluetooth messages",tail.output());
            }catch(Exception unavailable){session.sessionLog.record("AGENT LOG","Unavailable",safeMessage(unavailable));}
        });
    }

    private void saveLog(boolean last) {
        String filename="nbt-companion-session.log";
        Intent picker=new Intent(Intent.ACTION_CREATE_DOCUMENT);picker.addCategory(Intent.CATEGORY_OPENABLE);picker.setType("text/plain");picker.putExtra(Intent.EXTRA_TITLE,filename);
        try { startActivityForResult(picker,last?SAVE_LAST:SAVE_LOG); } catch(Exception e) { screen.showMessage("Could not open a document picker: "+safeMessage(e)); }
    }

    private interface Work<T> { T run() throws Exception; }
    private void runWorker(String label,Work<String> work,Runnable failure) {
        if(session.taskBusy || session.task.snapshot().busy()){screen.showMessage("Another operation is already in progress.");return;}
        session.taskBusy=true;session.cancelDownload.set(false);
        String id=ManagerSetup.newOperation();long started=System.nanoTime();session.sessionLog.record("OPERATION","Started","id="+id+" action="+label);
        session.task.start(label,()->{try{String result=work.run();session.sessionLog.record("OPERATION","Completed","id="+id+" duration_ms="+java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(System.nanoTime()-started)+(result==null||result.isBlank()||"null".equalsIgnoreCase(result.strip())?"":"\nResult:\n"+result));return result;}catch(Exception error){session.sessionLog.record("OPERATION","Failed","id="+id+" action="+label+"\n"+safeMessage(error));session.sessionLog.record("ERROR",label,error.getClass().getSimpleName()+": "+safeMessage(error));if(failure!=null && !(error instanceof CompanionClient.ReplyException))main.post(failure);throw error;}},null);
    }
    private static String progressLabel(RetainedTask.Snapshot task){
        String message=task.message();
        return message!=null && (message.startsWith("Transfer \u00b7 ")||message.startsWith("Installing \u00b7 "))?message:task.label();
    }
    private void renderTask(RetainedTask.Snapshot task){
        if(task.failed())refreshFailed=true;
        session.taskBusy=task.busy();screen.setBusy(task.busy(),progressLabel(task));
        screen.setDownloadCancelable(task.busy()&&session.downloading);
        renderSession();
        if(!task.busy() && task.message()!=null&&!task.message().isEmpty()){
            if(task.failed())showFailure(session.selectionError.isEmpty()?task.message():session.selectionError+"\n"+task.message());
            else screen.showMessage(task.message());
        }
        if(!task.busy() && session.afterRelease!=null){
            java.util.function.Consumer<CompanionActivity> next=session.afterRelease;
            session.afterRelease=null;
            if(!task.failed())postCurrent(next);
        }
        if(!task.busy() && session.refreshAfterAction){
            session.refreshAfterAction=false;
            if(!task.failed())postCurrent(CompanionActivity::onReadHuOverview);
        }
        if(!task.busy() && session.afterKitReady!=null){
            java.util.function.Consumer<CompanionActivity> action=session.afterKitReady;
            session.afterKitReady=null;
            if(!task.failed() && session.storeBundle!=null)postCurrent(action);
        }
        if(!task.busy() && session.refreshPluginsAfterCommit!=null){
            CompanionClient.Offer installed=session.refreshPluginsAfterCommit;
            session.refreshPluginsAfterCommit=null;
            if(!task.failed())postCurrent(current->current.syncPlugins(true,false,installed));
        }
        if(!task.busy() && session.openInstaller){
            session.openInstaller=false;
            if(!task.failed())postCurrent(CompanionActivity::showAndroidInstaller);
        }
        if(!task.busy() && session.catalogInstall!=null){
            NbtpkgArchive.Verified plan=session.catalogInstall;
            BluetoothCompanion original=session.catalogLink;
            session.catalogInstall=null;
            session.catalogLink=null;
            if(!task.failed())postCurrent(current->{
                if(session.bluetooth==original && original.isConnected())current.installPackage(plan);
                else current.screen.showMessage("Connection changed. Select Install again.");
            });
        }
        if(!task.busy()&&session.openVerifiedPackage){
            session.openVerifiedPackage=false;
            if(!task.failed())screen.openLocalPackage();
        }
    }
    private void renderSession(){
        renderAndroidUpdate();
        WorkbenchSession enet=EnetWorkspace.peek();
        if(enet!=null){
            if(session.enetRevision!=enet.connectionRevision){
                session.enetRevision=enet.connectionRevision;session.inventoryConfirmed=false;session.inventory=Map.of();session.wiredOverview=HuOverview.empty();
                session.wiredOverviewGeneration=-1;session.bluetoothOverview=HuOverview.empty();
            }
            if(enet.managerBundle!=null&&enet.selectedArchive!=null){session.storeBundle=enet.managerBundle;session.storeArchive=enet.selectedArchive;session.storeVersion=enet.localArchive?"local-"+enet.managerBundle.digest().substring(0,12):enet.selectedKitName;session.selectionError="";}
        }
        boolean incomplete=session.catalog.missingSource()||session.catalog.refreshSummary().startsWith("Offline cache:")
                ||session.catalog.hasRejectedReleases();
        screen.setCatalogNote(incomplete?githubMessage(session.catalogNote):session.catalogNote);
        StoreOperationJournal installJournal=new StoreOperationJournal(getApplicationContext());
        StoreOperationState operation=installJournal.read();
        PendingReceipt pending=PendingReceipt.read(prefs());
        boolean pendingBluetooth=pendingStore(pending);
        screen.setOperationReviewRequired(operation.blocksInstall()||pendingBluetooth,
                operation.blocksInstall()?operation.target.startsWith("BT:"):pendingBluetooth);
        screen.setManualStartAllowed(operation.allowsManualStart());
        boolean connected=session.bluetooth!=null&&session.bluetooth.isConnected();
        screen.setStoreOnly(storeAccessOnly());
        // Inventory can be absent or partial on a healthy, authenticated link.
        screen.setConnection(connected?"Bluetooth connected":"Bluetooth disconnected",connected,!connected);
        screen.setAgentState(session.lease!=null&&!session.lease.expired(),session.lease==null?"":leaseExpiry(session.lease));
        boolean wired=EnetWorkspace.connected();
        screen.setEnetStatus(wired,wired?"ENET connected - "+enet.ssh.verifiedEndpoint():"ENET not connected");
        boolean currentInventory=session.inventoryConfirmed && (wired?wiredPluginsCurrent():connected && session.pluginLink==session.bluetooth);
        screen.showInventory(currentInventory?session.inventory:null,currentInventory);

        if(session.catalogBusy)screen.setCatalogLoading();
        else if(session.catalogLoaded)screen.showCatalog(session.releases,currentInventory?session.inventory:null,currentInventory);
        if(session.catalogFailed)screen.showCatalogError(githubMessage("Could not refresh apps. Check your connection."));
        NativeRelease savedKit=NativeRelease.current();
        screen.setStoreKit(session.deferredArchive!=null?"Local ZIP selected":savedKit==null?"No saved release":
                savedKit.independent?"Core "+savedKit.agent+" · Store "+savedKit.store+" · Offline":
                (savedKit.preview?"Pre-release ":"Stable ")+savedKit.version+" \u00b7 Saved offline");
        if(session.nbtpkg!=null)screen.setNbtpkg(session.nbtpkg.summary(),!session.nbtpkg.manifest.laterFormat);
        else screen.setNbtpkg(null,false);
        if(wired)session.lastHost=enet.ssh.verifiedFingerprint();
        session.renderedRoute=wired?enet.ssh.generation():-1;
        screen.setInstalledAgent(session.lease!=null&&session.lease.persistent(),wired?session.agentState:null);
        if(wired&&enet!=null){
            String target=enet.ssh.verifiedEndpoint()+"|"+enet.ssh.verifiedFingerprint();
            if(!target.equals(enet.lifecycleTarget)){enet.lifecycleTarget=target;enet.removalReadiness="";}
        }
        StoreActionSummary lastLifecycle=new StoreLifecycleJournal(this).latest(enet==null?"":enet.lifecycleTarget);
        screen.setStoreOperation(StoreActionSummary.latest(installJournal.summary(operation),lastLifecycle));
        screen.setRemovalReadiness(wired&&enet!=null?enet.removalReadiness:"");
        renderLinkDetails(wired,connected);
        HuOverview overview=wired?currentWiredOverview():connected?session.bluetoothOverview:HuOverview.empty();
        boolean installedHere=wired && enet!=null && (enet.installedResult || enet.alreadyInstalledResult) &&
                enet.resultGeneration==enet.ssh.generation() && enet.managerBundle!=null &&
                matchesSelection(enet.managerBundle.digest()) && operation.kit.equals(enet.managerBundle.digest()) &&
                (operation.phase==StoreOperationState.Phase.COMPLETE || operation.phase==StoreOperationState.Phase.ALREADY_INSTALLED);
        boolean wiredCurrent=wired && (matchesSelection(overview.storeKit()) ||
                installedHere && overview.equals(HuOverview.empty()));
        boolean bluetoothCurrent=connected && session.status!=null && matchesSelection(session.status.storeDigest());
        boolean selectedInstalled=wired?wiredCurrent:bluetoothCurrent;
        screen.setInstalledStoreVersion(selectedInstalled&&!operation.blocksInstall()&&!pendingBluetooth?
                session.storeVersion:"");
        if(!wired && connected && session.status!=null && overview.storeKit().isEmpty() &&
                !session.status.storeDigest().isEmpty() && !overview.storeAbsent()){
            overview=new HuOverview(session.status.storeDigest(),overview.storeAutostart(),overview.agentVersion(),
                    overview.agentAutostart(),overview.bootObserved(),false,overview.agentPid(),overview.managerState(),overview.omapSsh());
        }
        boolean observed=wired?session.wiredOverviewGeneration==enet.ssh.generation():connected && session.bluetoothOverviewRead;
        boolean running=wired?overview.managerState().equals("running"):connected && session.status!=null && session.status.storeMapping()==1;
        screen.setHuOverview(HuOverview.storeVersion(overview.storeKit(),session.bundledDigest,session.bundledVersion),
                session.bundledVersion,session.bundledAgentVersion,overview,observed,session.agentStopped,running);
        boolean explicit=savedKit!=null && savedKit.hash.equals(prefs().getString("selected_release_hash",""));
        screen.setLatest(session.latestRelease,session.deferredArchive==null&&!explicit);
        renderAutostartState();
        if(!session.selectionError.isEmpty())screen.showMessage(session.selectionError);
        screen.syncDownloads(session.downloads);
    }
    @Override public Object onRetainNonConfigurationInstance(){session.navigation=screen.saveNavigation();return session;}
    private void postCurrent(java.util.function.Consumer<CompanionActivity> action){main.post(()->{CompanionActivity current=session.owner.get();if(current!=null&&!current.isDestroyed()&&!current.isFinishing())action.accept(current);});}
    private void closeBluetooth(){closeBluetooth(false);}
    private void closeBluetooth(boolean notifyAgent) {
        BluetoothCompanion old=session.bluetooth; session.bluetooth=null; session.status=null;
        session.bluetoothOverviewRead=false;
        session.bluetoothOverview=HuOverview.empty();
        if(old!=null){if(notifyAgent)old.disconnect();else old.close();}
    }

    private void markDisconnected(String message) {
        closeBluetooth(true); session.inventoryConfirmed=false; session.inventory=Map.of();
        postCurrent(current->{current.renderSession();if(message!=null&&!message.isEmpty())current.screen.showMessage(message);});
    }

    private int foregroundRevision;
    private void connectKnownCar(){
        int foreground=foregroundRevision;
        String address=session.selectedAddress;
        int revision=session.listenerRevision;
        if(address==null || session.userDisconnected || session.agentStopped || session.taskBusy ||
                session.bluetooth!=null || session.listening.get() || EnetWorkspace.connected())return;
        session.bluetoothAttempts=0;
        ConnectedCar.check(this,address,()->{
            if(foreground!=foregroundRevision || isDestroyed() || isFinishing() || session.pausedAt!=0 || revision!=session.listenerRevision ||
                    !address.equals(session.selectedAddress) || session.taskBusy || session.userDisconnected ||
                    session.agentStopped || session.bluetooth!=null || session.listening.get() || EnetWorkspace.connected())return;
            if(session.bluetoothPhase==BluetoothCompanion.Stage.CERTIFICATE && session.bluetoothNeedsAttention)return;
            session.bluetoothPairingProblem=false;session.bluetoothNeedsAttention=false;
            session.automaticBluetooth=true;
            session.bluetoothAttempts=1;
            ensureListening();
        });
    }

    @Override protected void onResume() {
        super.onResume();
        boolean resumed=session.pausedAt!=0 && android.os.SystemClock.elapsedRealtime()-session.pausedAt>=3000;
        foregroundRevision++;
        boolean returning=session.pausedAt!=0;
        if(resumed && session.bluetooth!=null){
            session.nextPing=0;
            session.bluetoothOverview=HuOverview.empty();session.bluetoothOverviewRead=false;
            session.inventory=Map.of();session.inventoryConfirmed=false;
        }
        session.pausedAt=0;
        if(session.bluetooth==null)connectKnownCar();
        else if(returning)session.nextPing=0;
        observeVehicleDisconnect();
        renderSession();main.removeCallbacks(freshnessTick);main.post(freshnessTick);
    }

    private boolean observingDisconnect;
    private final android.content.BroadcastReceiver disconnectReceiver=new android.content.BroadcastReceiver(){
        @Override public void onReceive(android.content.Context context,android.content.Intent intent){
            if(!android.bluetooth.BluetoothDevice.ACTION_ACL_DISCONNECTED.equals(intent.getAction()) ||
                    session.pausedAt!=0 || session.taskBusy || !BluetoothCompanion.permitted(context))return;
            if(android.os.Build.VERSION.SDK_INT>=33 && intent.getIntExtra(android.bluetooth.BluetoothDevice.EXTRA_TRANSPORT,0)
                    ==android.bluetooth.BluetoothDevice.TRANSPORT_LE)return;
            android.bluetooth.BluetoothDevice device=intent.getParcelableExtra(android.bluetooth.BluetoothDevice.EXTRA_DEVICE);
            if(device==null || !device.getAddress().equalsIgnoreCase(session.selectedAddress))return;
            foregroundRevision++;
            if(session.automaticBluetooth && session.listening.get()){
                session.listenerRevision++;
                session.bluetoothAttempts=0;
                session.restartRequested=false;
                session.bluetoothStage="";session.bluetoothPhase=null;
                BluetoothCompanion.stopListening();
            }
            if(session.bluetooth!=null)lostLink(false);
        }
    };
    private void observeVehicleDisconnect(){
        if(observingDisconnect || !BluetoothCompanion.permitted(this))return;
        android.content.IntentFilter filter=new android.content.IntentFilter(android.bluetooth.BluetoothDevice.ACTION_ACL_DISCONNECTED);
        try{
            // Bluetooth broadcasts originate from a separate privileged Android process.
            if(android.os.Build.VERSION.SDK_INT>=33)registerReceiver(disconnectReceiver,filter,RECEIVER_EXPORTED);
            else registerReceiver(disconnectReceiver,filter);
            observingDisconnect=true;
        }catch(SecurityException unavailable){/* The foreground health check still detects loss. */}
    }
    private void lostLink(boolean reconnect){
        closeBluetooth();
        session.inventoryConfirmed=false;
        session.inventory=Map.of();
        session.bluetoothAttempts=0;
        session.bluetoothStage="";
        session.bluetoothPhase=null;
        renderSession();
        if(reconnect && session.pausedAt==0)connectKnownCar();
    }

    @Override protected void onPause() {
        foregroundRevision++;
        if(observingDisconnect){unregisterReceiver(disconnectReceiver);observingDisconnect=false;}
        session.pausedAt=android.os.SystemClock.elapsedRealtime();
        main.removeCallbacks(freshnessTick); super.onPause();
    }

    private void checkConnectionFreshness() {
        main.removeCallbacks(freshnessTick);main.postDelayed(freshnessTick,5000);
        boolean wired=EnetWorkspace.connected();
        WorkbenchSession enet=EnetWorkspace.peek();
        if(enet!=null && !enet.busy && !session.taskBusy && session.renderedRoute!=-1 &&
                (!wired || enet.sshNetwork!=null && getSystemService(android.net.ConnectivityManager.class).getNetworkCapabilities(enet.sshNetwork)==null)){
            if(wired)hu().disconnect();
            wired=false;
            if(session.lease!=null && !session.lease.expired() && !session.agentStopped && !session.bluetoothNeedsAttention &&
                    session.selectedAddress!=null && !hasEthernet() &&
                    !session.lastHost.isEmpty() && session.lastHost.equals(prefs().getString("lease_host",""))){
                session.sessionLog.record("BLUETOOTH","ENET disconnected","Using saved pairing. No operation replayed.");
                if(session.bluetooth==null)connectKnownCar();
                if(session.bluetooth!=null && session.bluetooth.isConnected())getPreferences(MODE_PRIVATE).edit().putString("last_route","Bluetooth").apply();
            }
        }
        long route=wired && enet!=null?enet.ssh.generation():-1;
        if(session.renderedRoute!=route)renderSession();
        else renderLinkDetails(wired,session.bluetooth!=null&&session.bluetooth.isConnected());
        if(session.lease!=null&&session.lease.expired()){
            session.listenerRevision++;
            BluetoothCompanion.stopListening();
            session.lease=null;prefs().edit().remove("lease_session").remove("lease_pin").remove("lease_expiry").apply();
            markDisconnected("Bluetooth session expired. Use Install agent over ENET to connect again.");renderSession();return;
        }
        BluetoothCompanion connection=session.bluetooth;
        if(connection==null||!connection.isConnected()){
            if(connection!=null){if(!session.taskBusy)lostLink(true);return;}
            ensureListening();
            return;
        }
        long now=android.os.SystemClock.elapsedRealtime();
        if(session.taskBusy || pendingStoreReads>0)return;
        if(now<session.nextPing){
            if(screen.selectedTab()==0 && now>=nextStoreSync)onStoreVisible();
            return;
        }
        boolean returning=session.nextPing==0;
        session.nextPing=now+30000;
        worker.execute(()->{if(session.taskBusy||connection!=session.bluetooth)return;try{
            connection.call(()->{connection.client().ping();return null;},returning?4500:10000);
            postCurrent(owner->{
                if(connection!=owner.session.bluetooth)return;
                if(owner.screen.selectedTab()==0)owner.onStoreVisible();
                else if(returning)owner.refreshVisibleBluetoothData(connection);
            });
        }catch(Exception failure){
            postCurrent(owner->{
                if(connection!=session.bluetooth || session.userDisconnected)return;
                owner.lostLink(true);
            });
        }});
    }

    private void renderLinkDetails(boolean wired,boolean bluetooth){
        boolean ethernet=wired||hasEthernet();
        screen.setRouteAction(InlineHu.connecting(EnetWorkspace.peek()),session.listening.get()&&!session.userDisconnected,ethernet,
                getPreferences(MODE_PRIVATE).getString("last_route",""));
        screen.setLinkDetails(ethernet?"ENET: detected":"ENET: not detected",
                wired?"SSH: connected":"SSH: not connected",
                bluetooth?"Bluetooth: authenticated":session.listening.get()?"Bluetooth: connecting":"Bluetooth: disconnected");
        String progress=session.bluetoothStage,action="Check Bluetooth connection";
        if(!bluetooth){
            if(session.agentStopped){
                progress="Agent stopped. Start it over ENET.";
                action=wired?"Start agent":"Connect over ENET";
            }else if(session.lease==null||session.lease.expired()){
                progress="Pair with iDrive in Bluetooth settings, then connect.";
                action="Connect";
            }else if(!BluetoothCompanion.permitted(this)){
                progress="Allow Nearby devices to check Bluetooth.";
                action="Allow Nearby devices";
            }else if(session.bluetoothPairingProblem){
                action="Open Bluetooth settings";
            }else if(session.selectedAddress==null){
                progress="Choose the paired head unit to connect.";action="Choose paired HU";
            }else if(session.bluetoothPhase==BluetoothCompanion.Stage.NO_REPLY||session.bluetoothNeedsAttention){
                action="Retry Bluetooth";
            }else if(progress.isEmpty())progress="Check Bluetooth for the saved head unit.";
        }
        screen.setBluetoothProgress(progress);
        screen.setBluetoothAction(action);
    }

    private void showWiredOverview(HuOverview info){
        if(info.storeAbsent() && EnetWorkspace.connected() &&
                new StoreOperationJournal(getApplicationContext()).read().phase==StoreOperationState.Phase.REMOVED &&
                !prefs().getString("lease_host","").isEmpty() &&
                prefs().getString("lease_host","").equals(EnetWorkspace.peek().ssh.verifiedFingerprint())){
            try{retireRemovedStoreReceipt(prefs().getString("lease_session",""));}
            catch(IOException error){showFailure(error.getMessage());}
        }
        session.wiredOverview=info;session.lastObservedOverview=info;renderSession();
    }
    private HuOverview currentWiredOverview(){
        WorkbenchSession enet=EnetWorkspace.peek();
        return enet!=null&&EnetWorkspace.connected()&&session.wiredOverviewGeneration==enet.ssh.generation()&&
                session.enetRevision==enet.connectionRevision?session.wiredOverview:HuOverview.empty();
    }
    private void renderAutostartState(){
        BluetoothCompanion connection=session.bluetooth;
        boolean bluetooth=connection!=null&&connection.isConnected();
        HuOverview wired=currentWiredOverview(), wireless=bluetooth?session.bluetoothOverview:HuOverview.empty();
        HuOverview active=EnetWorkspace.connected()?wired:wireless;
        screen.setAutostartState(active,active);
    }

    private void copyVerified(InputStream input,File destination,long limit,String expectedDigest)throws IOException {
        copyBounded(input,destination,limit);
        if(!sha256(destination).equals(expectedDigest)) { destination.delete(); throw new IOException("Store kit archive digest mismatch"); }
    }
    private static void copyBounded(InputStream input,File destination,long limit)throws IOException {
        try(InputStream in=input;OutputStream out=new FileOutputStream(destination)) {
            byte[] buffer=new byte[16384];long total=0;int n;
            while((n=in.read(buffer))!=-1) { if(Thread.currentThread().isInterrupted())throw new IOException("Copy interrupted"); if(total>limit-n)throw new IOException("Archive exceeds size limit");out.write(buffer,0,n);total+=n; }
            out.flush();
        } catch(IOException e) { destination.delete(); throw e; }
    }
    private static String sha256(File file)throws IOException {
        try(InputStream in=new FileInputStream(file)) {
            MessageDigest digest=MessageDigest.getInstance("SHA-256");byte[] buffer=new byte[16384];int n;while((n=in.read(buffer))!=-1)digest.update(buffer,0,n);
            StringBuilder out=new StringBuilder();for(byte b:digest.digest())out.append(String.format(Locale.ROOT,"%02x",b&255));return out.toString();
        } catch(NoSuchAlgorithmException e) { throw new IOException("SHA-256 unavailable",e); }
    }
    private static String formatUtc(long millis) { return Instant.ofEpochMilli(millis).toString(); }
    private static String safeMessage(Exception e) { String m=e.getMessage(); return m==null||m.isBlank()?e.getClass().getSimpleName():m; }

    @Override protected void onDestroy() {
        main.removeCallbacks(freshnessTick);
        session.sessionLog.record("LIFECYCLE","Companion destroyed","controller="+session.id+" changingConfigurations="+isChangingConfigurations()+" finishing="+isFinishing()+" busy="+session.taskBusy+" bluetooth="+(session.bluetooth!=null&&session.bluetooth.isConnected()));
        session.task.detach(this);if(session.owner.get()==this)session.owner.clear();
        if(!isChangingConfigurations()){BluetoothCompanion.stopListening();closeBluetooth();WorkbenchSession enet=EnetWorkspace.peek();if(enet!=null)enet.task.detach(session.enetOwner);session.task.close();session.catalogWorker.shutdownNow();EnetWorkspace.release(session.enetOwner,false);}
        super.onDestroy();
    }
    @Override protected void onSaveInstanceState(Bundle state){super.onSaveInstanceState(state);if(screen!=null)state.putInt("store_tab",screen.selectedTab());state.putBundle("navigation",screen.saveNavigation());if(session.deferredArchive!=null){state.putString("store_archive_path",session.deferredArchive);state.putBoolean("local_store",true);}else if(session.storeArchive!=null){state.putString("store_archive_path",session.storeArchive.getAbsolutePath());state.putBoolean("local_store",session.storeVersion!=null&&session.storeVersion.startsWith("local-"));}}
    @Override public void onBackPressed(){if(screen!=null&&screen.handleBack())return;if(session.taskBusy){screen.showMessage("An operation is running. Keep the app open until it finishes.");return;}super.onBackPressed();}

}
