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
    private WorkbenchSession session;
    private final Object workspaceOwner=new Object();
    private boolean managedWorkspace,pendingReview;
    private int entryPage=WorkbenchUi.CONNECT;
    private ExecutorService worker;
    private SshClient ssh;
    private WorkbenchUi ui;
    private StoreOperationJournal operationJournal;
    private String supportedKit;
    private boolean projectionConfirmationVisible;
    private EditText host, port, user, password, pin, gateway;
    private CheckBox legacy;
    private static final int PICK_MANAGER = 101, SAVE_HU_REPORT = 102, SAVE_SESSION_LOG = 103, SAVE_ENET = 104, SAVE_STORE_PLAN = 105, SAVE_STORE_CHECK = 106, SAVE_FIRMWARE_REVIEW = 107, SAVE_RECOVERY_REPORT = 108, SAVE_STARTUP_REVIEW = 109, SAVE_PLUGIN_ARCHIVE = 110;
    private ConnectivityManager.NetworkCallback networkWatcher;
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
        session=(WorkbenchSession)getLastNonConfigurationInstance();
        boolean reattached=session!=null;
        managedWorkspace=getIntent().getBooleanExtra("managed_workspace",false);
        if(managedWorkspace)session=EnetWorkspace.acquire(workspaceOwner);
        else if(session==null)session=new WorkbenchSession();
        entryPage=getIntent().getIntExtra("workbench_screen",WorkbenchUi.CONNECT);
        pendingReview=state!=null?state.getBoolean("pending_review",false):getIntent().getBooleanExtra("review_operation",false);
        worker=session.task.executor;ssh=session.ssh;
        session.confirmationGeneration++;
        operationJournal=new StoreOperationJournal(getApplicationContext());
        try{supportedKit=StoreKitSupport.read(getAssets().open("store-install/kit.sha256"));}catch(IOException invalid){supportedKit="";}
        getWindow().setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE);
        String version="unknown";
        try{version=getPackageManager().getPackageInfo(getPackageName(),0).versionName;}catch(Exception ignored){}
        session.appVersion=version;
        session.sessionLog=SessionLog.open(getFilesDir(),version);
        session.sessionLog.record("LIFECYCLE","Installer attached","controller="+session.id+" retained="+reattached+" busy="+session.task.snapshot().busy());
        session.enetEvidence=new EnetEvidence(getFilesDir(),version);
        session.sessionLog.hideSecret(ConnectionDefaults.credentials(false,"","").password());
        ui = new WorkbenchUi(this);
        ui.observeActions(label->{session.sessionLog.record("ACTION",label,"");if(!label.startsWith("Open "))session.actionLabel=label;});
        WorkbenchSession observedSession=session;
        ssh.observeCommands((label,result)->observedSession.sessionLog.record("SSH",label,"Exit: "+result.exitCode()+"\nSTDOUT:\n"+result.output()+"\nSTDERR:\n"+result.stderr()));
        ui.saveSessionLog.setOnClickListener(v->saveSessionLog());
        ui.startCompanion.setOnClickListener(v->startCompanion());
        ui.cleanupOldVersions.setOnClickListener(v->listOldVersions());
        ui.testLiveUnload.setOnClickListener(v->testLiveUnload());
        ui.collectHuNetwork.setOnClickListener(v->collectHuNetwork());
        ui.saveEnetReport.setOnClickListener(v->saveEnetReport());
        ui.enetReport(session.enetEvidence.ready(),"Save live Ethernet status and optional HU network details in one ENET report.");
        session.hostTrust=new SshTrustStore(this);
        host=ui.host; port=ui.port; user=ui.user; password=ui.password; pin=ui.pin; gateway=ui.gateway; legacy=ui.legacy;
        ui.proxyHost.setText(getPreferences(MODE_PRIVATE).getString("relay_proxy_host",""));
        ui.proxyPort.setText(getPreferences(MODE_PRIVATE).getString("relay_proxy_port",""));
        getPreferences(MODE_PRIVATE).edit().remove("wifi_mode").apply();
        ui.tetherSettings.setOnClickListener(v->openTetherSettings());
        ui.connect.setOnClickListener(v -> {if(ssh.isConnected()){if(ui.selectedPage()==WorkbenchUi.CONNECT)onBackPressed();}else startSimpleConnect();});
        ui.forgetHost.setOnClickListener(v -> forgetSavedHost());
        ui.detect.setOnClickListener(v -> requestLiveCheck());
        ui.collectReport.setOnClickListener(v->collectHuReport());
        ui.exportReport.setOnClickListener(v->saveHuReport());
        ui.collectStorePlan.setOnClickListener(v->collectStorePlan());
        ui.compareHmi.setOnClickListener(v->compareHmi());
        ui.findLauncher.setOnClickListener(v->findLauncher());
        ui.exportStorePlan.setOnClickListener(v->saveStorePlan());
        ui.checkStore.setOnClickListener(v->checkStore());
        ui.saveStoreCheck.setOnClickListener(v->saveStoreCheck());
        ui.exportFirmware.setOnClickListener(v->exportFirmwareReview());
        ui.exportStartup.setOnClickListener(v->exportStartupReview());
        ui.exportPlugins.setOnClickListener(v->exportPlugins());
        ui.checkRecovery.setOnClickListener(v->checkRecovery());
        ui.saveRecoveryReport.setOnClickListener(v->saveRecoveryReport());
        restoreStoreCheck();
        restoreRecoveryReport();
        // NBT-UNUSED: inventory and manager logs stay wired here with no companion button.
        ui.inventory.setOnClickListener(v -> diagnostic(Commands.INVENTORY));
        ui.logs.setOnClickListener(v -> diagnostic(Commands.LOGS));
        ui.status.setOnClickListener(v -> diagnostic(Commands.STATUS));
        ui.disconnect.setOnClickListener(v -> { cancelUnlock(); ssh.close();session.sshNetwork=null; refresh(); show("Disconnected. Commands already sent to the vehicle cannot be undone."); });
        ui.enable.setOnClickListener(v -> prepareUnlock());
        ui.findExistingSsh.setOnClickListener(v->findSshForConnect());
        ui.cancel.setOnClickListener(v -> { cancelUnlock(); show("Cancellation requested. Vehicle state may have changed; no automatic retry."); });
        ui.pickManager.setOnClickListener(v -> {
            if(session.busy)return;
            Intent picker=new Intent(Intent.ACTION_OPEN_DOCUMENT);picker.addCategory(Intent.CATEGORY_OPENABLE);picker.setType("application/zip");
            try{startActivityForResult(picker,PICK_MANAGER);}catch(android.content.ActivityNotFoundException e){show("No document picker available");}
        });
        ui.useBundled.setOnClickListener(v -> loadBundledStore());
        ui.reconcileOperation.setOnClickListener(v->reconcileOperation());
        ui.installStore.setOnClickListener(v -> {if(ui.primaryAction()==StoreSetupState.Action.CHECK)checkStore();else installStore();});
        ui.installSelected.setOnClickListener(v->{if(operationJournal.read().blocksInstall())reconcileOperation();else installStore();});
        ui.startInstalledStore.setOnClickListener(v->confirmProjectionStopped(this::startInstalledStore));
        String receipt=getPreferences(MODE_PRIVATE).getString("manager_setup_receipt","");
        if(!receipt.isEmpty())session.sessionLog.record("HISTORY","Earlier setup receipt (original time unavailable)",receipt);
        String pluginReceipt=getPreferences(MODE_PRIVATE).getString("plugin_setup_receipt","");
        if(!pluginReceipt.isEmpty())session.sessionLog.record("HISTORY","Earlier plugin file receipt (original time unavailable)",pluginReceipt);
        if(pluginReceipt.startsWith("UNCONFIRMED"))show("Previous plugin file operation is unconfirmed:\n"+pluginReceipt+"\nInspect its staging journal and target before retrying. Nothing was retried automatically.");
        session.task.attach(this,this::renderTask);
        watchConnectionNetwork();
        if(!reattached){if(session.managerBundle!=null)restoreSessionView();else if(!restoreSelectedKit(state)&&!loadCompanionArchive())loadBundledStore();}
        else restoreSessionView();
        ui.entry(entryPage);
        if(reattached&&session.navigation!=null)ui.restoreNavigation(session.navigation);else if(state!=null)ui.restoreNavigation(state.getBundle("navigation"));
        else if(session.navigation!=null){ui.restoreNavigation(session.navigation);ui.entry(entryPage);}
        if(getIntent().getBooleanExtra("companion_setup",false))ui.showBluetoothSetup();

    }
    private void startCompanion(){
        if(session.busy || !ssh.isEthernetConnection()){show("Connect SSH over ENET first.");return;}
        new AlertDialog.Builder(this).setTitle("Start Bluetooth agent?")
            .setMessage("Android Auto may stay connected. Keep the car parked. This debug service runs for 20 minutes and stops on HU restart. It has no autostart. If the phone's serial link is already held, the car dials the phone on a separate node.\n\nThe phone certificate and verified agent are copied to HU RAM. No private key is sent. Bluetooth service behavior still needs testing on this HU.")
            .setNegativeButton("Cancel",null).setPositiveButton("Start for 20 minutes",(d,w)->{
                final BluetoothCompanion.Lease[] lease={null};
                run(()->{lease[0]=CompanionBootstrap.start(this,ssh,this::show);return "Bluetooth agent ready. Stay connected to the head unit; the car opens the link.";},()->{
                    BluetoothCompanion.Lease value=lease[0];Intent result=new Intent().putExtra("companion_session",value.session()).putExtra("companion_server_pin",value.serverCertificateSha256()).putExtra("companion_expires",value.expiresUtcMillis());
                    setResult(RESULT_OK,result);
                    if(getIntent().getBooleanExtra("companion_setup",false))finish();
                });
            }).show();
    }
    private void installStore(){
        if(!mutationAllowed(false))return;
        confirmProjectionStopped(this::installStoreConfirmed);
    }
    private void confirmProjectionStopped(Runnable action){
        if(session.busy || !ssh.isEthernetConnection()){show("Connect SSH over ENET first.");return;}
        if(projectionConfirmationVisible)return;
        projectionConfirmationVisible=true;
        long generation=ssh.generation(),confirmation=++session.confirmationGeneration;
        AlertDialog dialog=new AlertDialog.Builder(this).setTitle("Turn phone projection off first")
            .setMessage("The previous HU froze after store installation while CarPlay was active, and diagnostics reported low memory.\n\nTurn off CarPlay and Android Auto, keep the vehicle parked and stay on a stock iDrive screen. This app cannot automatically verify that CarPlay is inactive. Memory snapshots will be saved in the session log.")
            .setNegativeButton("Cancel",null).setPositiveButton("Projection is off",(d,w)->{
                if(session.busy || confirmation!=session.confirmationGeneration || ssh.generation()!=generation || !ssh.isEthernetConnection()){show("Confirmation expired or ENET changed. Nothing started.");return;}session.confirmationGeneration++;action.run();
            }).create();dialog.setOnDismissListener(d->projectionConfirmationVisible=false);dialog.show();
    }
    private void startInstalledStore(){
        session.connectionRevision++;
        if(!mutationAllowed(true))return;
        run(()->{
            TransportProbeBinary.Verified binary=TransportProbeBinary.load(getAssets().open("store-install/installer.bin"),getAssets().open("store-install/metadata.properties"));
            String kit=new String(CompanionAgentAsset.read(getAssets().open("store-install/kit.sha256"),66),java.nio.charset.StandardCharsets.US_ASCII).trim();
            String operation=ManagerSetup.newOperation();String receipt="operation="+operation+"\nkit="+kit+"\n"+java.time.Instant.now();
            if(!getPreferences(MODE_PRIVATE).edit().putString("manual_store_start_receipt","UNCONFIRMED\n"+receipt).commit())throw new IOException("Cannot persist manual start intent");
            operationJournal.save(new StoreOperationState(StoreOperationState.Phase.MAY_HAVE_RUN,operation,kit,targetKey()));
            String result=StoreSessionStart.start(ssh,binary,kit,operation,this::show,report->session.sessionLog.record("MANUAL START","Store session trial",report));
            operationJournal.save(new StoreOperationState(StoreOperationState.Phase.COMPLETE,operation,kit,targetKey()));
            getPreferences(MODE_PRIVATE).edit().putString("manual_store_start_receipt","ACKNOWLEDGED\n"+receipt).commit();return result;
        });
    }
    private void installStoreConfirmed(){
        if(session.busy || session.managerBundle==null)return;
        if(!ssh.isEthernetConnection()){show("Connect SSH over ENET first.");return;}
        if(!mutationAllowed(false))return;
        ManagerBundle.ImportedBundle selected=session.managerBundle;
        run(()->{
            String operation=ManagerSetup.newOperation();
            String receipt="operation="+operation+"\nkit="+selected.digest();
            StoreOperationState intent=new StoreOperationState(StoreOperationState.Phase.PREPARING,operation,selected.digest(),targetKey());
            operationJournal.save(intent);
            // A phone receipt is written before any command that can publish or launch.
            if(!getPreferences(MODE_PRIVATE).edit().putString("store_install_receipt","UNCONFIRMED\n"+receipt).commit())throw new IOException("Cannot save operation receipt; nothing sent");
            try{
                TransportProbeBinary.Verified binary=TransportProbeBinary.load(getAssets().open("store-install/installer.bin"),getAssets().open("store-install/metadata.properties"));
                String supported;
                try(InputStream input=getAssets().open("store-install/kit.sha256")){java.io.ByteArrayOutputStream bytes=new java.io.ByteArrayOutputStream();int value;while((value=input.read())!=-1){if(bytes.size()==66)throw new IOException("Oversized kit identity");bytes.write(value);}supported=new String(bytes.toByteArray(),java.nio.charset.StandardCharsets.US_ASCII).trim();}
                StoreInstaller.Result result=StoreInstaller.install(ssh,selected,binary,supported,operation,
                    this::installationMessage,
                    report->session.sessionLog.record("INSTALLATION","Store install / update",report),()->{operationJournal.save(intent.with(StoreOperationState.Phase.MAY_HAVE_RUN));session.connectionRevision++;});
                operationJournal.save(intent.with(result.installed()?StoreOperationState.Phase.COMPLETE:StoreOperationState.Phase.ALREADY_INSTALLED));
                session.installedResult=result.installed();session.alreadyInstalledResult=!result.installed();session.resultTarget=targetKey();session.resultGeneration=ssh.generation();session.installedProbeGeneration=-1;
                boolean saved=getPreferences(MODE_PRIVATE).edit().putString("store_install_receipt","COMPLETED\n"+receipt).commit();
                String summary=result.summary()+(saved?"":"\nPhone receipt could not be updated; see the session log.");
                installationMessage(summary);return summary;
            }catch(Exception error){
                if(error instanceof StoreInstaller.RejectedBeforePublication)operationJournal.save(intent.with(StoreOperationState.Phase.REJECTED_BEFORE_PUBLICATION));
                else if(operationJournal.read().phase==StoreOperationState.Phase.PREPARING)operationJournal.save(intent.with(StoreOperationState.Phase.FAILED_BEFORE_EXECUTION));
                session.sessionLog.record("INSTALLATION","Store install / update stopped",receipt+"\n"+error.getClass().getSimpleName()+": "+error.getMessage());
                String message="Installation stopped. "+error.getMessage()+"\nDetails are saved in Activity. No automatic retry or HU restart.";
                installationMessage(message);throw error;
            }
        });
    }
    private void testLiveUnload(){
        if(!mutationAllowed(false))return;
        if(session.busy || !ssh.isEthernetConnection()){show("Connect SSH over ENET before the live unload test.");return;}
        long generation=ssh.generation(),expires=android.os.SystemClock.elapsedRealtime()+60_000;
        new AlertDialog.Builder(this).setTitle("Test live unload of the store?")
            .setMessage("Experimental: HMI may crash or restart. Keep the car parked. Switch iDrive from the store to a stock screen first.\n\nThis sends one stock unload for NpmManager, then observes HMI for 20 seconds. No files are removed, no startup permission is reset and no reload is sent. This build has no re-enable action. The attempt journal blocks repeats; a restart does not erase it. Save the session log afterwards.")
            .setNegativeButton("Cancel",(d,w)->session.sessionLog.record("ACTION","Live unload cancelled",""))
            .setPositiveButton("Test unload once",(d,w)->{
                if(session.busy || generation!=ssh.generation() || !ssh.isEthernetConnection() || android.os.SystemClock.elapsedRealtime()>expires){show("Test confirmation expired or ENET changed. No unload was sent.");return;}
                run(()->{
                    TransportProbeBinary.Verified binary=TransportProbeBinary.load(getAssets().open("store-unload/unload.bin"),getAssets().open("store-unload/metadata.properties"));
                    StoreUnloadProbe.Result result=StoreUnloadProbe.collect(ssh,binary,ManagerSetup.newOperation(),this::show);
                    session.sessionLog.record("LIVE UNLOAD","Store unload test",result.report());
                    if(!result.observationConfirmed())throw new IOException(result.summary());
                    return result.summary()+"\nUse Save session log to export the test result.";
                });
            }).show();
    }
    // NBT-UNUSED: hidden until this mark is removed and a Debug button is added.
    private void listOldVersions(){
        if(!mutationAllowed(false))return;
        if(session.busy || !ssh.isEthernetConnection()){show("Connect SSH over ENET before cleaning up old versions.");return;}
        long generation=ssh.generation();
        java.util.List<String> copies=new java.util.ArrayList<>();
        run(()->{
            copies.addAll(ManagerSetup.listRemoved(ssh));
            return copies.isEmpty()?"No old nbtpm-removed copies found. Nothing was deleted.":copies.size()+" old copies found. Review the list before deleting.";
        },()->{
            if(isDestroyed() || copies.isEmpty())return;
            java.util.List<String> selected=java.util.List.copyOf(copies);
            long expires=android.os.SystemClock.elapsedRealtime()+60_000;
            String message=String.join("\n",selected)+"\n\nDelete these old copies permanently? Current store files, Android Auto and backups from the new updater are excluded.";
            new AlertDialog.Builder(this).setTitle("Clean up old versions?").setMessage(message)
                .setNegativeButton("Cancel",(d,w)->session.sessionLog.record("ACTION","Old version cleanup cancelled",""))
                .setPositiveButton("Delete old copies",(d,w)->{
                    if(session.busy || generation!=ssh.generation() || !ssh.isEthernetConnection() || android.os.SystemClock.elapsedRealtime()>expires){show("Cleanup confirmation expired or ENET changed. List old versions again. Nothing was deleted.");return;}
                    run(()->ManagerSetup.deleteRemoved(ssh,selected));
                }).show();
        });
    }
    private void startSimpleConnect(){
        if(session.busy || ssh.isConnected())return;
        if(host.getText().toString().trim().isEmpty()){if(session.activationConfirmed)findSshForConnect();else prepareUnlock();return;}
        // NBT-UNUSED: manual SSH host, key and custom credentials. The phone connects without these fields.
        if(!validHost(host) || !validPort())return;
        String manual=pin.getText().toString().trim();
        try{if(!manual.isEmpty())Commands.pin(manual);}catch(Exception e){pin.setError(e.getMessage());return;}
        ConnectionDefaults.Credentials credentials;
        try{credentials=ConnectionDefaults.credentials(ui.customCredentials.isChecked(),user.getText().toString().trim(),password.getText().toString());}
        catch(IllegalArgumentException e){show(e.getMessage());return;}
        session.sessionLog.hideSecret(credentials.password());
        password.setText("");
        connectSsh(host.getText().toString().trim(),Integer.parseInt(port.getText().toString().trim()),credentials,manual,legacy.isChecked(),session.unlockGeneration,null);
    }
    private void findSshForConnect(){
        int generation=session.unlockGeneration;
        java.util.List<String> found=new java.util.ArrayList<>();
        run(()->{
            Network network=ethernet();
            LinkProperties links=((ConnectivityManager)getSystemService(CONNECTIVITY_SERVICE)).getLinkProperties(network);
            String hint=getPreferences(MODE_PRIVATE).getString("ssh_hint_address","");
            if(!session.vehicleHintIdentity.isEmpty()&&session.vehicleHintIdentity.equals(getPreferences(MODE_PRIVATE).getString("ssh_hint_vehicle",""))&&!hint.isEmpty()&&AutoDiscovery.isUsableOnLink(java.net.InetAddress.getByName(hint),links)&&!AutoDiscovery.isLocal(hint,links)){
                session.sessionLog.record("DISCOVERY","Checking previously verified HU hint",hint);
                if(AutoDiscovery.hasSshBanner(network,hint,System.nanoTime()+TimeUnit.SECONDS.toNanos(2),m->session.sessionLog.record("DISCOVERY","Known HU probe",m)))found.add(hint);
            }
            if(found.isEmpty())found.addAll(AutoDiscovery.sshHosts(network,links,m->session.sessionLog.record("DISCOVERY","SSH search",m)));
            if(generation!=session.unlockGeneration || !network.equals(ethernet()))throw new IOException("Connection search cancelled or network changed");
            return found.isEmpty()?"No SSH reply over ENET. Use Find car & enable SSH if activation is needed. No login or activation was attempted.":"SSH found. Preparing automatic sign-in...";
        },()->{
            if(generation!=session.unlockGeneration)return;
            if(found.size()==1)connectDiscoveredHost(found.get(0));
            else if(found.size()>1)new AlertDialog.Builder(this).setTitle("Choose your HU SSH address")
                .setItems(found.toArray(new String[0]),(d,i)->{if(generation==session.unlockGeneration)connectDiscoveredHost(found.get(i));})
                .setNegativeButton("Cancel",(cancelDialog,cancelWhich)->session.sessionLog.record("ACTION","Dialog cancelled","")).show();
        });
    }
    private void connectDiscoveredHost(String address){
        String explicitPin=pin.getText().toString();
        setDiscoveredHost(address);pin.setText(explicitPin);startSimpleConnect();
    }
    private void connectSsh(String address,int sshPort,ConnectionDefaults.Credentials credentials,String manual,boolean compatibility,int generation,Network requiredNetwork){
        if(session.busy || generation!=session.unlockGeneration)return;
        SshClient.HostKeyRequired[] challenge={null};Network[] attempted={null};
        String endpoint=address+":"+sshPort;
        run(()->{
            Network selected=ethernet();
            if(requiredNetwork!=null && !selected.equals(requiredNetwork))throw new IOException("Network changed while confirming the SSH key. Connect again.");
            if(generation!=session.unlockGeneration)throw new IOException("Connection cancelled");
            SshHostTrust trust=SshHostTrust.from(endpoint,manual,session.hostTrust.snapshot());
            session.sessionLog.record("CONNECTION","SSH attempt",endpoint+" over ENET; compatibility="+compatibility+"; credentials omitted");
            attempted[0]=selected;session.sshNetwork=selected;
            try{
                ssh.connect((ConnectivityManager)getApplicationContext().getSystemService(CONNECTIVITY_SERVICE),selected,address,sshPort,credentials.username(),credentials.password(),trust,compatibility);
                if(generation!=session.unlockGeneration || !selected.equals(ethernet()))throw new IOException("Connection network changed; no automatic reconnect");
                session.hostTrust.remember(endpoint,ssh.verifiedFingerprint());session.connectionRevision++;
                if(!session.vehicleHintIdentity.isEmpty())getPreferences(MODE_PRIVATE).edit().putString("ssh_hint_vehicle",session.vehicleHintIdentity).putString("ssh_hint_address",address).apply();
                return "Connected over ENET. Ready to install or update the selected store.";
            }catch(SshClient.HostKeyRequired e){challenge[0]=e;session.sshNetwork=null;return "New HU SSH key. Confirm it once to continue; no password was sent.";}
            catch(Exception e){ssh.close();session.sshNetwork=null;throw e;}
        },()->{
            if(generation!=session.unlockGeneration)return;
            if(challenge[0]!=null){
                long expires=android.os.SystemClock.elapsedRealtime()+60_000;
                new AlertDialog.Builder(this).setTitle("Trust this HU SSH key?")
                    .setMessage("Address: "+endpoint+"\nKey: "+challenge[0].fingerprint+"\n\nThis is a first-use trust decision, not independent vehicle identification. Continue only on your car's connection and verify the key separately if uncertain. The app remembers this public key and rejects later changes. Passwords are not saved.")
                    .setNegativeButton("Cancel",(cancelDialog,cancelWhich)->session.sessionLog.record("ACTION","Dialog cancelled","")).setPositiveButton("Remember and connect",(d,w)->{
                        if(android.os.SystemClock.elapsedRealtime()>expires || generation!=session.unlockGeneration){show("Key confirmation expired or connection changed. Connect again.");return;}
                        session.sessionLog.record("TRUST","New key accepted",endpoint+" "+challenge[0].fingerprint);
                        try{session.hostTrust.remember(endpoint,challenge[0].fingerprint);}
                        catch(Exception e){show(e.getMessage());return;}
                        connectSsh(address,sshPort,credentials,manual,compatibility,generation,attempted[0]);
                    }).show();
            }else if(ssh.isConnected()&&getIntent().getBooleanExtra("companion_setup",false))ui.showBluetoothSetup();
        });
    }
    // NBT-UNUSED: hidden until this mark is removed and a Debug button is added.
    private void forgetSavedHost(){
        if(session.busy || ssh.isConnected() || !validHost(host) || !validPort())return;
        String endpoint=host.getText().toString().trim()+":"+Integer.parseInt(port.getText().toString().trim());
        new AlertDialog.Builder(this).setTitle("Forget saved SSH key?")
            .setMessage(endpoint+"\nUse this only after investigating a key change. The next unknown key will require first-use confirmation again.")
            .setNegativeButton("Cancel",(cancelDialog,cancelWhich)->session.sessionLog.record("ACTION","Dialog cancelled","")).setPositiveButton("Forget key",(d,w)->{
                try{session.hostTrust.forget(endpoint);pin.setText("");show("Saved key forgotten for "+endpoint+". Other saved addresses are unchanged.");}
                catch(Exception e){show(e.getMessage());}
            }).show();
    }
    // NBT-UNUSED: hidden until this mark is removed and a Debug button is added.
    private void collectHuReport(){
        if(session.busy || !ssh.isConnected()){show("Connect SSH before collecting a report. No installation is required.");return;}
        session.lastHuReport=null;ui.report(false,"Collecting read-only HU diagnostics...");
        run(()->{
            try{
                String version=getPackageManager().getPackageInfo(getPackageName(),0).versionName;
                HuDiagnosticReport report=HuReportCollector.collect(ssh,version,this::show);
                session.lastHuReport=report;
                runOnUiThread(()->{if(!isDestroyed())ui.report(true,report.summary());});
                return report.summary()+"\n\nChoose Save report JSON to select a destination on your phone. No installation, activation, mount or file-write commands were sent to the HU. The report is not approval to start the store.";
            }catch(Exception e){
                runOnUiThread(()->{if(!isDestroyed())ui.report(false,"Report collection did not finish. No new report is available. Check SSH and try collection again.");});
                throw e;
            }
        });
    }
    private android.util.AtomicFile storeCheckFile(){return new android.util.AtomicFile(new File(getFilesDir(),"store-check.txt"));}
    private void restoreStoreCheck(){
        try(InputStream input=storeCheckFile().openRead()){
            java.io.ByteArrayOutputStream bytes=new java.io.ByteArrayOutputStream();byte[] buffer=new byte[4096];int count;
            while((count=input.read(buffer))!=-1){if(bytes.size()+count>256*1024)throw new IOException("Saved check exceeds limit");bytes.write(buffer,0,count);}
            session.lastStoreCheck=bytes.toByteArray();
            if(session.lastStoreCheck.length>0)ui.storeCheck(true,"A check report from an earlier session is saved on this phone. Run Check store for the current HU and selected kit, or save the previous snapshot below.");
        }catch(IOException ignored){session.lastStoreCheck=null;}
    }
    private void checkStore(){
        if(session.busy || !ssh.isConnected() || session.managerBundle==null){show("Connect SSH and select a store kit before checking the installed store.");return;}
        ManagerBundle.ImportedBundle selected=session.managerBundle;
        ui.storeCheck(false,"Checking the installed store without changes to the HU...");
        run(()->{
            try{
                StoreVerification.Result result=StoreVerification.collect(ssh,selected,session.appVersion,message->runOnUiThread(()->{if(!isDestroyed()){ui.storeCheck(false,message);show(message);}}),true);
                return retainStoreCheck(result);
            }catch(Exception failure){
                runOnUiThread(()->{if(!isDestroyed())ui.storeCheck(session.lastStoreCheck!=null,"Check did not finish. Check SSH and retry. Any previously saved report is an older snapshot; Save session log in Activity for the new error.");});
                throw failure;
            }
        });
    }
    private String retainStoreCheck(StoreVerification.Result result)throws IOException {
        byte[] report=session.sessionLog.redact(result.report()).getBytes(java.nio.charset.StandardCharsets.UTF_8);
        if(report.length>256*1024)throw new IOException("Store check report exceeds limit");
        session.lastStoreCheck=report;
        android.util.AtomicFile file=storeCheckFile();java.io.FileOutputStream destination=null;boolean persisted=false;
        try{destination=file.startWrite();destination.write(report);file.finishWrite(destination);persisted=true;}
        catch(IOException failed){file.failWrite(destination);session.sessionLog.record("STORE CHECK","Private report save failed",failed.getClass().getSimpleName());}
        String summary=result.summary()+"\n\nSnapshot only; check again after reconnecting or making changes."+
                (persisted?"\nReport saved privately on this phone. Use Save check report to export it.":"\nPrivate save failed. Use Save check report now to retain the report.");
        runOnUiThread(()->{if(!isDestroyed())ui.storeCheck(true,summary);});return summary;
    }
    private android.util.AtomicFile recoveryReportFile(){return new android.util.AtomicFile(new File(getFilesDir(),"recovery-check.txt"));}
    private void restoreRecoveryReport(){
        try(InputStream input=recoveryReportFile().openRead();java.io.ByteArrayOutputStream bytes=new java.io.ByteArrayOutputStream()){
            byte[] buffer=new byte[4096];int count;while((count=input.read(buffer))!=-1){if(count>128*1024-bytes.size())throw new IOException("Recovery report exceeds limit");bytes.write(buffer,0,count);}
            if(bytes.size()>0){session.lastRecoveryReport=bytes.toByteArray();ui.recoveryReport(true,"An older recovery diagnostic snapshot is saved on this phone. Check again for the current HU, or export the previous report.");}
        }catch(IOException ignored){session.lastRecoveryReport=null;}
    }
    // NBT-UNUSED: hidden until this mark is removed and a Debug button is added.
    private void checkRecovery(){
        if(session.busy || !ssh.isEthernetConnection()){show("Connect SSH over ENET before checking recovery diagnostics.");return;}
        ui.recoveryReport(false,"Checking the APK-pinned diagnostic executable...");
        run(()->{
            RecoveryProbe.Result result;
            try{
                RecoveryProbeBinary.Verified binary=RecoveryProbeBinary.load(getAssets().open("recovery/probe.bin"),getAssets().open("recovery/metadata.properties"));
                result=RecoveryProbe.collect(ssh,binary,ManagerSetup.newOperation(),session.appVersion,message->runOnUiThread(()->{if(!isDestroyed()){ui.recoveryReport(false,message);show(message);}}));
            }catch(Exception failure){
                session.sessionLog.record("RECOVERY CHECK","Diagnostic did not complete",failure.getClass().getSimpleName()+": "+failure.getMessage());
                result=new RecoveryProbe.Result("Recovery diagnostics did not complete. See the saved report and session log. Nothing was armed or restarted.",
                        "NBT recovery diagnostics\nApp: "+session.appVersion+"\nCollected UTC: "+java.time.Instant.now()+"\nRecovery verified: false\nError: "+failure.getClass().getSimpleName()+": "+failure.getMessage());
            }
            byte[] report=session.sessionLog.redact(result.report()).getBytes(java.nio.charset.StandardCharsets.UTF_8);
            if(report.length>128*1024)throw new IOException("Recovery report exceeds export limit");
            session.lastRecoveryReport=report;
            android.util.AtomicFile file=recoveryReportFile();java.io.FileOutputStream destination=null;boolean saved=false;
            try{destination=file.startWrite();destination.write(report);file.finishWrite(destination);saved=true;}
            catch(IOException failure){file.failWrite(destination);session.sessionLog.record("RECOVERY CHECK","Private phone save failed",failure.getClass().getSimpleName());}
            String summary=result.summary()+"\nSnapshot: "+java.time.Instant.now()+
                    (saved?"\nReport saved privately; use Save recovery report to export.":"\nPrivate save failed; export the report now to retain it.");
            runOnUiThread(()->{if(!isDestroyed())ui.recoveryReport(true,summary);});
            return summary;
        });
    }
    // NBT-UNUSED: hidden until this mark is removed and a Debug button is added.
    private void saveRecoveryReport(){
        if(session.busy || session.lastRecoveryReport==null)return;
        session.pendingRecoveryReport=session.lastRecoveryReport.clone();
        String stamp=java.time.format.DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss").withZone(java.time.ZoneOffset.UTC).format(java.time.Instant.now());
        Intent picker=new Intent(Intent.ACTION_CREATE_DOCUMENT);picker.addCategory(Intent.CATEGORY_OPENABLE);picker.setType("text/plain");picker.putExtra(Intent.EXTRA_TITLE,"nbt-recovery-check-"+stamp+".txt");
        try{startActivityForResult(picker,SAVE_RECOVERY_REPORT);}catch(android.content.ActivityNotFoundException e){session.pendingRecoveryReport=null;show("No document picker available to save the recovery report");}
    }
    // NBT-UNUSED: hidden until this mark is removed and a Debug button is added.
    private void exportPlugins(){
        if(session.busy || !ssh.isEthernetConnection()){show("Connect SSH over ENET before exporting plugins.");return;}
        session.pendingPluginsGeneration=ssh.generation();
        String stamp=java.time.format.DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss").withZone(java.time.ZoneOffset.UTC).format(java.time.Instant.now());
        Intent picker=new Intent(Intent.ACTION_CREATE_DOCUMENT);picker.addCategory(Intent.CATEGORY_OPENABLE);picker.setType("application/zip");
        picker.putExtra(Intent.EXTRA_LOCAL_ONLY,true);picker.putExtra(Intent.EXTRA_TITLE,"nbt-plugins-"+stamp+".zip");
        try{startActivityForResult(picker,SAVE_PLUGIN_ARCHIVE);}catch(android.content.ActivityNotFoundException e){session.pendingPluginsGeneration=-1;show("No document picker available to export plugins");}
    }
    // NBT-UNUSED: hidden until this mark is removed and a Debug button is added.
    private void exportStartupReview(){
        if(session.busy || !ssh.isEthernetConnection()){show("Connect SSH over ENET before exporting startup evidence.");return;}
        session.pendingStartupGeneration=ssh.generation();
        String stamp=java.time.format.DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss").withZone(java.time.ZoneOffset.UTC).format(java.time.Instant.now());
        Intent picker=new Intent(Intent.ACTION_CREATE_DOCUMENT);picker.addCategory(Intent.CATEGORY_OPENABLE);picker.setType("application/zip");
        picker.putExtra(Intent.EXTRA_LOCAL_ONLY,true);picker.putExtra(Intent.EXTRA_TITLE,"nbt-startup-review-"+stamp+".zip");
        try{startActivityForResult(picker,SAVE_STARTUP_REVIEW);}catch(android.content.ActivityNotFoundException e){session.pendingStartupGeneration=-1;show("No document picker available to export startup evidence");}
    }
    // NBT-UNUSED: hidden until this mark is removed and a Debug button is added.
    private void exportFirmwareReview(){
        if(session.busy || !ssh.isEthernetConnection()){show("Connect SSH over ENET before exporting firmware for review.");return;}
        session.pendingFirmwareGeneration=ssh.generation();
        String stamp=java.time.format.DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss").withZone(java.time.ZoneOffset.UTC).format(java.time.Instant.now());
        Intent picker=new Intent(Intent.ACTION_CREATE_DOCUMENT);picker.addCategory(Intent.CATEGORY_OPENABLE);picker.setType("application/zip");
        picker.putExtra(Intent.EXTRA_LOCAL_ONLY,true);picker.putExtra(Intent.EXTRA_TITLE,"nbt-firmware-review-"+stamp+".zip");
        try{startActivityForResult(picker,SAVE_FIRMWARE_REVIEW);}catch(android.content.ActivityNotFoundException e){session.pendingFirmwareGeneration=-1;show("No document picker available to export firmware");}
    }
    private void saveStoreCheck(){
        if(session.busy || session.lastStoreCheck==null)return;
        session.pendingStoreCheck=session.lastStoreCheck.clone();
        String stamp=java.time.format.DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss").withZone(java.time.ZoneOffset.UTC).format(java.time.Instant.now());
        Intent picker=new Intent(Intent.ACTION_CREATE_DOCUMENT);picker.addCategory(Intent.CATEGORY_OPENABLE);picker.setType("text/plain");picker.putExtra(Intent.EXTRA_TITLE,"nbt-store-check-"+stamp+".txt");
        try{startActivityForResult(picker,SAVE_STORE_CHECK);}catch(android.content.ActivityNotFoundException e){session.pendingStoreCheck=null;show("No document picker available to save the check report");}
    }
    // NBT-UNUSED: hidden until this mark is removed and a Debug button is added.
    private void compareHmi(){
        if(session.busy || !ssh.isConnected()){show("Connect SSH before comparing the HMI binary.");return;}
        File plugin=null;
        if(session.managerBundle!=null)for(File file:session.managerBundle.files())if(file.getName().equals("libNpmManager.so"))plugin=file;
        File selected=plugin;
        ui.select(WorkbenchUi.ACTIVITY);
        run(()->HmiBinaryCheck.compare(ssh,selected,this::show));
    }
    // NBT-UNUSED: hidden until this mark is removed and a Debug button is added.
    private void findLauncher(){
        if(session.busy || !ssh.isConnected()){show("Connect SSH before looking for the HMI startup command.");return;}
        ui.select(WorkbenchUi.ACTIVITY);
        run(()->{
            SshClient.Result probe=ssh.execute(BootstrapPreflight.NODE_PROBE,null,15000);
            if(probe.exitCode()!=0)throw new IOException("Could not identify the SSH node");
            boolean remote=QnxReadCommands.throughOmap(BootstrapPreflight.omapCommand(probe.output()));
            SshClient.Result result=ssh.execute(QnxReadCommands.command(remote,QnxReadCommands.Kind.LAUNCHER,0),null,20000);
            if(result.exitCode()!=0)throw new IOException("HMI startup read failed (exit "+result.exitCode()+"). "+result.stderr());
            return result.output();
        });
    }
    // NBT-UNUSED: hidden until this mark is removed and a Debug button is added.
    private void collectStorePlan(){
        if(session.busy || !ssh.isConnected()){show("Connect SSH before collecting the store plan report. No installation is required.");return;}
        session.lastStorePlan=null;ui.storePlan(false,"Collecting the read-only store plan report...");ui.select(WorkbenchUi.ACTIVITY);
        run(()->{
            try{
                String version=getPackageManager().getPackageInfo(getPackageName(),0).versionName;
                StorePlanCollector.Result report=StorePlanCollector.collect(ssh,version,this::show);
                if(report.json.length>256*1024)throw new IOException("Store plan report exceeds the export limit");
                session.lastStorePlan=report.json;
                runOnUiThread(()->{if(!isDestroyed())ui.storePlan(true,report.summary);});
                return report.summary;
            }catch(Exception e){
                runOnUiThread(()->{if(!isDestroyed())ui.storePlan(false,"Store plan report did not finish. No new file is available. Check SSH and try again.");});
                throw e;
            }
        });
    }
    // NBT-UNUSED: hidden until this mark is removed and a Debug button is added.
    private void saveStorePlan(){
        if(session.busy || session.lastStorePlan==null)return;
        session.pendingStorePlan=session.lastStorePlan;
        String stamp=java.time.format.DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss").withZone(java.time.ZoneOffset.UTC).format(java.time.Instant.now());
        Intent picker=new Intent(Intent.ACTION_CREATE_DOCUMENT);picker.addCategory(Intent.CATEGORY_OPENABLE);picker.setType("application/json");picker.putExtra(Intent.EXTRA_TITLE,"nbt-store-plan-"+stamp+".json");
        try{startActivityForResult(picker,SAVE_STORE_PLAN);}catch(android.content.ActivityNotFoundException e){session.pendingStorePlan=null;show("No document picker available to save the store plan report");}
    }
    // NBT-UNUSED: hidden until this mark is removed and a Debug button is added.
    private void saveHuReport(){
        if(session.busy || session.lastHuReport==null)return;
        byte[] data=session.lastHuReport.jsonBytes();
        if(data.length>128*1024){show("Report exceeds the export limit");return;}
        session.pendingReportExport=data;
        String stamp=java.time.format.DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss").withZone(java.time.ZoneOffset.UTC).format(java.time.Instant.now());
        Intent picker=new Intent(Intent.ACTION_CREATE_DOCUMENT);picker.addCategory(Intent.CATEGORY_OPENABLE);picker.setType("application/json");picker.putExtra(Intent.EXTRA_TITLE,"nbt-hu-report-"+stamp+".json");
        try{startActivityForResult(picker,SAVE_HU_REPORT);}catch(android.content.ActivityNotFoundException e){session.pendingReportExport=null;show("No document picker available to save the report");}
    }
    private void selectBundle(ManagerBundle.ImportedBundle bundle){session.managerBundle=bundle;session.selectionRequired=false;session.installationMessage=null;session.installedResult=false;session.alreadyInstalledResult=false;}
    private boolean restoreSelectedKit(Bundle state){
        if(state!=null&&state.getBoolean("selection_required")){session.selectionRequired=true;ui.managerKit(false,"Previous ZIP was rejected. Choose a supported package or the bundled version.");return true;}
        if(state==null||state.getString("kit_directory")==null)return false;
        String directory=state.getString("kit_directory"),digest=state.getString("kit_digest","");
        run(()->{File dir=new File(directory).getCanonicalFile();File cache=getCacheDir().getCanonicalFile(),privateRoot=getDir("companion-store",MODE_PRIVATE).getCanonicalFile();File parent=dir.getParentFile();
            if(!cache.equals(parent)&&!privateRoot.equals(parent))throw new IOException("Saved package is outside private storage");
            if(java.nio.file.Files.isSymbolicLink(new File(directory).toPath()))throw new IOException("Saved package is a link");
            ManagerBundle.ImportedBundle restored=ManagerBundle.restore(dir,digest);StoreKitSupport.require(digest,supportedKit);selectBundle(restored);session.localArchive=state.getBoolean("local_archive",false);session.selectedKitName=state.getString("selected_kit_name","Restored selected package");
            String savedArchive=state.getString("selected_archive");if(savedArchive!=null){File original=new File(savedArchive);if(java.nio.file.Files.isSymbolicLink(original.toPath())||!privateRoot.equals(original.getCanonicalFile().getParentFile()))throw new IOException("Saved archive is outside private storage");try(InputStream input=new java.io.FileInputStream(original)){StorePackageSelection.Selected checked=StorePackageSelection.importZip(input,privateRoot,supportedKit);if(!checked.bundle().digest().equals(digest))throw new IOException("Saved archive differs from the selected kit");session.selectedArchive=checked.archive();}}return "Selected package restored. No connection or installation was repeated.";});return true;
    }
    private boolean loadCompanionArchive(){
        String selected=getIntent().getStringExtra("store_archive_path");if(selected==null)return false;
        session.selectionRequired=true;session.managerBundle=null;ui.managerKit(false,"Checking the store package selected in Settings...");
        run(()->{
            File source=new File(selected),allowed=getDir("companion-store",MODE_PRIVATE).getCanonicalFile();
            if(java.nio.file.Files.isSymbolicLink(source.toPath()) || !allowed.equals(source.getCanonicalFile().getParentFile()) || !source.isFile() || source.length()<1 || source.length()>65L*1024*1024)throw new IOException("Selected store archive is outside the private package folder or unavailable. Return to Settings and choose it again.");
            File destination=new File(getCacheDir(),"manager-kit-"+ManagerSetup.newOperation());
            try(InputStream input=new java.io.FileInputStream(source)){
                StorePackageSelection.Selected chosen=StorePackageSelection.importZip(input,getDir("companion-store",MODE_PRIVATE),supportedKit);session.selectedArchive=chosen.archive();ManagerBundle.ImportedBundle imported=chosen.bundle();StoreKitSupport.require(imported.digest(),supportedKit);selectBundle(imported);session.localArchive=true;session.selectedKitName="Store package from Settings";
                runOnUiThread(()->{if(!isDestroyed()){ui.resetResult();session.installedResult=false;session.alreadyInstalledResult=false;ui.managerKit(true,"Selected in Settings\nKit: "+imported.digest().substring(0,12)+"...\nChecked again before ENET installation.");refresh();}});
                return "Store package from Settings is ready. Connect SSH over ENET, then install. Nothing was sent to the HU.";
            }
        });return true;
    }
    private void loadBundledStore() {
        if(session.busy)return;
        session.selectionRequired=true;session.managerBundle=null;ui.managerKit(false,"Verifying bundled store...");
        run(()->{
            try(InputStream archive=getAssets().open("store/manager.zip");InputStream metadata=getAssets().open("store/metadata.properties")){
                BundledStore.Loaded loaded=BundledStore.load(archive,metadata,getCacheDir());
                StoreKitSupport.require(loaded.bundle().digest(),supportedKit);selectBundle(loaded.bundle());
                try(InputStream original=getAssets().open("store/manager.zip")){session.selectedArchive=StorePackageSelection.importZip(original,getDir("companion-store",MODE_PRIVATE),supportedKit).archive();}
                session.localArchive=false;session.selectedKitName="Bundled store "+loaded.version();
                String details=session.selectedKitName+"\nSelected automatically; checked locally\nKit: "+loaded.bundle().digest().substring(0,12)+"...\nNo download required.";
                runOnUiThread(()->{if(!isDestroyed()){ui.resetResult();session.installedResult=false;session.alreadyInstalledResult=false;ui.managerKit(true,details);refresh();}});
                String previous=getPreferences(MODE_PRIVATE).getString("store_install_receipt","");
                return (previous.isEmpty()?"Bundled store ready. Search for the car to begin.":"Previous installation reference:\n"+previous+"\nNo automatic retry.")+"\n\n"+details+"\nManifest SHA-256: "+loaded.bundle().digest()+"\nNative HMI startup remains restricted by the current firmware policy.";
            }catch(Exception e){
                runOnUiThread(()->{if(!isDestroyed())ui.managerKit(false,"Bundled store could not be verified. Open Activity for details, or choose a trusted local store ZIP.");});
                throw e;
            }
        });
    }
    private void discoverEnetVehicle(boolean offerActivation){
        if(session.busy || ssh.isConnected())return;
        if(offerActivation)session.activationConfirmed=false;
        // NBT-UNUSED: manual diagnostic gateway. The phone discovers the vehicle without it.
        boolean manual=ui.manualGateway.isChecked();String manualAddress=gateway.getText().toString().trim();
        if(manual && !validHost(gateway))return;
        int generation=session.unlockGeneration;
        java.util.List<VehicleDiscovery.Vehicle> vehicles=new java.util.ArrayList<>();Network[] selectedNetwork={null};
        run(()->{
            Network car=ethernet();selectedNetwork[0]=car;
            session.sessionLog.record("ACTIVATION","Identify vehicle before SSH","UDP 6811 / TCP 6801. Port 22 is not scanned.");
            if(manual)vehicles.add(VehicleDiscovery.query(car,manualAddress));
            else{
                LinkProperties links=((ConnectivityManager)getSystemService(CONNECTIVITY_SERVICE)).getLinkProperties(car);
                vehicles.addAll(AutoDiscovery.vehicles(car,links,message->{
                    if(generation!=session.unlockGeneration)throw new java.util.concurrent.CancellationException("Vehicle search cancelled");
                    runOnUiThread(()->{if(!isDestroyed() && generation==session.unlockGeneration)show(message);});
                }));
            }
            if(generation!=session.unlockGeneration || !car.equals(ethernet()))throw new IOException("Vehicle discovery cancelled or ENET changed");
            return vehicles.isEmpty()?"No complete vehicle identity received over ENET. SSH does not need to be enabled for this search. No activation or SSH scan was attempted. Check the ENET connection and ignition, then save the session log.":"Vehicle identification complete. Confirm the selected vehicle to enable SSH; its SSH address is not required.";
        },()->{
            if(generation!=session.unlockGeneration || vehicles.isEmpty())return;
            java.util.function.Consumer<VehicleDiscovery.Vehicle> choose=vehicle->{
                if(generation!=session.unlockGeneration)return;
                setDiscoveredVehicle(vehicle);
                if(offerActivation)confirmUnlock(selectedNetwork[0],vehicle);
            };
            if(vehicles.size()==1)choose.accept(vehicles.get(0));
            else{
                String[] labels=new String[vehicles.size()];
                for(int i=0;i<labels.length;i++)labels[i]=vehicles.get(i).vin()+" | "+vehicles.get(i).gateway()+" | diag "+vehicles.get(i).diag();
                new AlertDialog.Builder(this).setTitle("Choose your vehicle").setItems(labels,(dialog,index)->choose.accept(vehicles.get(index)))
                    .setNegativeButton("Cancel",(dialog,which)->session.sessionLog.record("ACTION","Vehicle selection cancelled","")).show();
            }
        });
    }
    private void setDiscoveredHost(String address) {
        if(!address.equals(host.getText().toString().trim())) pin.setText("");
        host.setText(address); port.setText("22");
    }
    private static String hexIdentity(String value)throws Exception{StringBuilder out=new StringBuilder();for(byte b:java.security.MessageDigest.getInstance("SHA-256").digest(value.getBytes(java.nio.charset.StandardCharsets.US_ASCII)))out.append(String.format(java.util.Locale.ROOT,"%02x",b&255));return out.toString();}
    private void setDiscoveredVehicle(VehicleDiscovery.Vehicle vehicle) {
        session.sessionLog.hideSecret(vehicle.vin());session.sessionLog.hideSecret(vehicle.mac());
        try{session.vehicleHintIdentity=hexIdentity(vehicle.vin()+"\n"+vehicle.mac());}catch(Exception invalid){session.vehicleHintIdentity="";}
        gateway.setText(vehicle.gateway());
        ui.detected.setText("Vehicle: "+vehicle.vin()+"\nGateway: "+vehicle.gateway());
    }
    private boolean validHost(EditText field) {
        try { Commands.host(field.getText().toString().trim()); field.setError(null); return true; }
        catch(Exception e) { field.setError(e.getMessage()); field.requestFocus(); return false; }
    }
    private boolean validPort() {
        try { int value=Integer.parseInt(port.getText().toString().trim()); if(value<1||value>65535) throw new NumberFormatException(); return true; }
        catch(NumberFormatException e) { port.setError("Use a port from 1 to 65535"); port.requestFocus(); return false; }
    }
    private void diagnostic(String command) { run(() -> QnxDiagnostics.run(ssh,command)); }
    private void refresh() { if(ui!=null){ui.update(session.busy,ssh.isConnected(),session.unlocking);ui.operationState(operationJournal.read());} }
    private String targetKey(){return ssh.verifiedEndpoint()+"|"+ssh.verifiedFingerprint();}
    private boolean mutationAllowed(boolean manual){StoreOperationState s=operationJournal.read();if(s.blocksInstall()&&!(manual&&s.phase==StoreOperationState.Phase.FILES_CHECKED_START_UNKNOWN&&session.managerBundle!=null&&s.kit.equals(session.managerBundle.digest())&&s.target.equals(targetKey()))){show("Previous operation needs a read-only check. No new mutation was sent.");return false;}return true;}
    private void reconcileOperation(){reconcileOperation(false);}
    private void reconcileOperation(boolean sameVehicleConfirmed){
        StoreOperationState receipt=operationJournal.read();
        if(session.busy||!ssh.isEthernetConnection()||session.managerBundle==null){show("Connect the HU and choose the original package before checking.");return;}
        if(!receipt.blocksInstall()&&receipt.phase!=StoreOperationState.Phase.REJECTED_BEFORE_PUBLICATION&&receipt.phase!=StoreOperationState.Phase.BASELINE_INTACT){checkStore();return;}
        ManagerBundle.ImportedBundle kit=session.managerBundle;String currentTarget=targetKey();long generation=ssh.generation();
        session.sessionLog.record("REVIEW","Phone operation identity","phase="+receipt.phase+" operation="+receipt.operation+" kit_match="+receipt.kit.equals(kit.digest())+" target_match="+receipt.target.equals(currentTarget)+" key_match="+StoreReviewTarget.sameKey(receipt.target,currentTarget)+" same_vehicle_confirmed="+sameVehicleConfirmed);
        if(StoreReviewTarget.identified(receipt)&&receipt.kit.equals(kit.digest())&&!receipt.target.startsWith("BT:")&&!StoreReviewTarget.canAssociate(receipt,currentTarget,sameVehicleConfirmed)){
            new AlertDialog.Builder(this).setTitle("Review on the same vehicle?")
                .setMessage((receipt.target.equals("LEGACY-UNBOUND")?"An older app version saved the operation ID and package but omitted the SSH identity. ":"The SSH entry differs from the one saved for the previous operation. ")+"NBT Evo can expose hu-jacinto and hu-omap through different addresses and keys.\n\nContinue only if this ENET cable is connected to the same vehicle. The app will read all installed files and transaction records. A matching kit reference alone will not unlock installation. Original phone and HU records are retained.")
                .setNegativeButton("Read report only",(d,w)->collectUnassociatedReview(receipt,kit))
                .setPositiveButton("Same vehicle - check",(d,w)->{if(generation==ssh.generation()&&currentTarget.equals(targetKey()))reconcileOperation(true);else show("SSH changed. Start the review again.");}).show();return;
        }
        if(!StoreReviewTarget.identified(receipt)||!receipt.kit.equals(kit.digest())||receipt.target.startsWith("BT:")){collectUnassociatedReview(receipt,kit);return;}
        run(()->{
            StoreVerification.Result check=StoreVerification.collect(ssh,kit,session.appVersion,this::show);
            SshClient.Result node=ssh.execute(BootstrapPreflight.NODE_PROBE,null,15000);if(node.exitCode()!=0)throw new IOException("Cannot identify reconciliation node");
            boolean remote=QnxReadCommands.throughOmap(BootstrapPreflight.omapCommand(node.output()));
            SshClient.Result artifacts=ssh.execute(QnxReadCommands.operationArtifacts(remote,receipt.operation,receipt.kit),null,15000);
            String report=retainStoreCheck(new StoreVerification.Result(check.summary(),check.report()+"\n--- ORIGINAL OPERATION ARTIFACTS ---\n"+artifacts.output()+"\n"+artifacts.stderr(),check.filesConfirmed(),check.kitState(),check.recoveryClear(),check.history()));
            if(generation!=ssh.generation()||!currentTarget.equals(targetKey()))throw new IOException("SSH changed; review cannot update the receipt");
            boolean association=StoreReviewTarget.canAssociate(receipt,currentTarget,sameVehicleConfirmed);
            boolean baseline=association&&artifacts.exitCode()==0&&StoreHistory.baselineBeforePublication(check,artifacts.output(),receipt);
            boolean current=association&&check.filesConfirmed();
            if(baseline||current)operationJournal.saveReview(receipt,new StoreOperationState(baseline?StoreOperationState.Phase.BASELINE_INTACT:StoreOperationState.Phase.FILES_CHECKED_START_UNKNOWN,receipt.operation,receipt.kit,currentTarget));
            String outcome=baseline?"The exact predecessor and prior trial/unload identity are intact; this operation has no publication artifacts. Install / update is available for a new explicit native precheck. Historical records remain.":current?"Current files are confirmed. Startup remains unknown. Open More store actions for the separate guarded start; no launch was repeated.":"Review could not resolve the previous operation. Diagnostics and the Bluetooth agent remain available. Save this report; installation stays blocked.";
            installationMessage(outcome);return report+"\n\n"+outcome;
        });
    }
    private void collectUnassociatedReview(StoreOperationState receipt,ManagerBundle.ImportedBundle kit){
        run(()->{StoreVerification.Result check=StoreVerification.collect(ssh,kit,session.appVersion,this::show);String report=retainStoreCheck(check);String reason=!StoreReviewTarget.identified(receipt)?"The old phone receipt has no recoverable operation ID.":!receipt.kit.equals(kit.digest())?"Choose the original package to reconcile this operation.":"Review this Bluetooth operation through its original session.";installationMessage(reason+" A read-only HU report was collected. Diagnostics and the Bluetooth agent remain available; no operation was cleared.");return report+"\n\n"+reason;});
    }
    private void cancelUnlock() { synchronized(session){session.unlockGeneration++; UnlockSession active=session.activeUnlock; if(active!=null)active.close();} }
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
        session.sessionLog.record("ACTIVATION","HTTP proxy selected",host+":"+port);
        return new String[]{host,Integer.toString(port)};
    }
    private void prepareUnlock() {
        discoverEnetVehicle(true);
    }
    private void confirmUnlock(Network car,VehicleDiscovery.Vehicle selected){
        long expires=android.os.SystemClock.elapsedRealtime()+60000,confirmation=++session.confirmationGeneration;int generation=session.unlockGeneration;
        new AlertDialog.Builder(this).setTitle("Connect to this vehicle")
            .setMessage("VIN: "+selected.vin()+"\nDiagnostic gateway: "+selected.gateway()+"\n\nUse existing SSH access if it is already enabled. Enable access only if needed. Confirm this is your vehicle, parked with stable power. The third-party service pretzel.bavarian-aa.uk receives VIN, MAC, diagnostic address and diagnostic traffic, and sends filtered commands to the vehicle. Cancellation cannot undo commands already sent.")
            .setNegativeButton("Cancel",(dialog,which)->session.sessionLog.record("ACTION","SSH activation cancelled before relay",""))
            .setPositiveButton("Use existing access",(dialog,which)->{
                if(confirmation!=session.confirmationGeneration||generation!=session.unlockGeneration||android.os.SystemClock.elapsedRealtime()>expires){show("Vehicle confirmation expired. Identify the vehicle again.");return;}
                session.confirmationGeneration++;
                session.sessionLog.record("ACTION","Use existing SSH without activation","");findSshForConnect();
            })
            .setNeutralButton("Enable SSH",(dialog,which)->{
                if(confirmation!=session.confirmationGeneration||android.os.SystemClock.elapsedRealtime()>expires || generation!=session.unlockGeneration){show("Confirmation expired or connection changed. Identify the vehicle again.");return;}
                session.confirmationGeneration++;
                final String relayProxyHost; final int relayProxyPort;
                try{String[] proxy=relayProxy(); relayProxyHost=proxy[0]; relayProxyPort=Integer.parseInt(proxy[1]);}
                catch(Exception invalid){show(invalid.getMessage());return;}
                session.unlocking=true;
                run(()->{
                    if(!car.equals(ethernet()))throw new IOException("ENET changed; identify the vehicle again");
                    Network online=internet();
                    if(!selected.equals(VehicleDiscovery.query(car,selected.gateway())))throw new IOException("Vehicle identity changed before activation");
                    UnlockSession unlock=new UnlockSession();
                    synchronized(session){if(generation!=session.unlockGeneration || Thread.currentThread().isInterrupted())throw new IOException("SSH activation cancelled");session.activeUnlock=unlock;}
                    session.sessionLog.record("ACTIVATION","Relay starting",selected.gateway()+":6801; no port-22 discovery has run");
                    try{
                        String result=unlock.enable(car,online,selected.gateway(),selected.diag(),selected.mac(),selected.vin(),message->{
                            session.sessionLog.record("ACTIVATION","Provider progress",message);
                            if(session.activeUnlock==unlock)show(message);
                        },relayProxyHost,relayProxyPort);
                    session.activationConfirmed=true;return result;
                    }finally{unlock.close();session.activeUnlock=null;}
                },()->{
                    if(generation!=session.unlockGeneration)return;
                    session.activationConfirmed=true;
                    session.sessionLog.record("ACTIVATION","Provider success; now locate SSH","No automatic activation retry");
                    findSshAfterActivation(car,selected,generation);
                });
            }).show();
    }
    private void findSshAfterActivation(Network car,VehicleDiscovery.Vehicle selected,int generation){
        java.util.List<String> found=new java.util.ArrayList<>();
        run(()->{
            if(generation!=session.unlockGeneration || !car.equals(ethernet()))throw new IOException("ENET changed after activation; no retry");
            LinkProperties links=((ConnectivityManager)getSystemService(CONNECTIVITY_SERVICE)).getLinkProperties(car);
            session.sessionLog.record("ACTIVATION","Post-activation SSH discovery","Diagnostic gateway: "+selected.gateway());
            found.addAll(AutoDiscovery.sshAfterActivation(car,links,selected.gateway(),session.activationConfirmed,message->{
                if(generation!=session.unlockGeneration)throw new java.util.concurrent.CancellationException("Post-activation search cancelled");
                runOnUiThread(()->{if(!isDestroyed() && generation==session.unlockGeneration)show(message);});
            }));
            if(generation!=session.unlockGeneration || !car.equals(ethernet()))throw new IOException("ENET changed during SSH discovery");
            return found.isEmpty()?"Provider confirmed activation, but no SSH banner was found yet. Use Find already enabled SSH to recheck; activation will not be repeated automatically. Save the session log if access remains unavailable.":"SSH is available. Connecting with the standard NBT credentials...";
        },()->{
            if(generation!=session.unlockGeneration)return;
            if(found.size()==1)connectDiscoveredHost(found.get(0));
            else if(found.size()>1)new AlertDialog.Builder(this).setTitle("Choose the HU SSH address").setItems(found.toArray(new String[0]),(dialog,index)->{if(generation==session.unlockGeneration)connectDiscoveredHost(found.get(index));})
                .setNegativeButton("Cancel",(dialog,which)->session.sessionLog.record("ACTION","SSH selection cancelled","")).show();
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
        if(session.busy){show("An operation is running");return;}
        pauseLiveCheck();session.busy=true;refresh();renderPendingEthernet("Paused during operation");
        String phoneOperation=ManagerSetup.newOperation();long started=System.nanoTime();session.sessionLog.record("OPERATION","Started","id="+phoneOperation+" action="+session.actionLabel);
        final boolean unlockJob=session.unlocking;final int generation=session.unlockGeneration;
        session.task.start(session.actionLabel,()->{
            try{
                String result=job.call();session.sessionLog.record("OPERATION","Completed","id="+phoneOperation+"\nDuration ms: "+TimeUnit.NANOSECONDS.toMillis(System.nanoTime()-started)+"\nResult:\n"+String.valueOf(result));
                return unlockJob&&generation!=session.unlockGeneration?"Activation cancelled. Commands already sent cannot be undone; no automatic retry.":result;
            }catch(Exception error){session.sessionLog.record("OPERATION","Failed","id="+phoneOperation+"\nDuration ms: "+TimeUnit.NANOSECONDS.toMillis(System.nanoTime()-started)+"\n"+error.getClass().getSimpleName()+": "+error.getMessage());session.sessionLog.record("ERROR","Operation failed",exceptionDetail(error));throw new IOException(error.getMessage()+cleanupWarning(error),error);}
        },onSuccess);
    }
    private void afterIdle(){
        if(!foreground||isDestroyed()||isFinishing()||session.busy||!ssh.isEthernetConnection())return;
        if(pendingReview&&session.managerBundle!=null&&!session.selectionRequired){pendingReview=false;reconcileOperation();return;}
        if(entryPage!=WorkbenchUi.INSTALL||session.installedProbeGeneration==ssh.generation()||session.resultGeneration==ssh.generation()&&(session.installedResult||session.alreadyInstalledResult))return;
        long generation=ssh.generation();session.installedProbeGeneration=generation;session.actionLabel="Read installed kit reference";
        run(()->{
            try{
                SshClient.Result node=ssh.execute(BootstrapPreflight.NODE_PROBE,null,10000);
                if(node.exitCode()!=0)throw new IOException("HU node could not be identified");
                boolean remote=QnxReadCommands.throughOmap(BootstrapPreflight.omapCommand(node.output()));
                java.io.ByteArrayOutputStream bytes=new java.io.ByteArrayOutputStream();
                SshClient.Result reply=ssh.streamRead(QnxReadCommands.command(remote,QnxReadCommands.Kind.INSTALLED_FILE,8),bytes,32769,10000);
                if(generation!=ssh.generation())throw new IOException("ENET changed while reading the kit reference");
                StoreReference.Result reference=StoreReference.identify(reply.exitCode(),bytes.toByteArray(),supportedKit);
                session.installedKit=reference.state();session.installedLabel=reference.label();
                return reference.label()+". This read does not verify other files or approve startup.";
            }catch(Exception failure){
                session.installedKit="UNKNOWN";session.installedLabel="On HU: reference unavailable ? native checks still required";
                session.sessionLog.record("STORE","Kit reference unavailable",failure.getClass().getSimpleName()+": "+failure.getMessage());return session.installedLabel;
            }
        });
    }
    private void renderTask(RetainedTask.Snapshot task){
        session.busy=task.busy();if(!task.busy())session.unlocking=false;
        refresh();restoreSessionView();
        if(task.message()!=null&&!task.message().isEmpty())ui.message(task.message());
        if(!task.busy()&&foreground){requestLiveCheck();liveHandler.post(this::afterIdle);}
    }
    private void restoreSessionView(){
        ui.installedKit(session.installedKit,ssh.isConnected()?session.installedLabel:"On HU: connect to read the kit reference");
        if(session.managerBundle!=null)ui.managerKit(supportedKit.equals(session.managerBundle.digest()),session.selectedKitName+"\nSupported package: "+session.managerBundle.digest().substring(0,12));
        if(session.lastHuReport!=null)ui.report(true,session.lastHuReport.summary());
        if(session.lastStoreCheck!=null)ui.storeCheck(true,"Saved read-only check available. Run again for the current HU.");
        ui.installationStatus(session.installationMessageGeneration==ssh.generation()?session.installationMessage:null);
        ui.operationState(operationJournal.read());boolean same=ssh.isConnected()&&session.resultGeneration==ssh.generation()&&session.resultTarget.equals(targetKey());ui.completed(same&&session.installedResult,same&&session.alreadyInstalledResult);
    }
    private void installationMessage(String text){session.installationMessage=text;session.installationMessageGeneration=ssh.generation();session.task.message(text);}
    private void show(String text){if(session.sessionLog!=null)session.sessionLog.record("UI","Message",text);session.task.message(text);}
    @Override public Object onRetainNonConfigurationInstance(){saveNavigation();return session;}
    private void saveNavigation(){session.page=ui.selectedPage();session.navigation=ui.saveNavigation();}
    @Override protected void onSaveInstanceState(Bundle state){saveNavigation();if(session.selectedArchive!=null)state.putString("selected_archive",session.selectedArchive.getAbsolutePath());state.putBoolean("local_archive",session.localArchive);state.putString("selected_kit_name",session.selectedKitName);state.putBoolean("pending_review",pendingReview);state.putInt("workbench_page",session.page);state.putBundle("navigation",session.navigation);state.putBoolean("selection_required",session.selectionRequired);if(session.managerBundle!=null){state.putString("kit_directory",session.managerBundle.directory().getAbsolutePath());state.putString("kit_digest",session.managerBundle.digest());}super.onSaveInstanceState(state);}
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
    // NBT-UNUSED: hidden until this mark is removed and a Debug button is added.
    private void collectHuNetwork(){
        if(session.busy || !ssh.isConnected()){show("Connect existing SSH over ENET first. This collector never enables SSH or changes networking.");return;}
        int generation=session.unlockGeneration;
        run(()->{
            HuNetworkCollector.collect(ssh,session.appVersion,()->generation==session.unlockGeneration && !isDestroyed(),this::show,
                (key,snapshot)->session.enetEvidence.add(key,session.sessionLog.redact(snapshot)));
            return "HU network snapshots saved privately, including unavailable checks and exit codes. No configuration, firewall, processes or files on the HU were changed. Choose Save ENET report to export the snapshots with the current Ethernet status.";
        },()->ui.enetReport(session.enetEvidence.ready(),"HU network evidence captured. Missing tools and failed commands remain visible in the report."));
    }
    // NBT-UNUSED: hidden until this mark is removed and a Debug button is added.
    private void saveEnetReport(){
        if(session.busy)return;
        session.enetEvidence.add("ethernet",session.sessionLog.redact(liveText));
        session.pendingEnetExport=session.enetEvidence.bytes();
        String stamp=java.time.format.DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss").withZone(java.time.ZoneOffset.UTC).format(java.time.Instant.now());
        Intent picker=new Intent(Intent.ACTION_CREATE_DOCUMENT);picker.addCategory(Intent.CATEGORY_OPENABLE);picker.setType("text/plain");picker.putExtra(Intent.EXTRA_TITLE,"nbt-enet-"+stamp+".txt");
        try{startActivityForResult(picker,SAVE_ENET);}catch(android.content.ActivityNotFoundException e){session.pendingEnetExport=null;show("No document picker available to save the ENET report");}
    }
    private void saveSessionLog(){
        if(session.busy)return;
        session.sessionLog.record("EXPORT","Session log requested","");session.pendingLogExport=session.sessionLog.bytes();
        if(session.pendingLogExport.length>SessionLog.MAX_EXPORT){session.pendingLogExport=null;show("Session log exceeds export limit");return;}
        String stamp=java.time.format.DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss").withZone(java.time.ZoneOffset.UTC).format(java.time.Instant.now());
        Intent picker=new Intent(Intent.ACTION_CREATE_DOCUMENT);picker.addCategory(Intent.CATEGORY_OPENABLE);picker.setType("text/plain");picker.putExtra(Intent.EXTRA_TITLE,"nbt-session-"+stamp+".log");
        try{startActivityForResult(picker,SAVE_SESSION_LOG);}catch(android.content.ActivityNotFoundException e){session.pendingLogExport=null;show("No document picker available to save the log");}
    }
    @Override protected void onActivityResult(int request,int result,Intent data){
        super.onActivityResult(request,result,data);
        if(request==SAVE_RECOVERY_REPORT){
            byte[] snapshot=session.pendingRecoveryReport;session.pendingRecoveryReport=null;
            if(result!=RESULT_OK || data==null || data.getData()==null)return;
            if(snapshot==null){show("Export snapshot was lost after recreation. The private recovery report remains available; save again.");return;}
            Uri target=data.getData();if(!"content".equals(target.getScheme())){show("Expected Android's document picker destination");return;}
            run(()->{try(java.io.OutputStream out=getContentResolver().openOutputStream(target,"wt")){if(out==null)throw new IOException("Cannot open report destination");out.write(snapshot);out.flush();}return "Recovery report saved. Nothing was sent automatically. Startup and automatic recovery remain unverified.";});return;
        }
        if(request==SAVE_PLUGIN_ARCHIVE){
            long generation=session.pendingPluginsGeneration;session.pendingPluginsGeneration=-1;
            if(result!=RESULT_OK || data==null || data.getData()==null)return;
            if(session.busy || generation<0 || generation!=ssh.generation() || !ssh.isEthernetConnection()){
                show("Plugin export request expired or SSH changed. Select Export all plugins ZIP again. The document may be empty.");return;
            }
            Uri target=data.getData();if(!"content".equals(target.getScheme())){show("Expected Android's document picker destination");return;}
            ui.select(WorkbenchUi.ACTIVITY);
            run(()->{
                try(java.io.OutputStream out=getContentResolver().openOutputStream(target,"wt")){
                    if(out==null)throw new IOException("Cannot open plugin archive destination");
                    return PluginArchive.write(ssh,generation,out,session.appVersion,this::show);
                }catch(Exception failure){
                    throw new IOException("Plugin export did not complete. The selected ZIP may be partial; do not use it. Keep the session log. "+failure.getMessage(),failure);
                }
            });return;
        }
        if(request==SAVE_STARTUP_REVIEW){
            long generation=session.pendingStartupGeneration;session.pendingStartupGeneration=-1;
            if(result!=RESULT_OK || data==null || data.getData()==null)return;
            if(generation<0 || generation!=ssh.generation() || !ssh.isEthernetConnection()){
                show("Startup export request expired or SSH changed. Select Export startup review ZIP again. The document may be empty.");return;
            }
            Uri target=data.getData();if(!"content".equals(target.getScheme())){show("Expected Android's document picker destination");return;}
            run(()->{
                try(java.io.OutputStream out=getContentResolver().openOutputStream(target,"wt")){
                    if(out==null)throw new IOException("Cannot open startup archive destination");
                    return StartupReviewArchive.write(ssh,generation,out,session.appVersion,this::show,session.sessionLog::redact);
                }catch(Exception failure){
                    throw new IOException("Startup export did not complete. The selected ZIP may be partial; do not use it. Keep the session log. "+failure.getClass().getSimpleName(),failure);
                }
            });return;
        }
        if(request==SAVE_FIRMWARE_REVIEW){
            long generation=session.pendingFirmwareGeneration;session.pendingFirmwareGeneration=-1;
            if(result!=RESULT_OK || data==null || data.getData()==null)return;
            if(generation<0 || generation!=ssh.generation() || !ssh.isEthernetConnection()){
                show("Firmware export request expired or SSH changed. Reconnect and select Export firmware review ZIP again. No firmware was read; the selected document may be empty.");return;
            }
            Uri target=data.getData();if(!"content".equals(target.getScheme())){show("Expected a destination from Android's document picker");return;}
            run(()->{
                try(java.io.OutputStream out=getContentResolver().openOutputStream(target,"wt")){
                    if(out==null)throw new IOException("Cannot open firmware archive destination");
                    return FirmwareReviewArchive.write(ssh,generation,out,session.appVersion,this::show);
                }catch(Exception failure){
                    throw new IOException("Firmware export did not complete. The selected ZIP may be partial; do not use it. Check ENET and phone storage before retrying. "+failure.getClass().getSimpleName(),failure);
                }
            });return;
        }
        if(request==SAVE_STORE_CHECK){
            byte[] snapshot=session.pendingStoreCheck;session.pendingStoreCheck=null;
            if(result!=RESULT_OK || data==null || data.getData()==null)return;
            if(snapshot==null){show("Export snapshot was lost after screen recreation. The private report remains available; save it again.");return;}
            Uri target=data.getData();if(!"content".equals(target.getScheme())){show("Expected a destination from Android's document picker");return;}
            run(()->{try(java.io.OutputStream out=getContentResolver().openOutputStream(target,"wt")){if(out==null)throw new IOException("Cannot open report destination");out.write(snapshot);out.flush();}return "Store check report saved. Nothing was sent automatically. Review addresses and redacted remote output before sharing.";});return;
        }
        if(request==SAVE_ENET){
            byte[] snapshot=session.pendingEnetExport;session.pendingEnetExport=null;
            if(result!=RESULT_OK || data==null || data.getData()==null)return;
            if(snapshot==null){show("Export snapshot was lost after screen recreation. The private ENET snapshots remain available; save again.");return;}
            Uri target=data.getData();if(!"content".equals(target.getScheme())){show("Expected a destination from Android's document picker");return;}
            run(()->{try(java.io.OutputStream out=getContentResolver().openOutputStream(target,"wt")){if(out==null)throw new IOException("Cannot open report destination");out.write(snapshot);out.flush();}return "ENET report saved. Nothing was sent automatically. Review addresses and redacted remote output before sharing.";});return;
        }
        if(request==SAVE_SESSION_LOG){
            byte[] snapshot=session.pendingLogExport;session.pendingLogExport=null;
            if(result!=RESULT_OK || data==null || data.getData()==null){session.sessionLog.record("EXPORT","Session log export cancelled","");return;}
            if(snapshot==null){show("The export snapshot was lost after activity recreation. The private phone log remains available; save it again.");return;}
            Uri target=data.getData();if(!"content".equals(target.getScheme())){show("Expected a destination from Android's document picker");return;}
            run(()->{try(java.io.OutputStream output=getContentResolver().openOutputStream(target,"wt")){if(output==null)throw new IOException("Cannot open log destination");output.write(snapshot);output.flush();}return "Session log saved to the file you selected. Nothing was sent automatically.";});return;
        }
        if(request==SAVE_STORE_PLAN){
            byte[] snapshot=session.pendingStorePlan;session.pendingStorePlan=null;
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
            byte[] snapshot=session.pendingReportExport;session.pendingReportExport=null;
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
        session.selectionRequired=true;session.managerBundle=null;ui.managerKit(false,"Checking local store ZIP...");
        run(()->{
            java.io.File destination=new java.io.File(getCacheDir(),"manager-kit-"+ManagerSetup.newOperation());
            try(InputStream input=getContentResolver().openInputStream(selected)){
                if(input==null)throw new IOException("Cannot open store ZIP");
                StorePackageSelection.Selected chosen=StorePackageSelection.importZip(input,getDir("companion-store",MODE_PRIVATE),supportedKit);session.selectedArchive=chosen.archive();ManagerBundle.ImportedBundle imported=chosen.bundle();StoreKitSupport.require(imported.digest(),supportedKit);selectBundle(imported);session.localArchive=true;session.selectedKitName="Local store ZIP";
                runOnUiThread(()->{if(!isDestroyed()){ui.resetResult();session.installedResult=false;session.alreadyInstalledResult=false;ui.managerKit(true,"Local store ZIP selected\nKit: "+imported.digest().substring(0,12)+"...\nValidated locally. Nothing sent to the HU.");refresh();}});
                return imported.summary()+"\n\nLocal ZIP selected instead of the bundled version. Continue to Install when SSH is connected.";
            }catch(Exception e){
                runOnUiThread(()->{if(!isDestroyed())ui.managerKit(false,"Local ZIP validation failed. Select another store ZIP or use the bundled version.");});
                throw e;
            }
        });
    }
    private void openTetherSettings(){
        if(session.busy)return;
        String[] actions={"android.settings.TETHER_SETTINGS","com.android.settings.TETHER_SETTINGS",android.provider.Settings.ACTION_WIRELESS_SETTINGS,android.provider.Settings.ACTION_SETTINGS};
        for(String action:actions){
            try{
                Intent settings=new Intent(action);settings.putExtra(":settings:fragment_args_key","enable_ethernet_tethering");
                startActivity(settings);session.sessionLog.record("SETTINGS","Opened Ethernet tethering settings",action);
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
        if(session.busy){renderPendingEthernet("Paused during operation");return;}
        renderPendingEthernet("Checking...");liveHandler.postDelayed(liveTick,300);
    }
    private void renderPendingEthernet(String state){
        String link,detail;
        try{
            ConnectivityManager cm=(ConnectivityManager)getSystemService(CONNECTIVITY_SERVICE);Network network=EthernetAccess.select(cm);
            EthernetAccess.require(cm,network);link="Connected";detail=EthernetAccess.signature(cm.getLinkProperties(network));ui.ethernetReady(true);
        }catch(Exception e){link=EthernetAccess.adapters().isEmpty()?"Not connected":"Waiting for Ethernet / IPv4";detail=e.getMessage();ui.ethernetReady(false);}
        liveEthernetLabel=link;ui.liveEthernet(link,state,state,detail);
        liveText="Captured UTC: "+java.time.Instant.now()+"\nApp: "+session.appVersion+"\nEthernet: "+link+"\nCar: "+state+"\nHU: "+state+"\n"+detail+"\n";
        ui.enetReport(true,"Save the latest ENET status and any previously collected HU network snapshots. Capture times may differ.");
    }
    private void checkEthernetLive(){
        if(!foreground || isDestroyed() || session.busy || liveChecking)return;
        liveChecking=true;long epoch=liveEpoch;EthernetProbe probe=new EthernetProbe();liveProbe=probe;
        worker.execute(()->{
            EthernetProbe.Result result=null;String problem=null;
            try{result=probe.check((ConnectivityManager)getSystemService(CONNECTIVITY_SERVICE));}
            catch(Exception e){problem=e.getClass().getSimpleName()+": "+e.getMessage();}
            finally{probe.close();}
            EthernetProbe.Result snapshot=result;String error=problem;
            runOnUiThread(()->{
                if(liveProbe==probe)liveProbe=null;
                if(isDestroyed() || !foreground || epoch!=liveEpoch || session.busy)return;
                liveChecking=false;
                boolean valid=snapshot!=null;
                if(valid)try{
                    ConnectivityManager cm=(ConnectivityManager)getSystemService(CONNECTIVITY_SERVICE);EthernetAccess.require(cm,snapshot.network());
                    valid=snapshot.signature().equals(EthernetAccess.signature(cm.getLinkProperties(snapshot.network())));
                }catch(Exception e){valid=false;}
                if(valid){
                    ui.ethernetReady(true);ui.liveEthernet(snapshot.ethernet(),snapshot.car(),snapshot.hu(),snapshot.signature()+"\nChecked: "+snapshot.capturedAt()+"\nSSH: "+(ssh.isConnected()?"connected":"not connected"));
                    liveText="App: "+session.appVersion+"\n"+snapshot.text();
                }else{
                    renderPendingEthernet("Not confirmed");liveText+="Check result: "+(error==null?"Ethernet changed; stale result discarded":error)+"\n";
                    ui.liveEthernet(liveEthernetLabel,"Not confirmed","Not confirmed",liveText);
                }
                String state=valid?snapshot.ethernet()+"; "+snapshot.car()+"; "+snapshot.hu():String.valueOf(error);
                if(!state.equals(lastLiveLog)){session.sessionLog.record("ENET","Live connection status",liveText);lastLiveLog=state;}
                liveHandler.postDelayed(liveTick,5000);
            });
        });
    }
    private void ethernetChanged(Network network,boolean lost){
        runOnUiThread(()->{
            if(isDestroyed())return;
            ConnectivityManager cm=(ConnectivityManager)getSystemService(CONNECTIVITY_SERVICE);
            if((lost && network.equals(session.sshNetwork)) || (session.sshNetwork!=null && !EthernetAccess.ethernet(cm.getNetworkCapabilities(session.sshNetwork)))){
                ssh.close();session.sshNetwork=null;cancelUnlock();refresh();
                show("ENET connection was lost or changed. SSH closed; no automatic reconnect or installation retry.");
            }else if(lost && session.activeUnlock!=null)cancelUnlock();
            requestLiveCheck();
        });
    }
    @Override protected void onStart(){super.onStart();foreground=true;requestLiveCheck();liveHandler.post(this::afterIdle);}
    @Override protected void onStop(){foreground=false;pauseLiveCheck();super.onStop();}
    @Override public void onBackPressed(){
        if(session.busy){show("An operation is running. Keep the app open until it finishes.");return;}
        if(ui!=null&&ui.handleBack())return;
        super.onBackPressed();
    }
    @Override protected void onDestroy() {
        foreground=false;pauseLiveCheck();
        if(networkWatcher!=null){try{((ConnectivityManager)getSystemService(CONNECTIVITY_SERVICE)).unregisterNetworkCallback(networkWatcher);}catch(RuntimeException ignored){}}
        session.sessionLog.record("LIFECYCLE","Installer destroyed","controller="+session.id+" changingConfigurations="+isChangingConfigurations()+" finishing="+isFinishing()+" busy="+session.busy+" ssh="+ssh.isConnected()+" generation="+ssh.generation());
        session.task.detach(this);
        saveNavigation();
        if(managedWorkspace)EnetWorkspace.release(workspaceOwner,isChangingConfigurations());
        else if(!isChangingConfigurations()){cancelUnlock();ssh.close();session.sshNetwork=null;session.task.close();}
        super.onDestroy();
    }
}
