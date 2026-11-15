package dev.nbt.workbench;

import android.app.*;
import android.content.Intent;
import java.io.File;
import java.io.InputStream;
import java.io.IOException;
import android.os.Bundle;
import android.net.*;
import android.text.InputType;
import android.view.WindowManager;
import android.widget.*;
import java.util.concurrent.*;

public final class MainActivity extends Activity {
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final SshClient ssh = new SshClient();
    private WorkbenchUi ui;
    private boolean unlocking;
    private EditText host, port, user, password, pin, gateway;
    private volatile UnlockSession activeUnlock;
    private volatile int unlockGeneration;
    private CheckBox legacy;
    private boolean busy;
    private static final int PICK_MANAGER = 101, SAVE_HU_REPORT = 102, SAVE_SESSION_LOG = 103, SAVE_ENET = 104, SAVE_STORE_PLAN = 105, SAVE_STORE_CHECK = 106, SAVE_FIRMWARE_REVIEW = 107, SAVE_RECOVERY_REPORT = 108, SAVE_STARTUP_REVIEW = 109, SAVE_PLUGIN_ARCHIVE = 110;
    private byte[] lastRecoveryReport,pendingRecoveryReport;
    private long pendingFirmwareGeneration=-1,pendingStartupGeneration=-1,pendingPluginsGeneration=-1;
    private byte[] lastStoreCheck,pendingStoreCheck;
    private HuDiagnosticReport lastHuReport;
    private byte[] pendingReportExport,pendingLogExport,lastStorePlan,pendingStorePlan;
    private SessionLog sessionLog;
    private String selectedKitName="Bundled store";
    private ManagerBundle.ImportedBundle managerBundle;
    private ManagerSetup.Plan managerPlan;
    private SshTrustStore hostTrust;
    private volatile Network sshNetwork;
    private ConnectivityManager.NetworkCallback networkWatcher;
    private boolean activationConfirmed;
    private String appVersion="unknown";
    private EnetEvidence enetEvidence;
    private byte[] pendingEnetExport;
    private final android.os.Handler liveHandler=new android.os.Handler(android.os.Looper.getMainLooper());
    private final Runnable liveTick=this::checkEthernetLive;
    private boolean foreground,liveChecking;
    private long liveEpoch;
    private EthernetProbe liveProbe;
    private String liveText="No Ethernet check has completed yet.\n";
    private String lastLiveLog="";
    private String liveEthernetLabel="Not checked";
    public void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE);
        String version="unknown";
        try{version=getPackageManager().getPackageInfo(getPackageName(),0).versionName;}catch(Exception ignored){}
        appVersion=version;
        sessionLog=SessionLog.open(getFilesDir(),version);
        enetEvidence=new EnetEvidence(getFilesDir(),version);
        sessionLog.hideSecret(ConnectionDefaults.credentials(false,"","").password());
        ui = new WorkbenchUi(this);
        ui.observeActions(label->sessionLog.record("ACTION",label,""));
        ssh.observeCommands((label,result)->sessionLog.record("SSH",label,"Exit: "+result.exitCode()+"\nSTDOUT:\n"+result.output()+"\nSTDERR:\n"+result.stderr()));
        ui.saveSessionLog.setOnClickListener(v->saveSessionLog());
        ui.collectHuNetwork.setOnClickListener(v->collectHuNetwork());
        ui.saveEnetReport.setOnClickListener(v->saveEnetReport());
        ui.enetReport(enetEvidence.ready(),"Save live Ethernet status and optional HU network details in one ENET report.");
        hostTrust=new SshTrustStore(this);
        host=ui.host; port=ui.port; user=ui.user; password=ui.password; pin=ui.pin; gateway=ui.gateway; legacy=ui.legacy;
        ui.proxyHost.setText(getPreferences(MODE_PRIVATE).getString("relay_proxy_host",""));
        ui.proxyPort.setText(getPreferences(MODE_PRIVATE).getString("relay_proxy_port",""));
        getPreferences(MODE_PRIVATE).edit().remove("wifi_mode").apply();
        ui.tetherSettings.setOnClickListener(v->openTetherSettings());
        ui.connect.setOnClickListener(v -> startSimpleConnect());
        ui.forgetHost.setOnClickListener(v -> forgetSavedHost());
        ui.detect.setOnClickListener(v -> requestLiveCheck());
        ui.collectReport.setOnClickListener(v->collectHuReport());
        ui.exportReport.setOnClickListener(v->saveHuReport());
        ui.collectStorePlan.setOnClickListener(v->collectStorePlan());
        ui.compareHmi.setOnClickListener(v->compareHmi());
        ui.findLauncher.setOnClickListener(v->findLauncher());
        ui.removeStore.setOnClickListener(v->confirmRemoveStore());
        ui.deleteAside.setOnClickListener(v->listAsideCopies());
        ui.exportStorePlan.setOnClickListener(v->saveStorePlan());
        ui.checkStore.setOnClickListener(v->checkStore());
        ui.saveStoreCheck.setOnClickListener(v->saveStoreCheck());
        ui.exportFirmware.setOnClickListener(v->exportFirmwareReview());
        ui.exportStartup.setOnClickListener(v->exportStartupReview());
        ui.exportPlugins.setOnClickListener(v->exportPlugins());
        ui.armStore.setOnClickListener(v->allowOneStart());
        ui.checkStartPermission.setOnClickListener(v->checkLoad(true));
        ui.loadStore.setOnClickListener(v->checkLoad());
        ui.startRegisteredStore.setOnClickListener(v->startRegisteredStore());
        ui.checkRecovery.setOnClickListener(v->checkRecovery());
        ui.saveRecoveryReport.setOnClickListener(v->saveRecoveryReport());
        restoreStoreCheck();
        restoreRecoveryReport();
        ui.inventory.setOnClickListener(v -> diagnostic(Commands.INVENTORY));
        ui.logs.setOnClickListener(v -> diagnostic(Commands.LOGS));
        ui.status.setOnClickListener(v -> diagnostic(Commands.STATUS));
        ui.disconnect.setOnClickListener(v -> { cancelUnlock(); ssh.close();sshNetwork=null; refresh(); show("Disconnected. Commands already sent to the vehicle cannot be undone."); });
        ui.enable.setOnClickListener(v -> prepareUnlock());
        ui.findExistingSsh.setOnClickListener(v->findSshForConnect());
        ui.cancel.setOnClickListener(v -> { cancelUnlock(); show("Cancellation requested. Vehicle state may have changed; no automatic retry."); });
        ui.pickManager.setOnClickListener(v -> {
            if(busy)return;
            Intent picker=new Intent(Intent.ACTION_OPEN_DOCUMENT);picker.addCategory(Intent.CATEGORY_OPENABLE);picker.setType("application/zip");
            try{startActivityForResult(picker,PICK_MANAGER);}catch(android.content.ActivityNotFoundException e){show("No document picker available");}
        });
        ui.useBundled.setOnClickListener(v -> loadBundledStore());
        ui.stageManager.setOnClickListener(v -> prepareManagerInstall());
        ui.installPlugin.setOnClickListener(v -> confirmPluginInstall());
        String receipt=getPreferences(MODE_PRIVATE).getString("manager_setup_receipt","");
        if(!receipt.isEmpty())show("Previous initial setup operation:\n"+receipt+"\nNo automatic retry. Read the operation result before changing or restarting the HU.");
        String pluginReceipt=getPreferences(MODE_PRIVATE).getString("plugin_setup_receipt","");
        if(!pluginReceipt.isEmpty())sessionLog.record("INSTALLATION","Previous plugin file operation",pluginReceipt);
        if(pluginReceipt.startsWith("UNCONFIRMED"))show("Previous plugin file operation is unconfirmed:\n"+pluginReceipt+"\nInspect its staging journal and target before retrying. Nothing was retried automatically.");
        watchConnectionNetwork();
        loadBundledStore();
    }
    private void startSimpleConnect(){
        if(busy || ssh.isConnected())return;
        if(host.getText().toString().trim().isEmpty()){if(activationConfirmed)findSshForConnect();else prepareUnlock();return;}
        if(!validHost(host) || !validPort())return;
        String manual=pin.getText().toString().trim();
        try{if(!manual.isEmpty())Commands.pin(manual);}catch(Exception e){pin.setError(e.getMessage());return;}
        ConnectionDefaults.Credentials credentials;
        try{credentials=ConnectionDefaults.credentials(ui.customCredentials.isChecked(),user.getText().toString().trim(),password.getText().toString());}
        catch(IllegalArgumentException e){show(e.getMessage());return;}
        sessionLog.hideSecret(credentials.password());
        password.setText("");
        connectSsh(host.getText().toString().trim(),Integer.parseInt(port.getText().toString().trim()),credentials,manual,legacy.isChecked(),unlockGeneration,null);
    }
    private void findSshForConnect(){
        int generation=unlockGeneration;
        java.util.List<String> found=new java.util.ArrayList<>();
        run(()->{
            Network network=ethernet();
            LinkProperties links=((ConnectivityManager)getSystemService(CONNECTIVITY_SERVICE)).getLinkProperties(network);
            found.addAll(AutoDiscovery.sshHosts(network,links));
            if(generation!=unlockGeneration || !network.equals(ethernet()))throw new IOException("Connection search cancelled or network changed");
            return found.isEmpty()?"No SSH reply over ENET. Use Find car & enable SSH if activation is needed. No login or activation was attempted.":"SSH found. Preparing automatic sign-in...";
        },()->{
            if(generation!=unlockGeneration)return;
            if(found.size()==1)connectDiscoveredHost(found.get(0));
            else if(found.size()>1)new AlertDialog.Builder(this).setTitle("Choose your HU SSH address")
                .setItems(found.toArray(new String[0]),(d,i)->{if(generation==unlockGeneration)connectDiscoveredHost(found.get(i));})
                .setNegativeButton("Cancel",(cancelDialog,cancelWhich)->sessionLog.record("ACTION","Dialog cancelled","")).show();
        });
    }
    private void connectDiscoveredHost(String address){
        String explicitPin=pin.getText().toString();
        setDiscoveredHost(address);pin.setText(explicitPin);startSimpleConnect();
    }
    private void connectSsh(String address,int sshPort,ConnectionDefaults.Credentials credentials,String manual,boolean compatibility,int generation,Network requiredNetwork){
        if(busy || generation!=unlockGeneration)return;
        SshClient.HostKeyRequired[] challenge={null};Network[] attempted={null};
        String endpoint=address+":"+sshPort;
        run(()->{
            Network selected=ethernet();
            if(requiredNetwork!=null && !selected.equals(requiredNetwork))throw new IOException("Network changed while confirming the SSH key. Connect again.");
            if(generation!=unlockGeneration)throw new IOException("Connection cancelled");
            SshHostTrust trust=SshHostTrust.from(endpoint,manual,hostTrust.snapshot());
            sessionLog.record("CONNECTION","SSH attempt",endpoint+" over ENET; compatibility="+compatibility+"; credentials omitted");
            attempted[0]=selected;sshNetwork=selected;
            try{
                ssh.connect((ConnectivityManager)getSystemService(CONNECTIVITY_SERVICE),selected,address,sshPort,credentials.username(),credentials.password(),trust,compatibility);
                if(generation!=unlockGeneration || !selected.equals(ethernet()))throw new IOException("Connection network changed; no automatic reconnect");
                hostTrust.remember(endpoint,ssh.verifiedFingerprint());
                return "Connected over ENET. SSH key checked. Continue to Version or Install.";
            }catch(SshClient.HostKeyRequired e){challenge[0]=e;sshNetwork=null;return "New HU SSH key. Confirm it once to continue; no password was sent.";}
            catch(Exception e){ssh.close();sshNetwork=null;throw e;}
        },()->{
            if(generation!=unlockGeneration)return;
            if(challenge[0]!=null){
                long expires=android.os.SystemClock.elapsedRealtime()+60_000;
                new AlertDialog.Builder(this).setTitle("Trust this HU SSH key?")
                    .setMessage("Address: "+endpoint+"\nKey: "+challenge[0].fingerprint+"\n\nThis is a first-use trust decision, not independent vehicle identification. Continue only on your car's connection and verify the key separately if uncertain. The app remembers this public key and rejects later changes. Passwords are not saved.")
                    .setNegativeButton("Cancel",(cancelDialog,cancelWhich)->sessionLog.record("ACTION","Dialog cancelled","")).setPositiveButton("Remember and connect",(d,w)->{
                        if(android.os.SystemClock.elapsedRealtime()>expires || generation!=unlockGeneration){show("Key confirmation expired or connection changed. Connect again.");return;}
                        sessionLog.record("TRUST","New key accepted",endpoint+" "+challenge[0].fingerprint);
                        try{hostTrust.remember(endpoint,challenge[0].fingerprint);}
                        catch(Exception e){show(e.getMessage());return;}
                        connectSsh(address,sshPort,credentials,manual,compatibility,generation,attempted[0]);
                    }).show();
            }else if(ssh.isConnected()){ui.offerVersion();}
        });
    }
    private void forgetSavedHost(){
        if(busy || ssh.isConnected() || !validHost(host) || !validPort())return;
        String endpoint=host.getText().toString().trim()+":"+Integer.parseInt(port.getText().toString().trim());
        new AlertDialog.Builder(this).setTitle("Forget saved SSH key?")
            .setMessage(endpoint+"\nUse this only after investigating a key change. The next unknown key will require first-use confirmation again.")
            .setNegativeButton("Cancel",(cancelDialog,cancelWhich)->sessionLog.record("ACTION","Dialog cancelled","")).setPositiveButton("Forget key",(d,w)->{
                try{hostTrust.forget(endpoint);pin.setText("");show("Saved key forgotten for "+endpoint+". Other saved addresses are unchanged.");}
                catch(Exception e){show(e.getMessage());}
            }).show();
    }
    private void collectHuReport(){
        if(busy || !ssh.isConnected()){show("Connect SSH before collecting a report. No installation is required.");return;}
        lastHuReport=null;ui.report(false,"Collecting read-only HU diagnostics...");ui.select(4);
        run(()->{
            try{
                String version=getPackageManager().getPackageInfo(getPackageName(),0).versionName;
                HuDiagnosticReport report=HuReportCollector.collect(ssh,version,message->runOnUiThread(()->{if(!isDestroyed())show(message);}));
                lastHuReport=report;
                runOnUiThread(()->{if(!isDestroyed())ui.report(true,report.summary());});
                return report.summary()+"\n\nChoose Save report JSON to select a destination on your phone. No installation, activation, mount or file-write commands were sent to the HU. The report is not approval to start the store.";
            }catch(Exception e){
                runOnUiThread(()->{if(!isDestroyed())ui.report(false,"Report collection did not finish. No new report is available. Check SSH and try collection again.");});
                throw e;
            }
        });
    }
    private void confirmPluginInstall() {
        if(busy || managerBundle==null)return;
        if(!ssh.isEthernetConnection()){show("Plugin files require a verified ENET connection.");return;}
        ManagerBundle.ImportedBundle selected=managerBundle;
        new AlertDialog.Builder(this).setTitle("Copy the five plugin files?")
            .setMessage("This transfers and verifies five files, then publishes Plugins/NpmManager next to NbtAad. Android Auto stays in place. An existing NpmManager directory is refused.\n\nHMI is not restarted. Autostart stays off. The store still needs Allow one start, then Start store once within 60 seconds.")
            .setNegativeButton("Cancel",(d,w)->sessionLog.record("ACTION","Plugin install cancelled",""))
            .setPositiveButton("Install plugin files",(d,w)->{
                String operation=ManagerSetup.newOperation();
                ui.select(4);
                run(() -> {
                    String receipt="operation="+operation+"\npath=/fs/sda0/opt/nbtpm-plugin-"+operation+"\ndigest="+selected.digest();
                    if(!getPreferences(MODE_PRIVATE).edit().putString("plugin_setup_receipt","UNCONFIRMED\n"+receipt).commit())throw new IOException("Cannot save plugin operation receipt; nothing sent");
                    String template;
                    try(InputStream asset=getAssets().open("plugin-install.sh")){java.io.ByteArrayOutputStream bytes=new java.io.ByteArrayOutputStream();byte[] buffer=new byte[4096];int n;while((n=asset.read(buffer))!=-1){if(bytes.size()+n>120000)throw new IOException("Plugin installer asset exceeds limit");bytes.write(buffer,0,n);}template=new String(bytes.toByteArray(),java.nio.charset.StandardCharsets.US_ASCII);}
                    String destination=ManagerSetup.installPlugin(ssh,selected,operation,template,message->runOnUiThread(()->{if(!isDestroyed())show(message);}));
                    boolean saved=getPreferences(MODE_PRIVATE).edit().putString("plugin_setup_receipt","PLUGIN_FILES_INSTALLED_STARTUP_BLOCKED\n"+receipt).commit();
                    runOnUiThread(()->{if(!isDestroyed()){ui.storeCheck(lastStoreCheck!=null,"Files installed. After the next normal HMI start, connect SSH and tap Check store. Any saved report predates this installation.");ui.select(3);}});
                    return "Plugin files installed and verified\n"+destination+"\nOperation: "+operation+"\nRead-only remount acknowledged. Android Auto was not modified. HMI was not restarted.\nAutostart stays off.\nNext: Allow one start, then Start store once within 60 seconds."+(saved?"":"\nPhone completion receipt could not be saved; retain the operation ID.");
                });
            }).show();
    }
    private void confirmRemoveStore(){
        if(busy || !ssh.isConnected()){show("Connect SSH over ENET before removing the store.");return;}
        if(!ssh.isEthernetConnection()){show("Removing the store requires ENET.");return;}
        new AlertDialog.Builder(this).setTitle("Remove diagnostics from the head unit?")
            .setMessage("This moves /opt/nbtpm and any NpmManager plugin directory aside under /fs/sda0/opt/nbtpm-removed-.... Android Auto stays installed. The volume is made writable for the move, then returned read-only. The iDrive menu is not restarted.")
            .setNegativeButton("Cancel",(d,w)->sessionLog.record("ACTION","Remove diagnostics cancelled",""))
            .setPositiveButton("Remove diagnostics",(d,w)->{
                ui.select(4);
                run(()->ManagerSetup.remove(ssh));
            }).show();
    }
    private void allowOneStart(){
        if(busy || !ssh.isConnected()){show("Connect SSH over ENET before allowing one start.");return;}
        if(!ssh.isEthernetConnection()){show("Allowing one start requires ENET.");return;}
        new AlertDialog.Builder(this).setTitle("Allow one store start?")
            .setMessage("This writes a private 60-second arm with the installed nbtpm-boot-guard. It does not start HMI or change autostart.\n\nThen press Start store once before the minute ends. A second arm is not written over an existing one.")
            .setNegativeButton("Cancel",(d,w)->sessionLog.record("ACTION","Allow one start cancelled",""))
            .setPositiveButton("Allow one start",(d,w)->run(()->ManagerSetup.allowOneStart(ssh))).show();
    }
    private void listAsideCopies(){
        if(busy || !ssh.isConnected()){show("Connect SSH over ENET before deleting aside copies.");return;}
        if(!ssh.isEthernetConnection()){show("Deleting aside copies requires ENET.");return;}
        java.util.List<String> found=new java.util.ArrayList<>();
        run(()->{
            found.addAll(ManagerSetup.listRemoved(ssh));
            return found.isEmpty()?"No aside copies in /fs/sda0/opt. The installed store was not checked or changed.":found.size()+" aside "+(found.size()==1?"copy":"copies")+" found. Confirm before deleting.";
        },()->{if(!isDestroyed() && !found.isEmpty())confirmDeleteAside(java.util.List.copyOf(found));});
    }
    private void confirmDeleteAside(java.util.List<String> names){
        if(names.isEmpty())return;
        if(!ssh.isEthernetConnection()){show("ENET SSH changed. Nothing was deleted.");return;}
        StringBuilder body=new StringBuilder();
        body.append("Delete ").append(names.size()).append(names.size()==1?" aside copy":" aside copies").append("?\n\n");
        for(String name:names)body.append(name).append('\n');
        body.append("\nThis frees their space on /fs/sda0 and cannot be undone. The installed store, /opt/nbtpm and Android Auto stay.");
        new AlertDialog.Builder(this).setTitle("Delete aside copies?")
            .setMessage(body.toString())
            .setNegativeButton("Cancel",(d,w)->sessionLog.record("ACTION","Delete aside copies cancelled",names.size()+" left in place"))
            .setPositiveButton("Delete copies",(d,w)->{
                java.util.List<String> frozen=java.util.List.copyOf(names);
                ui.select(4);
                run(()->ManagerSetup.deleteRemoved(ssh,frozen));
            }).show();
    }
    private android.util.AtomicFile storeCheckFile(){return new android.util.AtomicFile(new File(getFilesDir(),"store-check.txt"));}
    private void restoreStoreCheck(){
        try(InputStream input=storeCheckFile().openRead()){
            java.io.ByteArrayOutputStream bytes=new java.io.ByteArrayOutputStream();byte[] buffer=new byte[4096];int count;
            while((count=input.read(buffer))!=-1){if(bytes.size()+count>256*1024)throw new IOException("Saved check exceeds limit");bytes.write(buffer,0,count);}
            lastStoreCheck=bytes.toByteArray();
            if(lastStoreCheck.length>0)ui.storeCheck(true,"A check report from an earlier session is saved on this phone. Run Check store for the current HU and selected kit, or save the previous snapshot below.");
        }catch(IOException ignored){lastStoreCheck=null;}
    }
    private void checkStore(){
        if(busy || !ssh.isConnected() || managerBundle==null){show("Connect SSH and select a store kit before checking the installed store.");return;}
        ManagerBundle.ImportedBundle selected=managerBundle;
        ui.storeCheck(false,"Checking the installed store without changes to the HU...");
        run(()->{
            try{
                StoreVerification.Result result=StoreVerification.collect(ssh,selected,appVersion,message->runOnUiThread(()->{if(!isDestroyed()){ui.storeCheck(false,message);show(message);}}),true);
                return retainStoreCheck(result);
            }catch(Exception failure){
                runOnUiThread(()->{if(!isDestroyed())ui.storeCheck(lastStoreCheck!=null,"Check did not finish. Check SSH and retry. Any previously saved report is an older snapshot; Save session log in Activity for the new error.");});
                throw failure;
            }
        });
    }
    private String retainStoreCheck(StoreVerification.Result result)throws IOException {
        byte[] report=sessionLog.redact(result.report()).getBytes(java.nio.charset.StandardCharsets.UTF_8);
        if(report.length>256*1024)throw new IOException("Store check report exceeds limit");
        lastStoreCheck=report;
        android.util.AtomicFile file=storeCheckFile();java.io.FileOutputStream destination=null;boolean persisted=false;
        try{destination=file.startWrite();destination.write(report);file.finishWrite(destination);persisted=true;}
        catch(IOException failed){file.failWrite(destination);sessionLog.record("STORE CHECK","Private report save failed",failed.getClass().getSimpleName());}
        String summary=result.summary()+"\n\nSnapshot only; check again after reconnecting or making changes."+
                (persisted?"\nReport saved privately on this phone. Use Save check report to export it.":"\nPrivate save failed. Use Save check report now to retain the report.");
        runOnUiThread(()->{if(!isDestroyed())ui.storeCheck(true,summary);});return summary;
    }
    private android.util.AtomicFile recoveryReportFile(){return new android.util.AtomicFile(new File(getFilesDir(),"recovery-check.txt"));}
    private void restoreRecoveryReport(){
        try(InputStream input=recoveryReportFile().openRead();java.io.ByteArrayOutputStream bytes=new java.io.ByteArrayOutputStream()){
            byte[] buffer=new byte[4096];int count;while((count=input.read(buffer))!=-1){if(count>128*1024-bytes.size())throw new IOException("Recovery report exceeds limit");bytes.write(buffer,0,count);}
            if(bytes.size()>0){lastRecoveryReport=bytes.toByteArray();ui.recoveryReport(true,"An older recovery diagnostic snapshot is saved on this phone. Check again for the current HU, or export the previous report.");}
        }catch(IOException ignored){lastRecoveryReport=null;}
    }
    private void checkRecovery(){
        if(busy || !ssh.isEthernetConnection()){show("Connect SSH over ENET before checking recovery diagnostics.");return;}
        ui.recoveryReport(false,"Checking the APK-pinned diagnostic executable...");
        run(()->{
            RecoveryProbe.Result result;
            try{
                RecoveryProbeBinary.Verified binary=RecoveryProbeBinary.load(getAssets().open("recovery/probe.bin"),getAssets().open("recovery/metadata.properties"));
                result=RecoveryProbe.collect(ssh,binary,ManagerSetup.newOperation(),appVersion,message->runOnUiThread(()->{if(!isDestroyed()){ui.recoveryReport(false,message);show(message);}}));
            }catch(Exception failure){
                sessionLog.record("RECOVERY CHECK","Diagnostic did not complete",failure.getClass().getSimpleName()+": "+failure.getMessage());
                result=new RecoveryProbe.Result("Recovery diagnostics did not complete. See the saved report and session log. Nothing was armed or restarted.",
                        "NBT recovery diagnostics\nApp: "+appVersion+"\nCollected UTC: "+java.time.Instant.now()+"\nRecovery verified: false\nError: "+failure.getClass().getSimpleName()+": "+failure.getMessage());
            }
            byte[] report=sessionLog.redact(result.report()).getBytes(java.nio.charset.StandardCharsets.UTF_8);
            if(report.length>128*1024)throw new IOException("Recovery report exceeds export limit");
            lastRecoveryReport=report;
            android.util.AtomicFile file=recoveryReportFile();java.io.FileOutputStream destination=null;boolean saved=false;
            try{destination=file.startWrite();destination.write(report);file.finishWrite(destination);saved=true;}
            catch(IOException failure){file.failWrite(destination);sessionLog.record("RECOVERY CHECK","Private phone save failed",failure.getClass().getSimpleName());}
            String summary=result.summary()+"\nSnapshot: "+java.time.Instant.now()+
                    (saved?"\nReport saved privately; use Save recovery report to export.":"\nPrivate save failed; export the report now to retain it.");
            runOnUiThread(()->{if(!isDestroyed())ui.recoveryReport(true,summary);});
            return summary;
        });
    }
    private void saveRecoveryReport(){
        if(busy || lastRecoveryReport==null)return;
        pendingRecoveryReport=lastRecoveryReport.clone();
        String stamp=java.time.format.DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss").withZone(java.time.ZoneOffset.UTC).format(java.time.Instant.now());
        Intent picker=new Intent(Intent.ACTION_CREATE_DOCUMENT);picker.addCategory(Intent.CATEGORY_OPENABLE);picker.setType("text/plain");picker.putExtra(Intent.EXTRA_TITLE,"nbt-recovery-check-"+stamp+".txt");
        try{startActivityForResult(picker,SAVE_RECOVERY_REPORT);}catch(android.content.ActivityNotFoundException e){pendingRecoveryReport=null;show("No document picker available to save the recovery report");}
    }
    private void startRegisteredStore(){
        if(busy || !ssh.isEthernetConnection()){show("Connect SSH over ENET before starting the store.");return;}
        new android.app.AlertDialog.Builder(this).setTitle("Start registered store once?")
            .setMessage("This is an experimental native startup trial for the reviewed NpmManager build only. The app retires the matching expired permission, requests a stock unload, then allows one load only after HMI confirms removal. Unload can run cleanup callbacks. Successful replies do not establish UI health or recovery. Autostart stays off. An interrupted or failed attempt is retained and will not be retried automatically. Keep the car parked and power stable.")
            .setNegativeButton("Cancel",(d,w)->sessionLog.record("ACTION","Registered-store start cancelled",""))
            .setPositiveButton("Start once",(d,w)->{
                ui.select(4);run(()->{
                    TransportProbeBinary.Verified binary=TransportProbeBinary.load(getAssets().open("manual/registered.bin"),getAssets().open("manual/registered.properties"));
                    java.util.function.Consumer<String> progress=message->runOnUiThread(()->{if(!isDestroyed())show(message);});
                    RegisteredStoreStart.Result result=RegisteredStoreStart.collect(ssh,binary,ManagerSetup.newOperation(),appVersion,progress);
                    sessionLog.record("MANUAL SERVICE","Registered-store start report",result.report());
                    if(result.acknowledged() && managerBundle!=null){
                        try{
                            StoreVerification.Result snapshot=StoreVerification.collect(ssh,managerBundle,appVersion,progress,false);
                            sessionLog.record("STORE CHECK","After registered-store start",snapshot.report());retainStoreCheck(snapshot);
                            return result.summary()+"\nPost-start snapshot collected. Use Save check report and Activity > Save session log.\n"+snapshot.summary();
                        }catch(Exception error){
                            sessionLog.record("STORE CHECK","Post-start snapshot failed",error.getClass().getSimpleName()+": "+error.getMessage());
                            return result.summary()+"\nPost-start snapshot failed. Save the session log; do not repeat the start.";
                        }
                    }
                    return result.summary()+"\nRun Check store to capture HMI and native-attempt markers, then save the session log.";
                });
            }).show();
    }
    private void checkLoad(){
        checkLoad(false);
    }
    private void checkLoad(boolean permissionOnly){
        if(busy || !ssh.isEthernetConnection()){show("Connect SSH over ENET before starting the store.");return;}
        ui.select(4);
        run(()->{
            TransportProbeBinary.Verified binary=TransportProbeBinary.load(getAssets().open("manual/load.bin"),getAssets().open("manual/load.properties"));
            java.util.function.Consumer<String> progress=message->runOnUiThread(()->{if(!isDestroyed())show(message);});
            TransportProbe.Result result=permissionOnly?TransportProbe.collectPermission(ssh,binary,ManagerSetup.newOperation(),appVersion,progress):TransportProbe.collectLoad(ssh,binary,ManagerSetup.newOperation(),appVersion,progress);
            sessionLog.record("MANUAL SERVICE",permissionOnly?"Start permission report":"Store load report",result.report());
            return result.summary()+"\nChoose Activity > Save session log to export the service report.";
        });
    }
    private void exportPlugins(){
        if(busy || !ssh.isEthernetConnection()){show("Connect SSH over ENET before exporting plugins.");return;}
        pendingPluginsGeneration=ssh.generation();
        String stamp=java.time.format.DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss").withZone(java.time.ZoneOffset.UTC).format(java.time.Instant.now());
        Intent picker=new Intent(Intent.ACTION_CREATE_DOCUMENT);picker.addCategory(Intent.CATEGORY_OPENABLE);picker.setType("application/zip");
        picker.putExtra(Intent.EXTRA_LOCAL_ONLY,true);picker.putExtra(Intent.EXTRA_TITLE,"nbt-plugins-"+stamp+".zip");
        try{startActivityForResult(picker,SAVE_PLUGIN_ARCHIVE);}catch(android.content.ActivityNotFoundException e){pendingPluginsGeneration=-1;show("No document picker available to export plugins");}
    }
    private void exportStartupReview(){
        if(busy || !ssh.isEthernetConnection()){show("Connect SSH over ENET before exporting startup evidence.");return;}
        pendingStartupGeneration=ssh.generation();
        String stamp=java.time.format.DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss").withZone(java.time.ZoneOffset.UTC).format(java.time.Instant.now());
        Intent picker=new Intent(Intent.ACTION_CREATE_DOCUMENT);picker.addCategory(Intent.CATEGORY_OPENABLE);picker.setType("application/zip");
        picker.putExtra(Intent.EXTRA_LOCAL_ONLY,true);picker.putExtra(Intent.EXTRA_TITLE,"nbt-startup-review-"+stamp+".zip");
        try{startActivityForResult(picker,SAVE_STARTUP_REVIEW);}catch(android.content.ActivityNotFoundException e){pendingStartupGeneration=-1;show("No document picker available to export startup evidence");}
    }
    private void exportFirmwareReview(){
        if(busy || !ssh.isEthernetConnection()){show("Connect SSH over ENET before exporting firmware for review.");return;}
        pendingFirmwareGeneration=ssh.generation();
        String stamp=java.time.format.DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss").withZone(java.time.ZoneOffset.UTC).format(java.time.Instant.now());
        Intent picker=new Intent(Intent.ACTION_CREATE_DOCUMENT);picker.addCategory(Intent.CATEGORY_OPENABLE);picker.setType("application/zip");
        picker.putExtra(Intent.EXTRA_LOCAL_ONLY,true);picker.putExtra(Intent.EXTRA_TITLE,"nbt-firmware-review-"+stamp+".zip");
        try{startActivityForResult(picker,SAVE_FIRMWARE_REVIEW);}catch(android.content.ActivityNotFoundException e){pendingFirmwareGeneration=-1;show("No document picker available to export firmware");}
    }
    private void saveStoreCheck(){
        if(busy || lastStoreCheck==null)return;
        pendingStoreCheck=lastStoreCheck.clone();
        String stamp=java.time.format.DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss").withZone(java.time.ZoneOffset.UTC).format(java.time.Instant.now());
        Intent picker=new Intent(Intent.ACTION_CREATE_DOCUMENT);picker.addCategory(Intent.CATEGORY_OPENABLE);picker.setType("text/plain");picker.putExtra(Intent.EXTRA_TITLE,"nbt-store-check-"+stamp+".txt");
        try{startActivityForResult(picker,SAVE_STORE_CHECK);}catch(android.content.ActivityNotFoundException e){pendingStoreCheck=null;show("No document picker available to save the check report");}
    }
    private void compareHmi(){
        if(busy || !ssh.isConnected()){show("Connect SSH before comparing the HMI binary.");return;}
        File plugin=null;
        if(managerBundle!=null)for(File file:managerBundle.files())if(file.getName().equals("libNpmManager.so"))plugin=file;
        File selected=plugin;
        ui.select(4);
        run(()->HmiBinaryCheck.compare(ssh,selected,message->runOnUiThread(()->{if(!isDestroyed())show(message);})));
    }
    private void findLauncher(){
        if(busy || !ssh.isConnected()){show("Connect SSH before looking for the HMI startup command.");return;}
        ui.select(4);
        run(()->{
            SshClient.Result probe=ssh.execute(BootstrapPreflight.NODE_PROBE,null,15000);
            if(probe.exitCode()!=0)throw new IOException("Could not identify the SSH node");
            boolean remote=QnxReadCommands.throughOmap(BootstrapPreflight.omapCommand(probe.output()));
            SshClient.Result result=ssh.execute(QnxReadCommands.command(remote,QnxReadCommands.Kind.LAUNCHER,0),null,20000);
            if(result.exitCode()!=0)throw new IOException("HMI startup read failed (exit "+result.exitCode()+"). "+result.stderr());
            return result.output();
        });
    }
    private void collectStorePlan(){
        if(busy || !ssh.isConnected()){show("Connect SSH before collecting the store plan report. No installation is required.");return;}
        lastStorePlan=null;ui.storePlan(false,"Collecting the read-only store plan report...");ui.select(4);
        run(()->{
            try{
                String version=getPackageManager().getPackageInfo(getPackageName(),0).versionName;
                StorePlanCollector.Result report=StorePlanCollector.collect(ssh,version,message->runOnUiThread(()->{if(!isDestroyed())show(message);}));
                if(report.json.length>256*1024)throw new IOException("Store plan report exceeds the export limit");
                lastStorePlan=report.json;
                runOnUiThread(()->{if(!isDestroyed())ui.storePlan(true,report.summary);});
                return report.summary;
            }catch(Exception e){
                runOnUiThread(()->{if(!isDestroyed())ui.storePlan(false,"Store plan report did not finish. No new file is available. Check SSH and try again.");});
                throw e;
            }
        });
    }
    private void saveStorePlan(){
        if(busy || lastStorePlan==null)return;
        pendingStorePlan=lastStorePlan;
        String stamp=java.time.format.DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss").withZone(java.time.ZoneOffset.UTC).format(java.time.Instant.now());
        Intent picker=new Intent(Intent.ACTION_CREATE_DOCUMENT);picker.addCategory(Intent.CATEGORY_OPENABLE);picker.setType("application/json");picker.putExtra(Intent.EXTRA_TITLE,"nbt-store-plan-"+stamp+".json");
        try{startActivityForResult(picker,SAVE_STORE_PLAN);}catch(android.content.ActivityNotFoundException e){pendingStorePlan=null;show("No document picker available to save the store plan report");}
    }
    private void saveHuReport(){
        if(busy || lastHuReport==null)return;
        byte[] data=lastHuReport.jsonBytes();
        if(data.length>128*1024){show("Report exceeds the export limit");return;}
        pendingReportExport=data;
        String stamp=java.time.format.DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss").withZone(java.time.ZoneOffset.UTC).format(java.time.Instant.now());
        Intent picker=new Intent(Intent.ACTION_CREATE_DOCUMENT);picker.addCategory(Intent.CATEGORY_OPENABLE);picker.setType("application/json");picker.putExtra(Intent.EXTRA_TITLE,"nbt-hu-report-"+stamp+".json");
        try{startActivityForResult(picker,SAVE_HU_REPORT);}catch(android.content.ActivityNotFoundException e){pendingReportExport=null;show("No document picker available to save the report");}
    }
    private void loadBundledStore() {
        if(busy)return;
        managerBundle=null;managerPlan=null;ui.managerKit(false,"Verifying bundled store...");
        run(()->{
            try(InputStream archive=getAssets().open("store/manager.zip");InputStream metadata=getAssets().open("store/metadata.properties")){
                BundledStore.Loaded loaded=BundledStore.load(archive,metadata,getCacheDir());
                managerBundle=loaded.bundle();selectedKitName="Bundled store "+loaded.version();
                String details=selectedKitName+"\nSelected automatically; checked locally\nKit: "+loaded.bundle().digest().substring(0,12)+"...\nNo download required.";
                runOnUiThread(()->{if(!isDestroyed()){ui.managerKit(true,details);refresh();}});
                String previous=getPreferences(MODE_PRIVATE).getString("manager_setup_receipt","");
                return (previous.isEmpty()?"Bundled store ready. Search for the car to begin.":"Previous installation reference:\n"+previous+"\nNo automatic retry.")+"\n\n"+details+"\nManifest SHA-256: "+loaded.bundle().digest()+"\nNative HMI startup remains restricted by the current firmware policy.";
            }catch(Exception e){
                runOnUiThread(()->{if(!isDestroyed())ui.managerKit(false,"Bundled store could not be verified. Open Activity for details, or choose a trusted local store ZIP.");});
                throw e;
            }
        });
    }
    private void prepareManagerInstall() {
        if(busy || managerBundle==null)return;
        if(!ssh.isEthernetConnection()){show("Initial installation requires a verified ENET connection.");ui.select(4);return;}
        ManagerBundle.ImportedBundle selected=managerBundle;
        run(()->{
            managerPlan=ManagerSetup.inspect(ssh);
            return managerPlan.report().summary();
        },()->{
            if(managerBundle==selected && managerPlan!=null && !managerPlan.report().blocked() && ssh.isConnected())confirmManagerSetup();
            else ui.select(4);
        });
    }
    private void confirmManagerSetup() {
        if(busy || managerBundle==null)return;
        if(!ssh.isEthernetConnection()){show("Connect SSH over ENET for initial installation.");return;}
        ManagerBundle.ImportedBundle selected=managerBundle;
        ManagerSetup.Plan plan=managerPlan;
        if(plan==null || plan.session()!=ssh.generation() || System.nanoTime()-plan.createdNanos()>60_000_000_000L){show("Run Check HU for initial setup in Review, then confirm within 60 seconds.");ui.select(4);return;}
        if(plan.report().blocked()){show("Initial installation blocked. Existing manager files, device profile, lock or recovery state must be inspected; nothing will be overwritten.");ui.select(4);return;}
        new AlertDialog.Builder(this).setTitle("Install manager to the head unit?")
            .setMessage("Verified SSH endpoint: "+ssh.verifiedEndpoint()+"\nVersion: "+selectedKitName+"\nKit: "+selected.digest()+"\n\nConfirm the vehicle is parked with stable power and that this local build is trusted. The installer makes the application volume writable, executes the diagnostic reader, and installs nbtpm-inspect, nbtpm and nbtpm-boot-guard into /opt/nbtpm. It writes a deny-local-packages profile and returns the volume to read-only.\n\nlibNpmManager.so stays on the phone. Plugins/NpmManager is not created. Android Auto is not changed.\n\nNo automatic HMI restart or retry. Existing manager installations are refused.")
            .setNegativeButton("Cancel",(cancelDialog,cancelWhich)->sessionLog.record("ACTION","Dialog cancelled","")).setPositiveButton("Install diagnostics",(d,w)->{
                String operation=ManagerSetup.newOperation();
                ui.select(4);
                run(() -> {
                    String receipt="mode=final-install\noperation="+operation+"\npath=/var/opt/nbtpm-bootstrap-"+operation+".state\ndigest="+selected.digest();
                    if(!getPreferences(MODE_PRIVATE).edit().putString("manager_setup_receipt","UNCONFIRMED\n"+receipt).commit())throw new IOException("Cannot save local setup receipt; nothing sent");
                    try{
                        String template;
                        try(InputStream asset=getAssets().open("manager-install.sh")){java.io.ByteArrayOutputStream bytes=new java.io.ByteArrayOutputStream();byte[] buffer=new byte[4096];int n;while((n=asset.read(buffer))!=-1){if(bytes.size()+n>120000)throw new IOException("Installer asset exceeds limit");bytes.write(buffer,0,n);}template=new String(bytes.toByteArray(),java.nio.charset.StandardCharsets.US_ASCII);}
                        String destination=ManagerSetup.install(ssh,selected,plan,operation,template,message->runOnUiThread(()->{if(!isDestroyed())show(message);}));
                        boolean saved=getPreferences(MODE_PRIVATE).edit().putString("manager_setup_receipt","INSTALLED - HELPER ONLY\n"+receipt).commit();
                        return "Diagnostics installed\nTools: "+destination+"\nPlugin directory was not created\nKit: "+selected.digest()+"\n\nApplication volume returned read-only. No restart performed. libNpmManager.so stayed on the phone. Android Auto was not changed."+(saved?"":"\nWarning: completed receipt could not be saved on phone.");
                    }catch(Exception e){throw new IOException("Setup completion unconfirmed. Do not retry automatically. Reference: "+operation+". Inspect the persistent installation journal and retained transaction files; changes may already have reached final paths. "+e.getMessage(),e);}
                });
            }).show();
    }
    private void discoverEnetVehicle(boolean offerActivation){
        if(busy || ssh.isConnected())return;
        if(offerActivation)activationConfirmed=false;
        boolean manual=ui.manualGateway.isChecked();String manualAddress=gateway.getText().toString().trim();
        if(manual && !validHost(gateway))return;
        int generation=unlockGeneration;
        java.util.List<VehicleDiscovery.Vehicle> vehicles=new java.util.ArrayList<>();Network[] selectedNetwork={null};
        run(()->{
            Network car=ethernet();selectedNetwork[0]=car;
            sessionLog.record("ACTIVATION","Identify vehicle before SSH","UDP 6811 / TCP 6801. Port 22 is not scanned.");
            if(manual)vehicles.add(VehicleDiscovery.query(car,manualAddress));
            else{
                LinkProperties links=((ConnectivityManager)getSystemService(CONNECTIVITY_SERVICE)).getLinkProperties(car);
                vehicles.addAll(AutoDiscovery.vehicles(car,links,message->{
                    if(generation!=unlockGeneration)throw new java.util.concurrent.CancellationException("Vehicle search cancelled");
                    runOnUiThread(()->{if(!isDestroyed() && generation==unlockGeneration)show(message);});
                }));
            }
            if(generation!=unlockGeneration || !car.equals(ethernet()))throw new IOException("Vehicle discovery cancelled or ENET changed");
            return vehicles.isEmpty()?"No complete vehicle identity received over ENET. SSH does not need to be enabled for this search. No activation or SSH scan was attempted. Check the ENET connection and ignition, then save the session log.":"Vehicle identification complete. Confirm the selected vehicle to enable SSH; its SSH address is not required.";
        },()->{
            if(generation!=unlockGeneration || vehicles.isEmpty())return;
            java.util.function.Consumer<VehicleDiscovery.Vehicle> choose=vehicle->{
                if(generation!=unlockGeneration)return;
                setDiscoveredVehicle(vehicle);
                if(offerActivation)confirmUnlock(selectedNetwork[0],vehicle);
            };
            if(vehicles.size()==1)choose.accept(vehicles.get(0));
            else{
                String[] labels=new String[vehicles.size()];
                for(int i=0;i<labels.length;i++)labels[i]=vehicles.get(i).vin()+" | "+vehicles.get(i).gateway()+" | diag "+vehicles.get(i).diag();
                new AlertDialog.Builder(this).setTitle("Choose your vehicle").setItems(labels,(dialog,index)->choose.accept(vehicles.get(index)))
                    .setNegativeButton("Cancel",(dialog,which)->sessionLog.record("ACTION","Vehicle selection cancelled","")).show();
            }
        });
    }
    private void setDiscoveredHost(String address) {
        if(!address.equals(host.getText().toString().trim())) pin.setText("");
        host.setText(address); port.setText("22");ui.vehicleReady();ui.offerAccess();
    }
    private void setDiscoveredVehicle(VehicleDiscovery.Vehicle vehicle) {
        sessionLog.hideSecret(vehicle.vin());sessionLog.hideSecret(vehicle.mac());
        gateway.setText(vehicle.gateway());ui.vehicleReady();ui.offerAccess();
        ui.detected.setText("VIN: "+vehicle.vin()+"\nGateway: "+vehicle.gateway()+"\nMAC: "+vehicle.mac()+" · Diagnostic address: "+vehicle.diag()+"\nVehicle identified independently of SSH. Enable SSH, then its address will be found automatically.");
    }
    private boolean validHost(EditText field) {
        try { Commands.host(field.getText().toString().trim()); field.setError(null); return true; }
        catch(Exception e) { field.setError(e.getMessage()); field.requestFocus(); return false; }
    }
    private boolean validPort() {
        try { int value=Integer.parseInt(port.getText().toString().trim()); if(value<1||value>65535) throw new NumberFormatException(); return true; }
        catch(NumberFormatException e) { port.setError("Use a port from 1 to 65535"); port.requestFocus(); return false; }
    }
    private void diagnostic(String command) { ui.select(4); run(() -> QnxDiagnostics.run(ssh,command)); }
    private void refresh() { if(ui!=null) ui.update(busy,ssh.isConnected(),unlocking); }
    private synchronized void cancelUnlock() { unlockGeneration++; UnlockSession session=activeUnlock; if(session!=null) session.close(); }
    private Network internet() throws IOException {
        ConnectivityManager cm=(ConnectivityManager)getSystemService(CONNECTIVITY_SERVICE);
        for(Network n:cm.getAllNetworks()) {
            NetworkCapabilities c=cm.getNetworkCapabilities(n);
            if(c!=null && !c.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) &&
                c.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                c.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)) return n;
        }
        throw new IOException("Connect Wi-Fi or mobile data with working Internet for the relay service");
    }
    private String[] relayProxy() throws java.io.IOException {
        String host=ui.proxyHost.getText().toString().trim();
        String portText=ui.proxyPort.getText().toString().trim();
        if(host.isEmpty() && portText.isEmpty()){
            getPreferences(MODE_PRIVATE).edit().remove("relay_proxy_host").remove("relay_proxy_port").apply();
            return new String[]{"","0"};
        }
        if(host.isEmpty() || portText.isEmpty()) throw new java.io.IOException("Enter both the HTTP proxy host and port, or leave both empty");
        if(!host.matches("[A-Za-z0-9.-]{1,253}")) throw new java.io.IOException("The HTTP proxy host must be a hostname or IPv4 address, without http://");
        int port;
        try{port=Integer.parseInt(portText);}catch(NumberFormatException e){throw new java.io.IOException("The HTTP proxy port must be a number from 1 to 65535");}
        if(port<1 || port>65535) throw new java.io.IOException("The HTTP proxy port must be a number from 1 to 65535");
        getPreferences(MODE_PRIVATE).edit().putString("relay_proxy_host",host).putString("relay_proxy_port",portText).apply();
        sessionLog.record("ACTIVATION","HTTP proxy selected",host+":"+port);
        return new String[]{host,Integer.toString(port)};
    }
    private void prepareUnlock() {
        discoverEnetVehicle(true);
    }
    private void confirmUnlock(Network car,VehicleDiscovery.Vehicle selected){
        long expires=android.os.SystemClock.elapsedRealtime()+60000;int generation=unlockGeneration;
        new AlertDialog.Builder(this).setTitle("Enable SSH on this vehicle?")
            .setMessage("VIN: "+selected.vin()+"\nDiagnostic gateway: "+selected.gateway()+"\n\nThe HU SSH address will be found after activation. Confirm this is your vehicle, parked with stable power. The third-party service pretzel.bavarian-aa.uk receives VIN, MAC, diagnostic address and diagnostic traffic, and sends filtered commands to the vehicle. Cancellation cannot undo commands already sent.")
            .setNegativeButton("Cancel",(dialog,which)->sessionLog.record("ACTION","SSH activation cancelled before relay",""))
            .setNeutralButton("SSH already enabled",(dialog,which)->{
                if(generation!=unlockGeneration)return;
                sessionLog.record("ACTION","Use existing SSH without activation","");findSshForConnect();
            })
            .setPositiveButton("Confirm and enable",(dialog,which)->{
                if(android.os.SystemClock.elapsedRealtime()>expires || generation!=unlockGeneration){show("Confirmation expired or connection changed. Identify the vehicle again.");return;}
                final String relayProxyHost; final int relayProxyPort;
                try{String[] proxy=relayProxy(); relayProxyHost=proxy[0]; relayProxyPort=Integer.parseInt(proxy[1]);}
                catch(Exception invalid){show(invalid.getMessage());return;}
                unlocking=true;
                run(()->{
                    if(!car.equals(ethernet()))throw new IOException("ENET changed; identify the vehicle again");
                    Network online=internet();
                    if(!selected.equals(VehicleDiscovery.query(car,selected.gateway())))throw new IOException("Vehicle identity changed before activation");
                    UnlockSession session=new UnlockSession();
                    synchronized(this){if(generation!=unlockGeneration || Thread.currentThread().isInterrupted())throw new IOException("SSH activation cancelled");activeUnlock=session;}
                    sessionLog.record("ACTIVATION","Relay starting",selected.gateway()+":6801; no port-22 discovery has run");
                    try{
                        return session.enable(car,online,selected.gateway(),selected.diag(),selected.mac(),selected.vin(),message->{
                            sessionLog.record("ACTIVATION","Provider progress",message);
                            runOnUiThread(()->{if(!isDestroyed() && activeUnlock==session)show(message);});
                        },relayProxyHost,relayProxyPort);
                    }finally{session.close();activeUnlock=null;}
                },()->{
                    if(generation!=unlockGeneration)return;
                    activationConfirmed=true;
                    sessionLog.record("ACTIVATION","Provider success; now locate SSH","No automatic activation retry");
                    findSshAfterActivation(car,selected,generation);
                });
            }).show();
    }
    private void findSshAfterActivation(Network car,VehicleDiscovery.Vehicle selected,int generation){
        java.util.List<String> found=new java.util.ArrayList<>();
        run(()->{
            if(generation!=unlockGeneration || !car.equals(ethernet()))throw new IOException("ENET changed after activation; no retry");
            LinkProperties links=((ConnectivityManager)getSystemService(CONNECTIVITY_SERVICE)).getLinkProperties(car);
            sessionLog.record("ACTIVATION","Post-activation SSH discovery","Diagnostic gateway: "+selected.gateway());
            found.addAll(AutoDiscovery.sshAfterActivation(car,links,selected.gateway(),activationConfirmed,message->{
                if(generation!=unlockGeneration)throw new java.util.concurrent.CancellationException("Post-activation search cancelled");
                runOnUiThread(()->{if(!isDestroyed() && generation==unlockGeneration)show(message);});
            }));
            if(generation!=unlockGeneration || !car.equals(ethernet()))throw new IOException("ENET changed during SSH discovery");
            return found.isEmpty()?"Provider confirmed activation, but no SSH banner was found yet. Use Find already enabled SSH to recheck; activation will not be repeated automatically. Save the session log if access remains unavailable.":"SSH is available. Connecting with the standard NBT credentials...";
        },()->{
            if(generation!=unlockGeneration)return;
            if(found.size()==1)connectDiscoveredHost(found.get(0));
            else if(found.size()>1)new AlertDialog.Builder(this).setTitle("Choose the HU SSH address").setItems(found.toArray(new String[0]),(dialog,index)->{if(generation==unlockGeneration)connectDiscoveredHost(found.get(index));})
                .setNegativeButton("Cancel",(dialog,which)->sessionLog.record("ACTION","SSH selection cancelled","")).show();
        });
    }
    private Network ethernet() throws Exception {
        ConnectivityManager cm=(ConnectivityManager)getSystemService(CONNECTIVITY_SERVICE);
        Network network=EthernetAccess.select(cm);EthernetAccess.require(cm,network);return network;
    }
    private void watchConnectionNetwork(){
        ConnectivityManager cm=(ConnectivityManager)getSystemService(CONNECTIVITY_SERVICE);
        networkWatcher=new ConnectivityManager.NetworkCallback(){
            @Override public void onAvailable(Network network){ethernetChanged(network,false);}
            @Override public void onLinkPropertiesChanged(Network network,LinkProperties links){ethernetChanged(network,false);}
            @Override public void onCapabilitiesChanged(Network network,NetworkCapabilities caps){ethernetChanged(network,false);}
            @Override public void onLost(Network network){
                ethernetChanged(network,true);
            }
        };
        try{cm.registerNetworkCallback(new NetworkRequest.Builder()
                .addTransportType(NetworkCapabilities.TRANSPORT_ETHERNET)
                .removeCapability(NetworkCapabilities.NET_CAPABILITY_TRUSTED)
                .removeCapability(NetworkCapabilities.NET_CAPABILITY_NOT_RESTRICTED)
                .removeCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN).build(),networkWatcher);}
        catch(RuntimeException e){networkWatcher=null;show("Network monitoring is unavailable. Connection loss will be detected by SSH timeouts.");}
    }
    private void run(Callable<String> job){run(job,null);}
    private void run(Callable<String> job,Runnable onSuccess){
        if(busy){show("An operation is running");return;}
        pauseLiveCheck();
        long started=System.nanoTime();sessionLog.record("OPERATION","Started","");
        busy=true;refresh();renderPendingEthernet("Paused during operation");show("Working...");
        final boolean unlockJob=unlocking;final int generation=unlockGeneration;
        worker.execute(()->{
            String result;boolean success=false;
            try{result=job.call();success=true;}catch(Exception e){result=e.getClass().getSimpleName()+": "+e.getMessage()+cleanupWarning(e);sessionLog.record("ERROR","Operation failed",exceptionDetail(e));}
            sessionLog.record("OPERATION",success?"Completed":"Failed","Duration ms: "+TimeUnit.NANOSECONDS.toMillis(System.nanoTime()-started));
            final String text=result;final boolean completed=success;
            runOnUiThread(()->{
                busy=false;unlocking=false;
                if(!isDestroyed()){
                    refresh();show(unlockJob&&generation!=unlockGeneration?"Activation cancelled. Commands already sent cannot be undone; no automatic retry.":text);
                    if(completed && onSuccess!=null)onSuccess.run();
                    if(!busy && foreground)requestLiveCheck();
                }
            });
        });
    }
    private void show(String s) { if(sessionLog!=null)sessionLog.record("UI","Message",s);if(ui!=null)ui.message(s); }
    private static String exceptionDetail(Throwable error){
        StringBuilder text=new StringBuilder();int depth=0;
        while(error!=null && depth++<4){text.append(error.getClass().getName()).append(": ").append(error.getMessage()).append('\n');int suppressed=0;for(Throwable cleanup:error.getSuppressed()){if(suppressed++>=2)break;text.append("Suppressed cleanup error: ").append(cleanup.getClass().getSimpleName()).append(": ").append(cleanup.getMessage()).append('\n');}int count=0;for(StackTraceElement frame:error.getStackTrace()){if(count++>=8)break;text.append("  at ").append(frame).append('\n');}error=error.getCause();}
        return text.toString();
    }
    private static String cleanupWarning(Throwable error){
        for(int depth=0;error!=null && depth<4;depth++,error=error.getCause()){
            if(error.getSuppressed().length>0)return "\nCleanup could not be confirmed: "+error.getSuppressed()[0].getMessage()+"\nDo not retry automatically; inspect the operation and volume state.";
        }
        return "";
    }
    private void collectHuNetwork(){
        if(busy || !ssh.isConnected()){show("Connect existing SSH over ENET first. This collector never enables SSH or changes networking.");return;}
        int generation=unlockGeneration;ui.select(4);
        run(()->{
            HuNetworkCollector.collect(ssh,appVersion,()->generation==unlockGeneration && !isDestroyed(),message->runOnUiThread(()->{if(!isDestroyed())show(message);}),
                (key,snapshot)->enetEvidence.add(key,sessionLog.redact(snapshot)));
            return "HU network snapshots saved privately, including unavailable checks and exit codes. No configuration, firewall, processes or files on the HU were changed. Choose Save ENET report to export the snapshots with the current Ethernet status.";
        },()->ui.enetReport(enetEvidence.ready(),"HU network evidence captured. Missing tools and failed commands remain visible in the report."));
    }
    private void saveEnetReport(){
        if(busy)return;
        enetEvidence.add("ethernet",sessionLog.redact(liveText));
        pendingEnetExport=enetEvidence.bytes();
        String stamp=java.time.format.DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss").withZone(java.time.ZoneOffset.UTC).format(java.time.Instant.now());
        Intent picker=new Intent(Intent.ACTION_CREATE_DOCUMENT);picker.addCategory(Intent.CATEGORY_OPENABLE);picker.setType("text/plain");picker.putExtra(Intent.EXTRA_TITLE,"nbt-enet-"+stamp+".txt");
        try{startActivityForResult(picker,SAVE_ENET);}catch(android.content.ActivityNotFoundException e){pendingEnetExport=null;show("No document picker available to save the ENET report");}
    }
    private void saveSessionLog(){
        if(busy)return;
        sessionLog.record("EXPORT","Session log requested","");pendingLogExport=sessionLog.bytes();
        if(pendingLogExport.length>SessionLog.MAX_EXPORT){pendingLogExport=null;show("Session log exceeds export limit");return;}
        String stamp=java.time.format.DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss").withZone(java.time.ZoneOffset.UTC).format(java.time.Instant.now());
        Intent picker=new Intent(Intent.ACTION_CREATE_DOCUMENT);picker.addCategory(Intent.CATEGORY_OPENABLE);picker.setType("text/plain");picker.putExtra(Intent.EXTRA_TITLE,"nbt-session-"+stamp+".log");
        try{startActivityForResult(picker,SAVE_SESSION_LOG);}catch(android.content.ActivityNotFoundException e){pendingLogExport=null;show("No document picker available to save the log");}
    }
    @Override protected void onActivityResult(int request,int result,Intent data){
        super.onActivityResult(request,result,data);
        if(request==SAVE_RECOVERY_REPORT){
            byte[] snapshot=pendingRecoveryReport;pendingRecoveryReport=null;
            if(result!=RESULT_OK || data==null || data.getData()==null)return;
            if(snapshot==null){show("Export snapshot was lost after recreation. The private recovery report remains available; save again.");return;}
            Uri target=data.getData();if(!"content".equals(target.getScheme())){show("Expected Android's document picker destination");return;}
            run(()->{try(java.io.OutputStream out=getContentResolver().openOutputStream(target,"wt")){if(out==null)throw new IOException("Cannot open report destination");out.write(snapshot);out.flush();}return "Recovery report saved. Nothing was sent automatically. Startup and automatic recovery remain unverified.";});return;
        }
        if(request==SAVE_PLUGIN_ARCHIVE){
            long generation=pendingPluginsGeneration;pendingPluginsGeneration=-1;
            if(result!=RESULT_OK || data==null || data.getData()==null)return;
            if(busy || generation<0 || generation!=ssh.generation() || !ssh.isEthernetConnection()){
                show("Plugin export request expired or SSH changed. Select Export all plugins ZIP again. The document may be empty.");return;
            }
            Uri target=data.getData();if(!"content".equals(target.getScheme())){show("Expected Android's document picker destination");return;}
            ui.select(4);
            run(()->{
                try(java.io.OutputStream out=getContentResolver().openOutputStream(target,"wt")){
                    if(out==null)throw new IOException("Cannot open plugin archive destination");
                    return PluginArchive.write(ssh,generation,out,appVersion,message->runOnUiThread(()->{if(!isDestroyed())show(message);}));
                }catch(Exception failure){
                    throw new IOException("Plugin export did not complete. The selected ZIP may be partial; do not use it. Keep the session log. "+failure.getMessage(),failure);
                }
            });return;
        }
        if(request==SAVE_STARTUP_REVIEW){
            long generation=pendingStartupGeneration;pendingStartupGeneration=-1;
            if(result!=RESULT_OK || data==null || data.getData()==null)return;
            if(generation<0 || generation!=ssh.generation() || !ssh.isEthernetConnection()){
                show("Startup export request expired or SSH changed. Select Export startup review ZIP again. The document may be empty.");return;
            }
            Uri target=data.getData();if(!"content".equals(target.getScheme())){show("Expected Android's document picker destination");return;}
            run(()->{
                try(java.io.OutputStream out=getContentResolver().openOutputStream(target,"wt")){
                    if(out==null)throw new IOException("Cannot open startup archive destination");
                    return StartupReviewArchive.write(ssh,generation,out,appVersion,message->runOnUiThread(()->{if(!isDestroyed())show(message);}),sessionLog::redact);
                }catch(Exception failure){
                    throw new IOException("Startup export did not complete. The selected ZIP may be partial; do not use it. Keep the session log. "+failure.getClass().getSimpleName(),failure);
                }
            });return;
        }
        if(request==SAVE_FIRMWARE_REVIEW){
            long generation=pendingFirmwareGeneration;pendingFirmwareGeneration=-1;
            if(result!=RESULT_OK || data==null || data.getData()==null)return;
            if(generation<0 || generation!=ssh.generation() || !ssh.isEthernetConnection()){
                show("Firmware export request expired or SSH changed. Reconnect and select Export firmware review ZIP again. No firmware was read; the selected document may be empty.");return;
            }
            Uri target=data.getData();if(!"content".equals(target.getScheme())){show("Expected a destination from Android's document picker");return;}
            run(()->{
                try(java.io.OutputStream out=getContentResolver().openOutputStream(target,"wt")){
                    if(out==null)throw new IOException("Cannot open firmware archive destination");
                    return FirmwareReviewArchive.write(ssh,generation,out,appVersion,message->runOnUiThread(()->{if(!isDestroyed())show(message);}));
                }catch(Exception failure){
                    throw new IOException("Firmware export did not complete. The selected ZIP may be partial; do not use it. Check ENET and phone storage before retrying. "+failure.getClass().getSimpleName(),failure);
                }
            });return;
        }
        if(request==SAVE_STORE_CHECK){
            byte[] snapshot=pendingStoreCheck;pendingStoreCheck=null;
            if(result!=RESULT_OK || data==null || data.getData()==null)return;
            if(snapshot==null){show("Export snapshot was lost after screen recreation. The private report remains available; save it again.");return;}
            Uri target=data.getData();if(!"content".equals(target.getScheme())){show("Expected a destination from Android's document picker");return;}
            run(()->{try(java.io.OutputStream out=getContentResolver().openOutputStream(target,"wt")){if(out==null)throw new IOException("Cannot open report destination");out.write(snapshot);out.flush();}return "Store check report saved. Nothing was sent automatically. Review addresses and redacted remote output before sharing.";});return;
        }
        if(request==SAVE_ENET){
            byte[] snapshot=pendingEnetExport;pendingEnetExport=null;
            if(result!=RESULT_OK || data==null || data.getData()==null)return;
            if(snapshot==null){show("Export snapshot was lost after screen recreation. The private ENET snapshots remain available; save again.");return;}
            Uri target=data.getData();if(!"content".equals(target.getScheme())){show("Expected a destination from Android's document picker");return;}
            run(()->{try(java.io.OutputStream out=getContentResolver().openOutputStream(target,"wt")){if(out==null)throw new IOException("Cannot open report destination");out.write(snapshot);out.flush();}return "ENET report saved. Nothing was sent automatically. Review addresses and redacted remote output before sharing.";});return;
        }
        if(request==SAVE_SESSION_LOG){
            byte[] snapshot=pendingLogExport;pendingLogExport=null;
            if(result!=RESULT_OK || data==null || data.getData()==null){sessionLog.record("EXPORT","Session log export cancelled","");return;}
            if(snapshot==null){show("The export snapshot was lost after activity recreation. The private phone log remains available; save it again.");return;}
            Uri target=data.getData();if(!"content".equals(target.getScheme())){show("Expected a destination from Android's document picker");return;}
            run(()->{try(java.io.OutputStream output=getContentResolver().openOutputStream(target,"wt")){if(output==null)throw new IOException("Cannot open log destination");output.write(snapshot);output.flush();}return "Session log saved to the file you selected. Nothing was sent automatically.";});return;
        }
        if(request==SAVE_STORE_PLAN){
            byte[] snapshot=pendingStorePlan;pendingStorePlan=null;
            if(result!=RESULT_OK || data==null || data.getData()==null)return;
            if(snapshot==null){show("The store plan report is no longer available after screen recreation. Collect it again before saving.");return;}
            Uri target=data.getData();
            if(!"content".equals(target.getScheme())){show("Expected a destination from Android's document picker");return;}
            run(()->{
                try(java.io.OutputStream destination=getContentResolver().openOutputStream(target,"wt")){
                    if(destination==null)throw new IOException("Cannot open report destination");
                    destination.write(snapshot);destination.flush();
                }
                return "Store plan report saved. Nothing was sent automatically. Send that JSON back before installing the store. Firmware compatibility and recovery remain unverified.";
            });return;
        }
        if(request==SAVE_HU_REPORT){
            byte[] snapshot=pendingReportExport;pendingReportExport=null;
            if(result!=RESULT_OK || data==null || data.getData()==null)return;
            if(snapshot==null){show("The report is no longer available after screen recreation. Collect it again before saving.");return;}
            Uri target=data.getData();
            if(!"content".equals(target.getScheme())){show("Expected a destination from Android's document picker");return;}
            run(()->{
                try(java.io.OutputStream destination=getContentResolver().openOutputStream(target,"wt")){
                    if(destination==null)throw new IOException("Cannot open report destination");
                    destination.write(snapshot);destination.flush();
                }
                return "HU diagnostic report saved to the document you selected. Nothing was sent automatically. Firmware compatibility and recovery remain unverified.";
            });return;
        }
        if(request!=PICK_MANAGER || result!=RESULT_OK || data==null || data.getData()==null)return;
        Uri selected=data.getData();
        managerBundle=null;managerPlan=null;ui.managerKit(false,"Checking local store ZIP...");
        run(()->{
            java.io.File destination=new java.io.File(getCacheDir(),"manager-kit-"+ManagerSetup.newOperation());
            try(InputStream input=getContentResolver().openInputStream(selected)){
                if(input==null)throw new IOException("Cannot open store ZIP");
                ManagerBundle.ImportedBundle imported=ManagerBundle.importZip(input,destination);managerBundle=imported;selectedKitName="Local store ZIP";
                runOnUiThread(()->{if(!isDestroyed()){ui.managerKit(true,"Local store ZIP selected\nKit: "+imported.digest().substring(0,12)+"...\nValidated locally. Nothing sent to the HU.");refresh();}});
                return imported.summary()+"\n\nLocal ZIP selected instead of the bundled version. Continue to Install when SSH is connected.";
            }catch(Exception e){
                runOnUiThread(()->{if(!isDestroyed())ui.managerKit(false,"Local ZIP validation failed. Select another store ZIP or use the bundled version.");});
                throw e;
            }
        });
    }
    private void openTetherSettings(){
        if(busy)return;
        String[] actions={"android.settings.TETHER_SETTINGS","com.android.settings.TETHER_SETTINGS",android.provider.Settings.ACTION_WIRELESS_SETTINGS,android.provider.Settings.ACTION_SETTINGS};
        for(String action:actions){
            try{
                Intent settings=new Intent(action);settings.putExtra(":settings:fragment_args_key","enable_ethernet_tethering");
                startActivity(settings);sessionLog.record("SETTINGS","Opened Ethernet tethering settings",action);
                show("In phone settings, look for Hotspot & tethering > Ethernet tethering. The switch depends on the phone and connected adapter. Return here to check ENET access; the app does not toggle tethering automatically.");return;
            }catch(android.content.ActivityNotFoundException | SecurityException ignored){}
        }
        show("This phone exposes no supported Settings shortcut. Open Settings > Hotspot & tethering and look for Ethernet tethering manually.");
    }
    private void pauseLiveCheck(){
        liveEpoch++;liveHandler.removeCallbacks(liveTick);liveChecking=false;
        EthernetProbe probe=liveProbe;liveProbe=null;if(probe!=null)probe.close();
    }
    private void requestLiveCheck(){
        pauseLiveCheck();
        if(!foreground || isDestroyed())return;
        if(busy){renderPendingEthernet("Paused during operation");return;}
        renderPendingEthernet("Checking...");liveHandler.postDelayed(liveTick,300);
    }
    private void renderPendingEthernet(String state){
        String link,detail;
        try{
            ConnectivityManager cm=(ConnectivityManager)getSystemService(CONNECTIVITY_SERVICE);Network network=EthernetAccess.select(cm);
            link="Detected";detail=EthernetAccess.signature(cm.getLinkProperties(network));
        }catch(Exception e){link="Unavailable";detail=e.getMessage();}
        liveEthernetLabel=link;ui.liveEthernet(link,state,state,detail);
        liveText="Captured UTC: "+java.time.Instant.now()+"\nApp: "+appVersion+"\nEthernet: "+link+"\nCar: "+state+"\nHU: "+state+"\n"+detail+"\n";
        ui.enetReport(true,"Save the latest ENET status and any previously collected HU network snapshots. Capture times may differ.");
    }
    private void checkEthernetLive(){
        if(!foreground || isDestroyed() || busy || liveChecking)return;
        liveChecking=true;long epoch=liveEpoch;EthernetProbe probe=new EthernetProbe();liveProbe=probe;
        worker.execute(()->{
            EthernetProbe.Result result=null;String problem=null;
            try{result=probe.check((ConnectivityManager)getSystemService(CONNECTIVITY_SERVICE));}
            catch(Exception e){problem=e.getClass().getSimpleName()+": "+e.getMessage();}
            finally{probe.close();}
            EthernetProbe.Result snapshot=result;String error=problem;
            runOnUiThread(()->{
                if(liveProbe==probe)liveProbe=null;
                if(isDestroyed() || !foreground || epoch!=liveEpoch || busy)return;
                liveChecking=false;
                boolean valid=snapshot!=null;
                if(valid)try{
                    ConnectivityManager cm=(ConnectivityManager)getSystemService(CONNECTIVITY_SERVICE);EthernetAccess.require(cm,snapshot.network());
                    valid=snapshot.signature().equals(EthernetAccess.signature(cm.getLinkProperties(snapshot.network())));
                }catch(Exception e){valid=false;}
                if(valid){
                    ui.liveEthernet(snapshot.ethernet(),snapshot.car(),snapshot.hu(),snapshot.signature()+"\nChecked: "+snapshot.capturedAt()+"\nSSH: "+(ssh.isConnected()?"connected":"not connected"));
                    liveText="App: "+appVersion+"\n"+snapshot.text();
                }else{
                    renderPendingEthernet("Not confirmed");liveText+="Check result: "+(error==null?"Ethernet changed; stale result discarded":error)+"\n";
                    ui.liveEthernet(liveEthernetLabel,"Not confirmed","Not confirmed",liveText);
                }
                String state=valid?snapshot.ethernet()+"; "+snapshot.car()+"; "+snapshot.hu():String.valueOf(error);
                if(!state.equals(lastLiveLog)){sessionLog.record("ENET","Live connection status",liveText);lastLiveLog=state;}
                liveHandler.postDelayed(liveTick,5000);
            });
        });
    }
    private void ethernetChanged(Network network,boolean lost){
        runOnUiThread(()->{
            if(isDestroyed())return;
            ConnectivityManager cm=(ConnectivityManager)getSystemService(CONNECTIVITY_SERVICE);
            if((lost && network.equals(sshNetwork)) || (sshNetwork!=null && !EthernetAccess.ethernet(cm.getNetworkCapabilities(sshNetwork)))){
                ssh.close();sshNetwork=null;cancelUnlock();managerPlan=null;refresh();
                show("ENET connection was lost or changed. SSH closed; no automatic reconnect or installation retry.");
            }else if(lost && activeUnlock!=null)cancelUnlock();
            requestLiveCheck();
        });
    }
    @Override protected void onStart(){super.onStart();foreground=true;requestLiveCheck();}
    @Override protected void onStop(){foreground=false;pauseLiveCheck();super.onStop();}
    protected void onDestroy() {
        foreground=false;pauseLiveCheck();
        if(networkWatcher!=null){try{((ConnectivityManager)getSystemService(CONNECTIVITY_SERVICE)).unregisterNetworkCallback(networkWatcher);}catch(RuntimeException ignored){}}
        sessionLog.record("LIFECYCLE","Activity destroyed","SSH closed; no automatic reconnect");
        cancelUnlock();ssh.close();sshNetwork=null;worker.shutdownNow();super.onDestroy();
    }
}
