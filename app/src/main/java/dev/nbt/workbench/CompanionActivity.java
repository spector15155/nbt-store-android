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
    private static final int SAVE_LOG=502, BLUETOOTH_PERMISSION=503, PICK_NBTPKG=504;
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
        getWindow().setFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE,android.view.WindowManager.LayoutParams.FLAG_SECURE);
        session.sessionLog=SessionLog.open(getFilesDir(),appVersion());
        if(session.catalog==null)session.catalog=new CatalogRepository();
        session.selectedAddress=getPreferences(MODE_PRIVATE).getString("selected_hu_address",null);
        if(!reattached)loadLease();
        screen=new CompanionScreen(this,this);
        setContentView(screen.getView());
        screen.setHeadUnit(getPreferences(MODE_PRIVATE).getString("selected_hu_name",""));
        screen.setConnection("Bluetooth is not connected",false,true);
        screen.setProxy(getPreferences(MODE_PRIVATE).getString("relay_proxy_host",""),getPreferences(MODE_PRIVATE).getString("relay_proxy_port",""));
        if(state!=null){int tab=state.getInt("store_tab",0);if(tab==1)screen.showInstall();else if(tab==2)screen.showLab();else if(tab==3)screen.showDebug();}
        prepareEnet();
        screen.setAgentState(session.lease!=null&&!session.lease.expired(),session.lease==null?"":leaseExpiry(session.lease));
        session.sessionLog.record("LIFECYCLE","Companion attached","controller="+session.id+" retained="+reattached+" busy="+session.task.snapshot().busy()+". No implicit agent startup or connection.");
        String savedArchive=state==null?null:state.getString("store_archive_path");
        session.task.attach(this,this::renderTask);
        if(!reattached){if(savedArchive!=null&&state.getBoolean("local_store",false))restoreLocalStore(savedArchive);else useBundledStore(false);refreshCatalog();}
        else{renderSession();if(session.navigation!=null)screen.restoreNavigation(session.navigation);else screen.showLab();}
        if(state!=null&&!reattached)screen.restoreNavigation(state.getBundle("navigation"));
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
        boolean saved=prefs().edit().putString("lease_session",value.session()).putString("lease_pin",value.serverCertificateSha256())
                .putLong("lease_expiry",value.expiresUtcMillis()).putBoolean("lease_readiness",true).commit();
        screen.setAgentState(saved&&!value.expired(),leaseExpiry(value));
        session.sessionLog.record("COMPANION","Bluetooth enrollment",saved?(value.persistent()?"Installed agent enrollment retained across HU boots":"Session expires UTC "+leaseExpiry(value)):"Phone could not save enrollment receipt");
        return saved;
    }

    private void refreshCatalog() {
        if(session.catalogBusy)return;session.catalogBusy=true;session.catalogFailed=false;screen.setCatalogLoading();
        session.catalogWorker.execute(()->{
            try{
                List<CatalogRelease> latest=session.catalog.refresh();
                session.sessionLog.record("CATALOG","Release catalog refreshed",session.catalog.refreshSummary());
                session.catalogNote=session.catalog.hasRejectedReleases()?"Published releases exist, but some do not match this store format. See the session log for details.":"";session.releases=new ArrayList<>(latest);session.catalogLoaded=true;session.catalogBusy=false;session.catalogFailed=false;
                for(CatalogRelease release:latest){File cached=new File(getFilesDir(),"catalog-cache/"+release.id+"-"+release.version+".zip");if(cached.isFile()&&cached.length()==release.assetSize&&sha256(cached).equals(release.assetDigest))session.downloads.put(release.id,release.version);}
                postCurrent(CompanionActivity::renderSession);
            }catch(Exception error){session.sessionLog.record("ERROR","Catalog refresh",safeMessage(error));session.catalogBusy=false;session.catalogFailed=true;postCurrent(CompanionActivity::renderSession);}

        });
    }

    @Override public void onRefreshCatalog() { refreshCatalog(); }

    @Override public void onOpenTetherSettings(){openTetherSettings();}
    @Override public void onConnectHu(){
        if(session.taskBusy)return;
        saveProxy();
        InlineHu hu=hu();
        if(EnetWorkspace.connected())hu.disconnect();
        else hu.connect();
    }
    @Override public void onInstallStore(){if(!session.taskBusy)hu().install(session.storeBundle);}
    @Override public void onStoreAutostart(boolean enabled){
        WorkbenchSession enet=EnetWorkspace.peek();
        if(session.taskBusy||enet==null||enet.busy||!EnetWorkspace.connected())return;
        HuOverview state=currentWiredOverview();
        if(!state.storeAutostart().equals(enabled?"off":"on"))return;
        invalidateAutostartState();
        hu().storeAutostart(enabled);
    }
    @Override public void onRemoveStoreFiles(){if(!session.taskBusy)hu().removeStoreFiles();}
    @Override public void onStartInstalledStore(){if(!session.taskBusy)hu().startInstalled(session.storeBundle);}
    private void saveProxy(){getPreferences(MODE_PRIVATE).edit().putString("relay_proxy_host",screen.proxyHost()).putString("relay_proxy_port",screen.proxyPort()).apply();}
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
        if(session.taskBusy)return;
        if(session.lease==null||session.lease.expired()){
            if(EnetWorkspace.connected())screen.showInstall();else onConnectHu();
            return;
        }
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
            if(prefs().getBoolean("lease_readiness",false)){
                if(session.selectedAddress==null)chooseBluetoothHeadUnit();
                else{
                    session.lastBluetoothProgress=null;session.bluetoothPhase=null;
                    bluetoothProgress("Retrying the paired head unit");
                    restartBluetoothListener();
                }
            }
            else{
                screen.showMessage("Connect over ENET and select Install / connect agent to update Bluetooth on the HU.");
                ensureListening();
            }
            return;
        }
        runWorker("Checking Bluetooth connection",()->{
            session.status=connection.call(()->connection.client().status(),15000);
            return "Bluetooth connection verified. The head unit replied over the authenticated Bluetooth link.";
        },()->markBluetoothFailure("Bluetooth connection check failed."));
    }
    @Override public void onInstallAgent(){
        if(session.taskBusy)return;
        if(!BluetoothCompanion.permitted(this)){installAgentAfterPermission=true;requestPermissions(new String[]{Manifest.permission.BLUETOOTH_CONNECT},BLUETOOTH_PERMISSION);return;}
        if(session.lease!=null&&!session.lease.persistent()&&!session.lease.expired()){screen.showMessage("Stop the temporary Bluetooth agent before installing the persistent agent.");return;}
        hu().installAgent(value->{if(saveLease(value)){
            session.bluetoothNeedsAttention=false;session.bluetoothPairingProblem=false;session.bluetoothPhase=null;
            session.agentState=null;session.overviewRevision=-1;
            closeBluetooth();renderSession();screen.showLab();restartBluetoothListener();
            if(session.selectedAddress==null)chooseBluetoothHeadUnit();
        }});
    }
    private void restartBluetoothListener(){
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
            new AlertDialog.Builder(this).setTitle("Select your paired head unit")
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
        if(session.taskBusy)return;BluetoothCompanion connection=session.bluetooth;
        if(connection==null||!connection.isConnected()){screen.showMessage("Connect to the Bluetooth agent first.");return;}
        runWorker("Starting stock SSH over Bluetooth",()->connection.call(()->connection.client().startSsh(),30000),()->markBluetoothFailure("SSH start reply was not confirmed. Check the connection before another request."));
    }
    @Override public void onAgentAutostart(boolean enabled){
        WorkbenchSession enet=EnetWorkspace.peek();
        if(session.taskBusy||(enet!=null&&enet.busy))return;
        BluetoothCompanion connection=session.bluetooth;
        boolean bluetooth=connection!=null&&connection.isConnected();
        HuOverview state=bluetooth?session.bluetoothOverview:currentWiredOverview();
        if(!state.agentAutostart().equals(enabled?"off":"on")||state.agentVersion().equals("Absent"))return;
        if(!enabled){manageAgent("disable");return;}
        long generation=enet==null?-1:enet.ssh.generation();
        new AlertDialog.Builder(this).setTitle("Bluetooth agent autostart")
            .setMessage("The agent starts with the store when the HU boots. Turning on agent autostart also turns on Store autostart.")
            .setNegativeButton("Cancel",null).setPositiveButton("Enable with store",(d,w)->{
                boolean sameLink=bluetooth?connection==session.bluetooth&&connection.isConnected():
                        (session.bluetooth==null||!session.bluetooth.isConnected())&&
                        enet==EnetWorkspace.peek()&&EnetWorkspace.connected()&&enet.ssh.generation()==generation;
                if(sameLink)manageAgent("enable");else screen.showMessage("The HU connection changed. Check autostart again.");
            }).show();
    }
    @Override public void onRemoveAgent(){
        if(session.taskBusy)return;
        new AlertDialog.Builder(this).setTitle("Remove Bluetooth agent?")
            .setMessage("Removes the installed agent and its phone enrollment, and disconnects Bluetooth. The store and stock SSH stay installed. Installing the agent again requires ENET SSH access.")
            .setNegativeButton("Cancel",null).setPositiveButton("Remove agent",(d,w)->manageAgent("remove")).show();
    }
    private void manageAgent(String action){
        WorkbenchSession enet=EnetWorkspace.peek();
        if(session.taskBusy||(enet!=null&&enet.busy))return;
        BluetoothCompanion connection=session.bluetooth;
        invalidateAutostartState();
        if(connection!=null&&connection.isConnected()){
            runWorker("Bluetooth agent: "+action,()->{
                CompanionClient.AgentState result=connection.call(()->connection.client().manageAgent(action),30000);session.agentState=result;
                if(!result.installed())clearAgentEnrollment();return result.message();
            },()->markBluetoothFailure("Agent action reply was not confirmed. No automatic retry was sent."));
        }else if(EnetWorkspace.connected())hu().agentControl(action,result->{session.agentState=result;if(!result.installed())clearAgentEnrollment();renderSession();});
    }
    private void invalidateAutostartState(){
        session.wiredOverviewGeneration=-1;
        session.overviewRevision=-1;
        session.bluetoothOverview=HuOverview.empty();
        session.refreshBluetoothOverview=true;
        renderAutostartState();
    }
    private void clearAgentEnrollment(){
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
    @Override public void onCheckStore(){if(!session.taskBusy){if(session.storeBundle!=null)EnetWorkspace.peek().managerBundle=session.storeBundle;hu().checkStore();}}
    @Override public void onUnloadStore(){if(!session.taskBusy)hu().unload();}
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
            if(snap.busy()||!session.task.snapshot().busy())screen.setBusy(snap.busy(),snap.busy()?snap.label():"");
            if(snap.message()!=null&&!snap.message().isEmpty()){
                if(snap.failed())showFailure(snap.message());else screen.showMessage(snap.message());
            }
            renderSession();
        });
    }
    private InlineHu hu(){prepareEnet();return new InlineHu(this,EnetWorkspace.peek());}

    @Override public void onActivityResult(int requestCode,int resultCode,Intent data) {
        super.onActivityResult(requestCode,resultCode,data);
        if(requestCode==SAVE_LOG) {
            byte[] bytes=session.pendingLog; session.pendingLog=null;
            if(resultCode!=RESULT_OK||data==null||data.getData()==null||bytes==null) { session.sessionLog.record("EXPORT","Session log export cancelled",""); return; }
            Uri uri=data.getData();
            runWorker("Saving session log",()->{
                try(OutputStream output=getContentResolver().openOutputStream(uri,"wt")) { if(output==null)throw new IOException("Cannot open selected destination"); output.write(bytes); output.flush(); }
                return "Session log saved to the selected document. Nothing was sent automatically.";
            },null);
            return;
        }

        if(requestCode==PICK_NBTPKG){
            if(resultCode!=RESULT_OK||data==null||data.getData()==null){screen.showMessage("No .nbtpkg selected.");return;}
            Uri uri=data.getData();
            runWorker("Verifying .nbtpkg",()->{
                File dir=new File(getFilesDir(),"nbtpkg-cache");
                try(InputStream in=getContentResolver().openInputStream(uri)){
                    if(in==null)throw new IOException("Cannot open selected document");
                    NbtpkgArchive.Verified verified=NbtpkgArchive.verify(in,dir);
                    session.nbtpkg=verified;
                    session.sessionLog.record("NBTPKG","Local package verified",verified.summary());
                    session.openVerifiedPackage=true;
                    if(verified.manifest.laterFormat) return "Package verified with later-format fields. Install is blocked until those fields are supported.\n"+verified.summary();
                    return "Package verified.\n"+verified.summary();
                }
            },null);
        }
    }

    @Override public void onRequestPermissionsResult(int requestCode,String[] permissions,int[] grantResults) {
        super.onRequestPermissionsResult(requestCode,permissions,grantResults);
        if(requestCode==BLUETOOTH_PERMISSION) {
            boolean install=installAgentAfterPermission,choose=chooseHuAfterPermission;
            installAgentAfterPermission=false;chooseHuAfterPermission=false;
            session.bluetoothPermissionDenied=grantResults.length==0||grantResults[0]!=android.content.pm.PackageManager.PERMISSION_GRANTED;
            if(!session.bluetoothPermissionDenied){if(install)onInstallAgent();else if(choose)chooseBluetoothHeadUnit();else onCheckBluetooth();}
            else showFailure("Allow Nearby devices in Android to check the Bluetooth connection.");
            renderLinkDetails(EnetWorkspace.connected(),false);
        }
    }

    private void ensureListening() {
        if(isFinishing()||session.lease==null||session.lease.expired()||session.bluetoothNeedsAttention)return;
        if(session.bluetooth!=null&&session.bluetooth.isConnected())return;
        if(!BluetoothCompanion.permitted(this))return;
        if(!session.listening.compareAndSet(false,true))return;
        BluetoothCompanion.Lease lease=session.lease;
        String target=prefs().getBoolean("lease_readiness",false) && session.selectedAddress!=null?session.selectedAddress:"";
        session.sessionLog.record("BLUETOOTH","Waiting for the car",target.isEmpty()?"Listening for NbtStoreDebug":"Publishing NbtStoreDebug and signaling the paired HU");
        new Thread(()->{
            boolean listenAgain=false;
            try{
                BluetoothCompanion connection=BluetoothCompanion.acceptFromCar(getApplicationContext(),lease,target,
                        line->session.sessionLog.record("BLUETOOTH","RFCOMM",line),
                        stage->{if(session.lease==lease){
                            session.bluetoothPhase=stage;
                            if(stage!=BluetoothCompanion.Stage.NO_REPLY)session.lastBluetoothProgress=stage;
                            bluetoothProgress(stage.label);
                            if(stage==BluetoothCompanion.Stage.NO_REPLY)postCurrent(current->{
                                if(session.bluetoothPhase==stage)current.showFailure("The HU did not call back. Wake it and retry Bluetooth, or connect over ENET to check the agent.");
                            });
                        }});
                if(session.lease!=lease||lease.expired()){connection.close();return;}
                finishLink(connection);
            }catch(Exception failure){
                String reason=safeMessage(failure);
                session.sessionLog.record("BLUETOOTH","Still waiting",reason);
                listenAgain=reason.contains("has not opened the link yet");
                if(session.lease==lease&&!lease.expired()&&!listenAgain){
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
            }finally{session.listening.set(false);}
            if(listenAgain)postCurrent(CompanionActivity::ensureListening);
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
        if(EnetWorkspace.connected()){requestWiredOverview(enet);return;}
        BluetoothCompanion connection=session.bluetooth;
        if(connection!=null&&connection.isConnected()){
            requestBluetoothOverview(connection);
        }else screen.showMessage("Connect to the head unit to refresh its details.");
    }
    private void requestBluetoothOverview(BluetoothCompanion connection){
        session.refreshBluetoothOverview=false;
        runWorker("Reading HU details over Bluetooth",()->{
            CompanionClient.Status status=connection.call(()->connection.client().status(),15000);
            HuOverview observed=readBluetoothOverview(connection,status);
            if(connection==session.bluetooth&&connection.isConnected()){
                session.status=status;
                session.bluetoothOverview=observed;
                session.lastObservedOverview=observed;
            }
            return null;
        },null);
    }
    private void requestWiredOverview(WorkbenchSession enet){
        session.overviewRevision=enet.connectionRevision;
        long generation=enet.ssh.generation();
        hu().readOverview(info->{
            if(EnetWorkspace.peek()!=enet||!EnetWorkspace.connected()||generation!=enet.ssh.generation())return;
            session.wiredOverviewGeneration=generation;
            showWiredOverview(info);
        });
    }

    @Override public void onRememberBoot(){readColdStart(true);}
    @Override public void onCheckBoot(){readColdStart(false);}

    private void readColdStart(boolean remember){
        WorkbenchSession enet=EnetWorkspace.peek();
        if(session.taskBusy||(enet!=null&&enet.busy))return;
        ColdStartCheck check=new ColdStartCheck(this);
        ColdStartCheck.Baseline original=check.baseline();
        if(!remember&&original==null)return;
        BluetoothCompanion connection=session.bluetooth;
        if(connection!=null&&connection.isConnected()){
            session.checkStartupOnBluetooth=false;
            runWorker(remember?"Remembering the current HU boot":"Checking HU startup over Bluetooth",()->{
                ColdStartCheck.Observation observation=connection.call(()->{
                    String raw;
                    try{raw=connection.client().manageAgent("startup").message();}
                    catch(IOException refused){
                        session.sessionLog.record("STARTUP","Agent startup report unavailable",safeMessage(refused));
                        return null;
                    }
                    return ColdStartCheck.Observation.parse(raw);
                },30000);
                if(observation==null)throw new IOException("The connected agent did not provide a startup report. Check the link or use Install / connect agent over ENET.");
                if(session.bluetooth!=connection)throw new IOException("Bluetooth changed while reading startup.");
                return saveStartupCheck(check,observation,remember,original,true);
            },null);
        }else if(EnetWorkspace.connected()){
            session.checkStartupOnBluetooth=false;
            hu().readStartup(observation->postCurrent(current->{
                try{
                    current.screen.showMessage(saveStartupCheck(check,observation,remember,original,false));
                    current.renderSession();
                }catch(IOException error){current.showFailure(safeMessage(error));}
            }));
        }else if(!remember&&session.lease!=null&&!session.lease.expired()){
            session.checkStartupOnBluetooth=true;
            screen.showMessage("Waiting for the saved HU over Bluetooth. If it does not respond, reconnect ENET and check again.");
            onCheckBluetooth();
        }else {
            screen.showLab();
            screen.showMessage("Connect to the HU before "+(remember?"remembering its current boot.":"checking startup."));
        }
    }

    private String saveStartupCheck(ColdStartCheck check,ColdStartCheck.Observation observation,boolean remember,
                                    ColdStartCheck.Baseline original,boolean bluetooth)throws IOException{
        String result;
        if(remember){
            check.remember(observation);
            result="Current HU boot saved. Unplug ENET, let the car fully shut down, then check after restarting.";
        }else result=check.record(original,observation,bluetooth);
        session.sessionLog.record("STARTUP",remember?"Baseline saved":"Startup result",(bluetooth?"Bluetooth":"ENET")+"\n"+result);
        return result;
    }

    private HuOverview readBluetoothOverview(BluetoothCompanion connection,CompanionClient.Status status)throws Exception{
        return connection.call(()->{
            try{return HuOverview.parse(connection.client().manageAgent("details").message());}
            catch(IOException unsupported){
                try{
                    CompanionClient.AgentState state=connection.client().manageAgent("status");
                    return new HuOverview(status.storeDigest(),"unknown",state.installed()?"Unreported":"Absent",
                            state.installed()?state.autostart()?"on":"off":"unknown",false);
                }catch(IOException unavailable){return new HuOverview(status.storeDigest(),"unknown","","unknown",false);}
            }
        },15000);
    }

    private void finishLink(BluetoothCompanion connection)throws Exception{
            String peer=connection.peerAddress();
            if(!peer.isEmpty())session.selectedAddress=peer;
            CompanionClient.Status connectedStatus=connection.call(()->connection.client().status(),30000);
            CompanionClient.Inventory fresh=connection.call(()->connection.client().inventory(),30000);
            Map<String,String> versions=new HashMap<>();
            for(CompanionClient.Plugin plugin:fresh.plugins()) versions.put(plugin.id(),plugin.version());
            String operationReport=queryUncertainOperation(connection);
            if(!connection.isConnected())throw new IOException("Connection closed while querying the previous operation");
            session.bluetoothOverview=HuOverview.empty();
            session.bluetooth=connection;
            session.inventory=fresh.omitted()==0?Map.copyOf(versions):Map.of();
            session.inventoryConfirmed=fresh.omitted()==0;
            session.status=connectedStatus;
            if(session.lease!=null&&session.lease.persistent())session.agentState=connection.call(()->connection.client().manageAgent("status"),15000);
            session.bluetoothOverview=readBluetoothOverview(connection,connectedStatus);
            session.lastObservedOverview=session.bluetoothOverview;
            String summary="Connected. Confirmed inventory has "+fresh.plugins().size()+" managed entries"+(fresh.omitted()>0?" and "+fresh.omitted()+" omitted entries; install state is incomplete.":".");
            if(!operationReport.isEmpty())summary+="\nPrevious Bluetooth operation query: "+operationReport;
            if(connectedStatus.storeMapping()==1){summary+="\nThe store library is loaded. Store update is unavailable until the HMI is restarted normally and the store is left unopened.";}
            else if(connectedStatus.storeMapping()==2){summary+="\nStore mapping is unknown; store updates are disabled.";}
            if(!connectedStatus.mutationsAvailable())summary+="\nHU reports mutations unavailable.";
            String shown=summary;
            session.sessionLog.record("BLUETOOTH","Connected to HU","Inventory rows="+fresh.plugins().size()+", omitted="+fresh.omitted()+", store mapping="+connectedStatus.storeMapping()+", mutations="+connectedStatus.mutationsAvailable());
            postCurrent(current->{
                current.screen.setConnection("Connected",true,false);
                current.screen.showInventory(session.inventoryConfirmed?session.inventory:null,session.inventoryConfirmed);
                current.screen.setAgentState(session.lease!=null&&!session.lease.expired(),session.lease==null?"":leaseExpiry(session.lease));
                current.screen.showMessage(shown);
                current.renderAutostartState();
                for(CatalogRelease release:session.releases) current.screen.setAppSupport(release.id,false,false,"You can download this app to your phone. Installing or removing it on the head unit is not available yet.");
                if(session.checkStartupOnBluetooth)current.readColdStart(false);
            });
    }

    @Override public void onRefreshInventory() {
        BluetoothCompanion connection=session.bluetooth;
        if(connection==null||!connection.isConnected()) { screen.showMessage("The car has not connected yet."); return; }
        runWorker("Refreshing HU inventory",()->{
            CompanionClient.Status current=connection.call(()->connection.client().status(),30000);
            CompanionClient.Inventory fresh=connection.call(()->connection.client().inventory(),30000);
            Map<String,String> versions=new HashMap<>(); for(CompanionClient.Plugin plugin:fresh.plugins())versions.put(plugin.id(),plugin.version());
            session.inventoryConfirmed=fresh.omitted()==0; session.inventory=session.inventoryConfirmed?Map.copyOf(versions):Map.of();
            session.status=current;
            main.post(()->{
                if(connection!=session.bluetooth)return;
                screen.setConnection("Connected",true,false);
                screen.showInventory(session.inventoryConfirmed?session.inventory:null,session.inventoryConfirmed);
                screen.showMessage(fresh.omitted()==0?"HU inventory refreshed from a confirmed response."+(current.storeMapping()==1?" The store library is loaded; leave it unopened and restart the HMI normally before a store update.":current.storeMapping()==2?" Store mapping is unknown; Bluetooth store updates are disabled.":""):
                        "HU inventory response omitted "+fresh.omitted()+" rows; the snapshot is incomplete and package actions remain disabled.");
            });
            return null;
        },()->markBluetoothFailure("HU inventory refresh failed; the previous snapshot is stale."));
    }

    private String queryUncertainOperation(BluetoothCompanion connection) {
        PendingReceipt receipt=PendingReceipt.read(prefs());
        if(receipt==null||receipt.phase.equals("COMPLETE"))return "";
        if(receipt.offer==null)return "A saved operation receipt is malformed. It cannot be replayed or queried; inspect the session log before another update.";
        if(session.lease==null||!receipt.leaseSession.equals(session.lease.session())) return "Previous operation belongs to another Bluetooth agent. No query or replay was attempted; inspect the phone receipt and HU state over ENET.";
        if(receipt.phase.equals("QUERY_FAILED")) return "The previous read-only operation query failed. No mutation was repeated; the exact receiving operation may be resumed only by explicit user action.";
        try {
            String result=connection.call(()->connection.client().operation(receipt.offer),30000);
            PendingReceipt queried=receipt.withQuery(result,Instant.now().toString());
            if(queried.phase.equals("COMPLETE")){StoreOperationJournal journal=new StoreOperationJournal(getApplicationContext());StoreOperationState s=journal.read();if(s.operation.equals(receipt.offer.operation())&&s.target.equals("BT:"+session.lease.serverCertificateSha256()))journal.save(s.with(StoreOperationState.Phase.COMPLETE));}
            if(!queried.save(prefs()))return "State queried but the phone receipt update failed; no operation was replayed.";
            session.sessionLog.record("BLUETOOTH","Queried prior operation",receipt.offer.operation()+"\nHU state: "+result);
            return receipt.offer.operation()+" state: "+result+". No transfer or commit was retried.";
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

    @Override public void onDownload(String appId) {
        if(session.taskBusy)return;
        CatalogRelease release=null; for(CatalogRelease candidate:session.releases)if(candidate.id.equals(appId)){release=candidate;break;}
        if(release==null){screen.showMessage("This release is no longer in the current catalog. Refresh before downloading.");return;}
        CatalogRelease selected=release;
        session.downloading=true;
        runWorker("Downloading and verifying "+selected.name,()->{try{
            File cache=new File(getFilesDir(),"catalog-cache");
            if(!cache.isDirectory()&&!cache.mkdirs())throw new IOException("Cannot create private catalog cache");
            CatalogPackage verified=session.catalog.download(selected,cache,session.cancelDownload::get,n->session.task.message("Downloading "+selected.name+": "+n+" / "+selected.assetSize+" bytes"));
            session.downloads.put(verified.release.id,verified.packageVersion);
            main.post(()->{if(!isFinishing()&&!isDestroyed())screen.setDownloaded(verified.release.id,verified.packageVersion);});
            session.sessionLog.record("CATALOG","Package downloaded and verified",verified.release.id+" "+verified.packageVersion+"\nAsset SHA-256: "+verified.release.assetDigest+"\nBytes: "+verified.release.assetSize+"\nKind: "+verified.kind);
            return "Downloaded "+verified.release.name+" "+verified.packageVersion+". Verified and saved on this phone. Installation on the head unit is not available yet.";
            }catch(Exception error){if(session.cancelDownload.get())return "Download cancelled. Previous verified downloads are kept. No vehicle operation was involved.";throw error;}finally{session.downloading=false;}
        },null);
    }

    @Override public void onInstall(String appId) { screen.showMessage("HU plugin installation is unavailable until a reviewed native transaction adapter is connected. You can download and verify the package first."); }
    @Override public void onUpdate(String appId) { onInstall(appId); }
    @Override public void onRemove(String appId) { screen.showMessage("HU package removal is unavailable until a reviewed native management adapter is connected."); }

    @Override public void onPickNbtpkg(){
        if(session.taskBusy){screen.showMessage("Wait for the current operation to finish.");return;}
        Intent picker=new Intent(Intent.ACTION_OPEN_DOCUMENT);picker.addCategory(Intent.CATEGORY_OPENABLE);picker.setType("*/*");
        picker.putExtra(Intent.EXTRA_MIME_TYPES,new String[]{"application/octet-stream","application/zip","*/*"});
        try{startActivityForResult(picker,PICK_NBTPKG);}catch(Exception e){screen.showMessage("Could not open a document picker: "+safeMessage(e));}
    }

    @Override public void onInstallNbtpkg(){
        if(new StoreOperationJournal(getApplicationContext()).read().blocksInstall()){screen.showMessage("A store operation is unresolved. Resolve it first. No nbtpkg bytes were sent.");return;}
        if(session.taskBusy){screen.showMessage("Wait for the current operation to finish.");return;}
        NbtpkgArchive.Verified pkg=session.nbtpkg;
        BluetoothCompanion connection=session.bluetooth;
        if(pkg==null){screen.showMessage("Choose and verify a .nbtpkg first.");return;}
        if(pkg.manifest.laterFormat){screen.showMessage("This package declares later-format fields. Install is refused.");return;}
        if(connection==null||!connection.isConnected()||session.lease==null||session.lease.expired()){
            screen.showLab();
            screen.showMessage("Connect to the HU over Bluetooth before installing a .nbtpkg.");
            return;
        }
        if(pkg.size>CompanionProtocol.MAX_ARCHIVE){screen.showMessage("This package exceeds the Bluetooth offer limit.");return;}
        PendingReceipt old=PendingReceipt.read(prefs());
        if(old!=null&&!old.phase.equals("COMPLETE")&&old.offer!=null&&old.offer.kind().equals("nbtpkg")){
            if(!Objects.equals(old.leaseSession,session.lease.session())){screen.showMessage("A previous nbtpkg operation belongs to another Bluetooth agent.");return;}
            if(old.phase.equals("TRANSFERRED")&&old.offer.digest().equals(pkg.sha256)){confirmNbtpkgCommit(connection,old.offer,pkg);return;}
            screen.showMessage("Previous nbtpkg operation state is unresolved ("+old.phase+"). Query it before another install.");return;
        }
        if(old!=null&&!old.phase.equals("COMPLETE")&&old.offer!=null&&old.offer.kind().equals("store")){screen.showMessage("A store Bluetooth operation is unresolved. Finish or query it first.");return;}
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
        plan.append("\nTransfer this package to the Bluetooth agent on the HU?");
        new AlertDialog.Builder(this).setTitle("Install "+pkg.manifest.name+"?")
                .setMessage(plan.toString())
                .setNegativeButton("Cancel",null)
                .setPositiveButton("Transfer",(d,w)->{
                    PendingReceipt receipt=new PendingReceipt(offer,"TRANSFER_INTENT","",Instant.now().toString(),"",session.lease.session());
                    if(!receipt.save(prefs())){screen.showMessage("Phone could not save the operation receipt. Nothing was sent.");return;}
                    startNbtpkgTransfer(connection,offer,pkg);
                }).show();
    }

    private void startNbtpkgTransfer(BluetoothCompanion connection,CompanionClient.Offer offer,NbtpkgArchive.Verified pkg){
        File archive=pkg.file;
        runWorker("Transferring nbtpkg",()->{
            session.sessionLog.record("NBTPKG","Bluetooth offer",offer.operation()+"\n"+offer.app()+" "+offer.version()+"\nSHA-256: "+offer.digest()+"\nSize: "+offer.size());
            connection.call(()->{connection.client().transfer(offer,archive,n->session.task.message("Transferring package · "+n+" / "+offer.size()+" bytes"));return null;},180000);
            PendingReceipt transferred=new PendingReceipt(offer,"TRANSFERRED","",Instant.now().toString(),"",session.lease.session());
            if(!transferred.save(prefs()))throw new IOException("Transfer completed, but phone receipt could not be saved; do not retry.");
            postCurrent(current->current.confirmNbtpkgCommit(connection,offer,pkg));
            return "Package transferred and verified by the HU. Confirm the one commit action.";
        },()->markBluetoothFailure("nbtpkg transfer stopped. Reconnect and query the saved operation; no transfer will be replayed."));
    }

    private void confirmNbtpkgCommit(BluetoothCompanion connection,CompanionClient.Offer offer,NbtpkgArchive.Verified pkg){
        if(isFinishing()||isDestroyed()||connection!=session.bluetooth||!connection.isConnected()){screen.showMessage("The Bluetooth session changed after transfer. Query the operation after reconnecting.");return;}
        String reboot=pkg.manifest.needsRebootNote();
        new AlertDialog.Builder(this).setTitle("Commit "+pkg.manifest.name+"?")
                .setMessage("The HU verified the package. Commit this single install now?\n\n"+pkg.summary()+"\nOperation: "+offer.operation()+"\n\n"+reboot+"\nIf the connection is lost after confirmation, query the operation; do not replay the commit.")
                .setNegativeButton("Do not commit",(d,w)->screen.showMessage("Package remains staged. No commit was sent."))
                .setPositiveButton("Commit once",(d,w)->{
                    if(session.taskBusy){screen.showMessage("Wait for the current operation. No commit was sent.");return;}
                    if(connection!=session.bluetooth||!connection.isConnected()||session.lease==null||session.lease.expired()){screen.showMessage("The Bluetooth session changed; no commit was sent.");return;}
                    String sessionId=session.lease.session();
                    PendingReceipt prior=PendingReceipt.read(prefs());
                    if(prior==null||prior.offer==null||!prior.offer.operation().equals(offer.operation())||!prior.phase.equals("TRANSFERRED")||!prior.leaseSession.equals(sessionId)){screen.showMessage("The durable transfer receipt changed; no commit was sent.");return;}
                    PendingReceipt sent=new PendingReceipt(offer,"COMMIT_SENT","",Instant.now().toString(),"",sessionId);
                    if(!sent.save(prefs())){screen.showMessage("Phone could not save the commit receipt. No commit was sent.");return;}
                    runWorker("Committing nbtpkg once",()->{
                        String reply=connection.call(()->connection.client().commit(offer),180000);
                        PendingReceipt completed=new PendingReceipt(offer,CompanionReceiptState.afterQuery("COMMIT_SENT",reply),reply,Instant.now().toString(),"",sessionId);
                        boolean saved=completed.save(prefs());
                        session.sessionLog.record("NBTPKG","Bluetooth commit response",offer.operation()+"\nHU state: "+reply+"\nPhone receipt saved: "+saved);
                        if(!saved)throw new IOException("HU returned a commit response, but phone receipt could not be updated. Query operation; do not retry.");
                        return "HU replied to the single nbtpkg commit: "+reply;
                    },()->markBluetoothFailure("nbtpkg commit response was not confirmed. Reconnect and query operation state; do not retry."));
                }).show();
    }

    private void useBundledStore(boolean announce) {
        session.selectionError="";
        runWorker("Verifying bundled store kit",()->{
            File cache=getDir("companion-store",MODE_PRIVATE);
            BundledStore.Loaded loaded=BundledStore.load(getAssets().open("store/manager.zip"),getAssets().open("store/metadata.properties"),cache);
            File raw=new File(cache,"bundled-"+loaded.digest()+".zip");
            copyVerified(getAssets().open("store/manager.zip"),raw,65L*1024*1024,loaded.digest());
            ManagerBundle.revalidate(loaded.bundle());StoreKitSupport.require(loaded.bundle().digest(),StoreKitSupport.read(getAssets().open("store-install/kit.sha256")));session.selectionError="";session.storeBundle=loaded.bundle(); session.storeArchive=raw; session.storeVersion=loaded.version();
            session.bundledVersion=loaded.version();session.bundledDigest=loaded.bundle().digest();
            main.post(()->{if(!isFinishing()&&!isDestroyed())screen.setStoreKit("Bundled · "+loaded.version()+"\nVerified and included with this app");});
            session.sessionLog.record("STORE","Bundled store kit ready",loaded.version()+"\nArchive SHA-256: "+loaded.digest());
            return announce?"Bundled version selected. Open the ENET installer to continue.":null;
        },null);
    }

    private void restoreLocalStore(String path){
        screen.setStoreKit("Restoring selected ZIP...");
        runWorker("Checking selected ZIP",()->{
            File archive=new File(path);File folder=getDir("companion-store",MODE_PRIVATE).getCanonicalFile();
            if(java.nio.file.Files.isSymbolicLink(archive.toPath())||!folder.equals(archive.getCanonicalFile().getParentFile())||!archive.isFile()||archive.length()>65L*1024*1024)throw new IOException("The selected ZIP is unavailable. Open store setup and choose the ZIP again.");
            ManagerBundle.ImportedBundle imported;try(InputStream in=new FileInputStream(archive)){imported=StorePackageSelection.importZip(in,folder,StoreKitSupport.read(getAssets().open("store-install/kit.sha256"))).bundle();}
            ManagerBundle.revalidate(imported);StoreKitSupport.require(imported.digest(),StoreKitSupport.read(getAssets().open("store-install/kit.sha256")));session.selectionError="";session.storeBundle=imported;session.storeArchive=archive;session.storeVersion="local-"+sha256(archive).substring(0,12);
            main.post(()->{if(!isDestroyed())screen.setStoreKit("Local ZIP · verified\nSelected package restored");});return null;
        },()->{screen.setStoreKit("Selected ZIP unavailable · choose it again");screen.showMessage("The previous ZIP could not be restored. Open store setup to choose it again or select the bundled version. Nothing was sent to the HU.");});
    }

    @Override public void onUpdateStore() {
        if(session.taskBusy) { screen.showMessage("Wait for the current operation to finish."); return; }
        StoreOperationState previous=new StoreOperationJournal(getApplicationContext()).read();
        if(previous.blocksInstall()){
            BluetoothCompanion link=session.bluetooth;
            if(previous.target.startsWith("BT:") && link!=null && link.isConnected()){
                runWorker("Checking installation result",()->{
                    String result=queryUncertainOperation(link);
                    return result.isEmpty()?"Installation needs review. Open Tools for its saved status.":result;
                },null);
            }else screen.showMessage("Reconnect using the transport that started the installation to check its result.");
            return;
        }
        BluetoothCompanion connection=session.bluetooth; CompanionClient.Status observed=session.status;
        if(session.storeArchive==null||session.storeBundle==null) { screen.showMessage("Choose and verify the bundled store kit or a local store ZIP first."); return; }
        if(connection==null||!connection.isConnected()||observed==null) { screen.showMessage("Connect to the enrolled HU before offering a store kit."); return; }
        if(!session.inventoryConfirmed) { screen.showMessage("Refresh a complete confirmed HU inventory before offering a store kit."); return; }
        if(observed.storeMapping()==1) { screen.showMessage("The store library is loaded. Leave the store unopened and restart the HMI normally before offering a store update."); return; }
        if(observed.storeMapping()!=0) { screen.showMessage("Store mapping is unknown. This HU cannot safely accept a store update over Bluetooth."); return; }
        if(!observed.mutationsAvailable()) { screen.showMessage("The HU agent reports mutations unavailable. No store bytes were offered."); return; }
        if(session.storeArchive.length()>CompanionProtocol.MAX_ARCHIVE) { screen.showMessage("This store ZIP exceeds the Bluetooth offer limit. No bytes were sent."); return; }
        String archiveHash;
        try { ManagerBundle.revalidate(session.storeBundle); archiveHash=sha256(session.storeArchive); }
        catch(Exception e) { screen.showMessage("The selected store kit changed or is invalid: "+safeMessage(e)); return; }
        PendingReceipt old=PendingReceipt.read(prefs());
        if(old!=null&&!old.phase.equals("COMPLETE")) {
            if(old.offer==null) { screen.showMessage("The saved Bluetooth operation receipt is malformed. No retry is allowed; inspect the HU state over ENET."); return; }
            if(!Objects.equals(old.leaseSession,session.lease.session())) { screen.showMessage("The previous store operation belongs to a different Bluetooth agent. No query or replay is allowed from this agent."); return; }
            if(!sameStoreOffer(old.offer,archiveHash,(int)session.storeArchive.length(),session.storeVersion)) { screen.showMessage("A different store archive is selected while another operation is unresolved. Keep the matching kit selected and query its operation first."); return; }
            if(old.phase.equals("TRANSFERRED")) { confirmStoreCommit(connection,old.offer,session.lease.expiresUtcMillis()); return; }
            if(old.phase.equals("RECEIVING")||old.phase.equals("TRANSFER_INTENT")||old.phase.equals("QUERY_FAILED")) {
                new AlertDialog.Builder(this).setTitle("Resume store transfer?")
                        .setMessage("The HU reports this exact store operation is still receiving bytes. Resume its existing operation with the same archive and session? No new operation ID will be created.")
                        .setNegativeButton("Cancel",null).setPositiveButton("Resume transfer",(d,w)->resumeStoreTransfer(connection,old)) .show();
                return;
            }
            screen.showMessage("Previous Bluetooth operation state is unresolved ("+old.phase+"). Its receipt blocks new store updates. No transfer or commit will be replayed."); return;
        }
        CompanionClient.Offer offer;
        try { offer=new CompanionClient.Offer(ManagerSetup.newOperation(),archiveHash,(int)session.storeArchive.length(),"store","NpmManager",session.storeVersion); }
        catch(IllegalArgumentException e) { screen.showMessage("The store kit cannot be offered: "+safeMessage(e)); return; }
        PendingReceipt receipt=new PendingReceipt(offer,"TRANSFER_INTENT","",Instant.now().toString(),"",session.lease.session());
        if(!receipt.save(prefs())) { screen.showMessage("Phone could not save the durable operation receipt. Nothing was sent."); return; }
        startStoreTransfer(connection,offer,session.lease.expiresUtcMillis(),session.lease.session());
    }

    private boolean sameStoreOffer(CompanionClient.Offer offer,String digest,int size,String version) {
        return offer.kind().equals("store")&&offer.app().equals("NpmManager")&&offer.digest().equals(digest)&&offer.size()==size&&offer.version().equals(version);
    }

    private void resumeStoreTransfer(BluetoothCompanion connection,PendingReceipt old) {
        if(connection!=session.bluetooth||!connection.isConnected()||session.lease==null||session.lease.expired()||!old.leaseSession.equals(session.lease.session())) { screen.showMessage("The original Bluetooth agent is no longer active. No transfer was resumed."); return; }
        PendingReceipt intent=new PendingReceipt(old.offer,"TRANSFER_INTENT",old.reply,Instant.now().toString(),old.query,old.leaseSession);
        if(!intent.save(prefs())) { screen.showMessage("Could not update the durable transfer receipt. No transfer was resumed."); return; }
        startStoreTransfer(connection,old.offer,session.lease.expiresUtcMillis(),session.lease.session());
    }

    private void startStoreTransfer(BluetoothCompanion connection,CompanionClient.Offer offer,long sessionExpiry,String sessionId) {
        File archive=session.storeArchive;
        runWorker("Transferring verified store kit",()->{
            session.sessionLog.record("STORE","Bluetooth store offer",offer.operation()+"\nKit SHA-256: "+offer.digest()+"\nSize: "+offer.size()+"\nSession: "+sessionId);
            connection.call(()->{ connection.client().transfer(offer,archive,n->session.task.message("Transferring store kit · "+n+" / "+offer.size()+" bytes")); return null; },180000);
            PendingReceipt transferred=new PendingReceipt(offer,"TRANSFERRED","",Instant.now().toString(),"",sessionId);
            if(!transferred.save(prefs()))throw new IOException("Transfer completed, but phone receipt could not be saved; do not retry. Query operation state after reconnecting.");
            postCurrent(current->current.confirmStoreCommit(connection,offer,sessionExpiry));
            return "Verified store kit transferred to the HU staging service. Review and confirm the one commit action.";
        },()->markBluetoothFailure("Store transfer stopped. Reconnect and query the saved operation; no transfer or commit will be replayed."));
    }

    private void confirmStoreCommit(BluetoothCompanion connection,CompanionClient.Offer offer,long sessionExpiry) {
        if(isFinishing()||isDestroyed()||connection!=session.bluetooth||!connection.isConnected()) { screen.showMessage("The Bluetooth session changed after transfer. Query the operation after reconnecting; no commit was sent."); return; }
        new AlertDialog.Builder(this).setTitle("Commit store update?")
                .setMessage("Turn CarPlay and Android Auto off first. A prior HU froze with low-memory diagnostics while CarPlay was active; this app cannot verify projection state automatically.\n\nThe complete store kit has been transferred and verified by the HU. Commit this single store update now?\n\nSHA-256: "+offer.digest()+"\nBytes: "+offer.size()+"\nOperation: "+offer.operation()+"\n\nIf the connection is lost after confirmation, the app will query the operation and will not replay the commit.")
                .setNegativeButton("Do not commit",(d,w)->screen.showMessage("Store kit remains staged. No commit was sent. Query its operation before starting another store update."))
                .setPositiveButton("Commit once",(d,w)->{
                    if(session.taskBusy){screen.showMessage("Wait for the current operation, then confirm again. No commit was sent.");return;}
                    if(connection!=session.bluetooth||!connection.isConnected()||session.lease==null||session.lease.expired()||session.lease.expiresUtcMillis()!=sessionExpiry||session.status==null||session.status.storeMapping()!=0||!session.status.mutationsAvailable()) { screen.showMessage("The Bluetooth session or store mapping changed; no commit was sent. Query operation state after reconnecting."); return; }
                    PendingReceipt prior=PendingReceipt.read(prefs());
                    String sessionId=session.lease.session();
                    if(prior==null||prior.offer==null||!prior.offer.operation().equals(offer.operation())||!prior.phase.equals("TRANSFERRED")||!prior.leaseSession.equals(sessionId)) { screen.showMessage("The durable transfer receipt changed; no commit was sent."); return; }
                    PendingReceipt sent=new PendingReceipt(offer,"COMMIT_SENT","",Instant.now().toString(),"",sessionId);
                    if(!sent.save(prefs())) { screen.showMessage("Phone could not save the commit receipt. No commit was sent."); return; }
                    invalidateAutostartState();
                    runWorker("Committing store update once",()->{
                        StoreOperationJournal journal=new StoreOperationJournal(getApplicationContext());
                        StoreOperationState current=new StoreOperationState(StoreOperationState.Phase.MAY_HAVE_RUN,offer.operation(),session.storeBundle.digest(),"BT:"+session.lease.serverCertificateSha256());journal.save(current);
                        String reply=connection.call(()->connection.client().commit(offer),180000);
                        String phase=CompanionReceiptState.afterQuery("COMMIT_SENT",reply);if(phase.equals("COMPLETE"))journal.save(current.with(StoreOperationState.Phase.COMPLETE));
                        PendingReceipt completed=new PendingReceipt(offer,CompanionReceiptState.afterQuery("COMMIT_SENT",reply),reply,Instant.now().toString(),"",sessionId);
                        boolean saved=completed.save(prefs());
                        session.sessionLog.record("STORE","Bluetooth store commit response",offer.operation()+"\nHU state: "+reply+"\nPhone receipt saved: "+saved);
                        if(!saved)throw new IOException("HU returned a commit response, but phone receipt could not be updated. Query operation; do not retry.");
                        return "HU replied to the single store commit request: "+reply+". This response is recorded; it does not prove the store remains healthy after HMI startup.";
                    },()->markBluetoothFailure("Store commit response was not confirmed. Reconnect and query operation state; do not retry."));
                }).show();
    }

    @Override public void onCancelDownload(){if(session.downloading){session.cancelDownload.set(true);session.catalog.cancelDownload();session.task.message("Cancelling download. No vehicle operation is involved.");}}
    @Override public void onOpenLog() {
        String snapshot=session.sessionLog.snapshot();
        TextView view=new TextView(this); view.setText(snapshot); view.setTextSize(13); view.setTextColor(0xfff1f5fa); view.setPadding(24,20,24,20);
        ScrollView scroll=new ScrollView(this);scroll.addView(view);
        new AlertDialog.Builder(this).setTitle("Session log").setView(scroll).setNegativeButton("Close",null).setPositiveButton("Save log",(d,w)->saveLog()).show();
    }
    @Override public void onSaveDiagnostics(){
        HuOverview observed=session.lastObservedOverview;
        String phase=session.bluetoothPhase==null?"Not started":session.bluetoothPhase.name();
        session.sessionLog.record("DIAGNOSTICS","Summary",
                "APK: "+appVersion()+"\nManager bundled: "+session.bundledVersion+
                "\nManager last verified on HU: "+HuOverview.storeVersion(observed.storeKit(),session.bundledDigest,session.bundledVersion)+
                "\nAgent last verified on HU: "+(observed.agentVersion().isEmpty()?"Unverified":observed.agentVersion())+
                "\nCurrent route: "+currentRoute()+"\nBluetooth phase: "+phase+
                "\nLast completed Bluetooth step: "+(session.lastBluetoothProgress==null?"Unverified":session.lastBluetoothProgress.label)+
                "\nBluetooth detail: "+session.bluetoothStage+
                "\nLast failure: "+(session.lastFailure.isEmpty()?"None logged in this view":session.lastFailure));
        saveLog("nbt-store-diagnostics.txt");
    }

    private String currentRoute(){
        boolean bluetooth=session.bluetooth!=null&&session.bluetooth.isConnected();
        return EnetWorkspace.connected()?(bluetooth?"ENET and Bluetooth":"ENET"):
                bluetooth?"Bluetooth":session.listening.get()||session.bluetoothPhase!=null?"Bluetooth attempt":"Disconnected";
    }

    private void showFailure(String message){
        session.lastFailure=message;
        session.sessionLog.record("ERROR","Visible failure","Route: "+currentRoute()+"\n"+message);
        screen.showFailure(message);
    }

    @Override public void onStopAgent() {
        if(session.taskBusy)return;
        BluetoothCompanion connection=session.bluetooth;
        if(connection==null||!connection.isConnected()) { screen.showMessage("The car has not connected yet, so the stop request was not sent."); return; }
        new AlertDialog.Builder(this).setTitle("Stop Bluetooth agent?")
                .setMessage("This sends one stop request to the enrolled Bluetooth agent. If the response is lost, reconnect and query HU status. The stop request will not be retried.")
                .setNegativeButton("Cancel",null).setPositiveButton("Stop once",(d,w)->runWorker("Stopping Bluetooth agent once",()->{
                    connection.call(()->{connection.client().stopAgent();return null;},30000);
                    session.bluetooth=null;session.status=null;session.inventoryConfirmed=false;session.inventory=Map.of();
                    boolean installed=session.lease!=null&&session.lease.persistent();
                    if(!installed){session.lease=null;prefs().edit().remove("lease_session").remove("lease_pin").remove("lease_expiry").apply();}
                    prefs().edit().putString("agent_stop_result","STOP_ACKNOWLEDGED\n"+Instant.now()).commit();
                    session.sessionLog.record("BLUETOOTH","Bluetooth agent stopped","HU acknowledged stop request. No retry.");
                    postCurrent(current->{current.renderSession();current.screen.setConnection("Bluetooth disconnected",false,true);current.screen.showInventory(null,false);});
                    return installed?"Installed agent stopped for this HU session. Enrollment is retained. With autostart enabled it returns after the next HU boot; ENET can start it sooner.":"The HU acknowledged the stop request. Bluetooth is disconnected; confirm the agent state over ENET before starting another session.";
                },()->markBluetoothFailure("Stop response was not confirmed. The agent may have stopped; no retry was sent."))).show();
    }

    private void saveLog() {
        saveLog("nbt-companion-session.log");
    }
    private void saveLog(String filename) {
        session.pendingLog=session.sessionLog.bytes();
        Intent picker=new Intent(Intent.ACTION_CREATE_DOCUMENT);picker.addCategory(Intent.CATEGORY_OPENABLE);picker.setType("text/plain");picker.putExtra(Intent.EXTRA_TITLE,filename);
        try { startActivityForResult(picker,SAVE_LOG); } catch(Exception e) { session.pendingLog=null; screen.showMessage("Could not open a document picker: "+safeMessage(e)); }
    }

    private interface Work<T> { T run() throws Exception; }
    private void runWorker(String label,Work<String> work,Runnable failure) {
        if(session.taskBusy){screen.showMessage("Another operation is already in progress.");return;}
        session.taskBusy=true;session.cancelDownload.set(false);
        String id=ManagerSetup.newOperation();long started=System.nanoTime();session.sessionLog.record("OPERATION","Started","id="+id+" action="+label);
        session.task.start(label,()->{try{String result=work.run();session.sessionLog.record("OPERATION","Completed","id="+id+" duration_ms="+java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(System.nanoTime()-started)+"\nResult:\n"+String.valueOf(result));return result;}catch(Exception error){session.sessionLog.record("OPERATION","Failed","id="+id+" action="+label+"\n"+safeMessage(error));session.sessionLog.record("ERROR",label,error.getClass().getSimpleName()+": "+safeMessage(error));if(failure!=null)main.post(failure);throw error;}},null);
    }
    private void renderTask(RetainedTask.Snapshot task){
        session.taskBusy=task.busy();screen.setBusy(task.busy(),task.label());
        screen.setDownloadCancelable(task.busy()&&session.downloading);
        renderSession();
        if(task.message()!=null&&!task.message().isEmpty()){
            if(task.failed())showFailure(session.selectionError.isEmpty()?task.message():session.selectionError+"\n"+task.message());
            else screen.showMessage(task.message());
        }
        if(!task.busy()&&session.openVerifiedPackage){
            session.openVerifiedPackage=false;
            if(!task.failed())screen.openLocalPackage();
        }
    }
    private void renderSession(){
        WorkbenchSession enet=EnetWorkspace.peek();
        if(enet!=null){
            if(session.enetRevision!=enet.connectionRevision){
                session.enetRevision=enet.connectionRevision;session.inventoryConfirmed=false;session.inventory=Map.of();session.wiredOverview=HuOverview.empty();
                session.wiredOverviewGeneration=-1;session.bluetoothOverview=HuOverview.empty();session.refreshBluetoothOverview=true;
            }
            if(enet.managerBundle!=null&&enet.selectedArchive!=null){session.storeBundle=enet.managerBundle;session.storeArchive=enet.selectedArchive;session.storeVersion=enet.localArchive?"local-"+enet.managerBundle.digest().substring(0,12):enet.selectedKitName;session.selectionError="";}
        }
        screen.setCatalogNote(session.catalogNote);
        StoreOperationJournal installJournal=new StoreOperationJournal(getApplicationContext());
        StoreOperationState operation=installJournal.read();
        screen.setOperationReviewRequired(operation.blocksInstall(),operation.target.startsWith("BT:"));
        screen.setManualStartAllowed(operation.allowsManualStart());
        boolean connected=session.bluetooth!=null&&session.bluetooth.isConnected();
        screen.setConnection(connected?"Bluetooth connected":"Bluetooth disconnected",connected,!session.inventoryConfirmed);
        screen.setAgentState(session.lease!=null&&!session.lease.expired(),session.lease==null?"":leaseExpiry(session.lease));
        screen.showInventory(session.inventoryConfirmed?session.inventory:null,session.inventoryConfirmed&&connected);
        screen.setInstalledAgent(session.lease!=null&&session.lease.persistent(),session.agentState);
        if(session.catalogBusy)screen.setCatalogLoading();
        else if(session.catalogLoaded)screen.showCatalog(session.releases,session.inventoryConfirmed?session.inventory:null,session.inventoryConfirmed&&connected);
        if(session.catalogFailed)screen.showCatalogError();
        if(session.storeBundle!=null)screen.setStoreKit((session.storeVersion.startsWith("local-")?"Local ZIP selected":session.storeVersion)+"\nChange the package in store setup");
        if(session.nbtpkg!=null)screen.setNbtpkg(session.nbtpkg.summary(),!session.nbtpkg.manifest.laterFormat);
        else screen.setNbtpkg(null,false);
        boolean wired=EnetWorkspace.connected();screen.setEnetStatus(wired,wired?"ENET connected ? "+EnetWorkspace.peek().ssh.verifiedEndpoint():"ENET not connected");
        if(wired&&enet!=null){
            String target=enet.ssh.verifiedEndpoint()+"|"+enet.ssh.verifiedFingerprint();
            if(!target.equals(enet.lifecycleTarget)){enet.lifecycleTarget=target;enet.removalReadiness="";}
        }
        StoreActionSummary lastLifecycle=new StoreLifecycleJournal(this).latest(enet==null?"":enet.lifecycleTarget);
        screen.setStoreOperation(StoreActionSummary.latest(installJournal.summary(operation),lastLifecycle));
        screen.setRemovalReadiness(wired&&enet!=null?enet.removalReadiness:"");
        ColdStartCheck check=new ColdStartCheck(this);
        boolean saved=check.baseline()!=null;
        String coldStart=check.result();
        if(coldStart.isEmpty())coldStart=saved?
                "Current boot saved. Unplug ENET and let the car fully shut down. Check again after restarting.":
                "Remember the current HU boot while connected to it.";
        screen.setColdStartCheck(saved,coldStart);
        renderLinkDetails(wired,connected);
        HuOverview overview=connected?session.bluetoothOverview:wired?session.wiredOverview:HuOverview.empty();
        screen.setHuOverview(HuOverview.storeVersion(overview.storeKit(),session.bundledDigest,session.bundledVersion),session.bundledVersion,overview);
        renderAutostartState();
        if(!session.selectionError.isEmpty())screen.showMessage(session.selectionError);
        for(Map.Entry<String,String> d:session.downloads.entrySet())screen.setDownloaded(d.getKey(),d.getValue());
    }
    @Override public Object onRetainNonConfigurationInstance(){session.navigation=screen.saveNavigation();return session;}
    private void postCurrent(java.util.function.Consumer<CompanionActivity> action){main.post(()->{CompanionActivity current=session.owner.get();if(current!=null&&!current.isDestroyed()&&!current.isFinishing())action.accept(current);});}
    private void closeBluetooth() {
        BluetoothCompanion old=session.bluetooth; session.bluetooth=null; session.status=null;
        session.bluetoothOverview=HuOverview.empty();
        if(old!=null)old.close();
    }

    private void markDisconnected(String message) {
        closeBluetooth(); session.inventoryConfirmed=false; session.inventory=Map.of();
        postCurrent(current->{current.renderSession();if(message!=null&&!message.isEmpty())current.screen.showMessage(message);});
    }

    @Override protected void onResume() {
        super.onResume();
        if(session.bluetoothPairingProblem&&pairingReady()){
            session.bluetoothPairingProblem=false;session.bluetoothNeedsAttention=false;session.bluetoothPhase=null;session.bluetoothStage="";
        }
        invalidateAutostartState();
        renderSession();main.removeCallbacks(freshnessTick);main.post(freshnessTick);
    }

    @Override protected void onPause() {
        main.removeCallbacks(freshnessTick); super.onPause();
    }

    private void checkConnectionFreshness() {
        main.removeCallbacks(freshnessTick);main.postDelayed(freshnessTick,5000);
        boolean wired=EnetWorkspace.connected();WorkbenchSession enet=EnetWorkspace.peek();screen.setEnetStatus(wired,wired&&enet!=null?"ENET connected ? "+enet.ssh.verifiedEndpoint():"ENET not connected");
        renderLinkDetails(wired,session.bluetooth!=null&&session.bluetooth.isConnected());
        renderAutostartState();
        if(wired && enet!=null && !enet.busy && !session.taskBusy){
            if(session.checkedLifecycleGeneration!=enet.ssh.generation()){
                session.checkedLifecycleGeneration=enet.ssh.generation();
                enet.removalReadiness="";
                if(hu().checkLifecycleOnReconnect())return;
            }
            if(session.storeBundle!=null){
            if(session.checkedSshGeneration!=enet.ssh.generation()){
                session.checkedSshGeneration=enet.ssh.generation();
                session.overviewRevision=-1;
                if(hu().reviewOnReconnect(session.storeBundle))return;
            }
            }
            if(session.overviewRevision!=enet.connectionRevision){requestWiredOverview(enet);return;}
        }
        if(session.lease!=null&&session.lease.expired()){
            BluetoothCompanion.stopListening();
            session.lease=null;prefs().edit().remove("lease_session").remove("lease_pin").remove("lease_expiry").apply();
            markDisconnected("Bluetooth session expired. Use Install / connect agent over ENET to connect again.");renderSession();return;
        }
        BluetoothCompanion connection=session.bluetooth;
        if(connection==null||!connection.isConnected()){
            if(connection!=null){closeBluetooth();session.inventoryConfirmed=false;session.inventory=Map.of();postCurrent(CompanionActivity::renderSession);}
            ensureListening();
            return;
        }
        if(!session.taskBusy&&(enet==null||!enet.busy)&&session.refreshBluetoothOverview){
            requestBluetoothOverview(connection);
            return;
        }
        if(!session.taskBusy)worker.execute(()->{if(session.taskBusy||connection!=session.bluetooth)return;try{session.status=connection.call(()->connection.client().status(),15000);}catch(Exception failure){markBluetoothFailure("Bluetooth dropped. Waiting for the car to connect again.");postCurrent(CompanionActivity::ensureListening);}});
    }

    private void renderLinkDetails(boolean wired,boolean bluetooth){
        boolean ethernet=wired;
        android.net.ConnectivityManager manager=getSystemService(android.net.ConnectivityManager.class);
        if(!ethernet && manager!=null){
            for(android.net.Network network:manager.getAllNetworks()){
                android.net.NetworkCapabilities capabilities=manager.getNetworkCapabilities(network);
                if(capabilities!=null&&capabilities.hasTransport(android.net.NetworkCapabilities.TRANSPORT_ETHERNET)){
                    ethernet=true;break;
                }
            }
        }
        screen.setLinkDetails(ethernet?"ENET: detected":"ENET: not detected",
                wired?"SSH: connected":"SSH: not connected",
                bluetooth?"Bluetooth: authenticated":session.listening.get()?"Bluetooth: connecting":"Bluetooth: disconnected");
        String progress=session.bluetoothStage,action="Check Bluetooth connection";
        if(!bluetooth){
            if(session.lease==null||session.lease.expired()){
                progress="Install the Bluetooth agent over ENET to enroll this phone.";
                action=wired?"Open Manage HU":"Connect over ENET";
            }else if(!BluetoothCompanion.permitted(this)){
                progress="Allow Nearby devices to check Bluetooth.";
                action="Allow Nearby devices";
            }else if(session.bluetoothPairingProblem){
                action="Open Bluetooth settings";
            }else if(session.selectedAddress==null&&prefs().getBoolean("lease_readiness",false)){
                progress="Choose the paired head unit to connect.";action="Choose paired HU";
            }else if(session.bluetoothPhase==BluetoothCompanion.Stage.NO_REPLY||session.bluetoothNeedsAttention){
                action="Retry Bluetooth";
            }else if(progress.isEmpty())progress="Check Bluetooth for the saved head unit.";
        }
        screen.setBluetoothProgress(progress);
        screen.setBluetoothAction(action);
    }

    private void showWiredOverview(HuOverview info){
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
        screen.setAutostartState(EnetWorkspace.connected()?wired:wireless,bluetooth?wireless:wired);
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
    @Override protected void onSaveInstanceState(Bundle state){super.onSaveInstanceState(state);if(screen!=null)state.putInt("store_tab",screen.selectedTab());state.putBundle("navigation",screen.saveNavigation());if(session.storeArchive!=null){state.putString("store_archive_path",session.storeArchive.getAbsolutePath());state.putBoolean("local_store",session.storeVersion!=null&&session.storeVersion.startsWith("local-"));}}
    @Override public void onBackPressed(){if(screen!=null&&screen.handleBack())return;if(session.taskBusy){screen.showMessage("An operation is running. Keep the app open until it finishes.");return;}super.onBackPressed();}

    private static final class PendingReceipt {
        final CompanionClient.Offer offer; final String phase,reply,updated,query,leaseSession;
        PendingReceipt(CompanionClient.Offer offer,String phase,String reply,String updated,String query,String leaseSession) { this.offer=offer;this.phase=phase;this.reply=reply;this.updated=updated;this.query=query;this.leaseSession=leaseSession; }
        static PendingReceipt read(SharedPreferences p) {
            String operation=p.getString("receipt_operation",null); if(operation==null)return null;
            try {
                CompanionClient.Offer offer=new CompanionClient.Offer(operation,p.getString("receipt_digest",""),p.getInt("receipt_size",0),
                        p.getString("receipt_kind",""),p.getString("receipt_app",""),p.getString("receipt_version",""));
                return new PendingReceipt(offer,p.getString("receipt_phase","UNKNOWN"),p.getString("receipt_reply",""),p.getString("receipt_updated",""),p.getString("receipt_query",""),p.getString("receipt_session",""));
            } catch(Exception e) { return new PendingReceipt(null,"CORRUPT","","","",""); }
        }
        PendingReceipt withQuery(String response,String at) {
            String next=CompanionReceiptState.afterQuery(phase,response);
            return new PendingReceipt(offer,next,response==null?"":response,at,response==null?"":response,leaseSession);
        }
        boolean save(SharedPreferences prefs) {
            if(offer==null)return false;
            return prefs.edit().putString("receipt_operation",offer.operation()).putString("receipt_digest",offer.digest()).putInt("receipt_size",offer.size())
                    .putString("receipt_kind",offer.kind()).putString("receipt_app",offer.app()).putString("receipt_version",offer.version())
                    .putString("receipt_phase",phase).putString("receipt_reply",reply).putString("receipt_updated",updated).putString("receipt_query",query).putString("receipt_session",leaseSession).commit();
        }
    }
}
