package dev.nbt.workbench;

import android.app.Activity;
import android.app.AlertDialog;
import android.net.ConnectivityManager;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.os.SystemClock;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CancellationException;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/** ENET connect, store install and the few checks the phone still shows. No second screen. */
final class InlineHu {
    private final Activity activity;
    private final WorkbenchSession session;
    private final SshClient ssh;
    private final Runnable afterChange;
    private final StoreOperationJournal journal;
    private final StoreLifecycleJournal lifecycleJournal;
    private String hostAddress="";

    InlineHu(Activity activity,WorkbenchSession session,Runnable afterChange){
        this.afterChange=afterChange;
        this.activity=activity;this.session=session;this.ssh=session.ssh;
        this.journal=new StoreOperationJournal(activity.getApplicationContext());
        this.lifecycleJournal=new StoreLifecycleJournal(activity.getApplicationContext());
    }

    void connect(){connect(false);}
    void connectAfterStart(){connect(true);}
    private void connect(boolean justStarted){
        if(session.busy||ssh.isConnected())return;
        String hint=activity.getPreferences(Activity.MODE_PRIVATE).getString("ssh_hint_address","");
        if(hint.isEmpty()){
            discover();
            return;
        }
        int generation=session.unlockGeneration;
        Network[] route={null};
        run("Connecting over ENET",()->{
            Network network=ethernet();
            LinkProperties links=activity.getSystemService(ConnectivityManager.class).getLinkProperties(network);
            if(links!=null && session.hostTrust.snapshot().containsKey(hint+":22") &&
                    AutoDiscovery.isUsableOnLink(java.net.InetAddress.getByName(hint),links) &&
                    !AutoDiscovery.isLocal(hint,links) &&
                    waitForKnownHost(network,hint,generation,justStarted?8000:1200)){
                route[0]=network;
            }
            return "";
        },()->{
            if(generation!=session.unlockGeneration)return;
            if(route[0]==null)discover();
            else {
                session.vehicleHintIdentity=activity.getPreferences(Activity.MODE_PRIVATE).getString("ssh_hint_vehicle","");
                signIn(hint,route[0]);
            }
        });
    }

    private boolean waitForKnownHost(Network route,String address,int generation,long timeout)throws Exception{
        long deadline=System.nanoTime()+TimeUnit.MILLISECONDS.toNanos(timeout);
        while(System.nanoTime()<deadline){
            if(generation!=session.unlockGeneration || !route.equals(ethernet()))throw new IOException("ENET connection changed");
            if(AutoDiscovery.hasSshBanner(route,address,Math.min(deadline,System.nanoTime()+TimeUnit.MILLISECONDS.toNanos(650)),this::show))return true;
            if(timeout<=500 || System.nanoTime()>=deadline)break;
            Thread.sleep(350);
        }
        return false;
    }

    void disconnect(){
        session.unlockGeneration++;
        UnlockSession active=session.activeUnlock;if(active!=null)active.close();
        ssh.close();session.sshNetwork=null;
        show("Disconnected. Commands already sent to the vehicle cannot be undone.");
    }

    void install(ManagerBundle.ImportedBundle bundle){
        if(bundle==null){show("The bundled store kit is not ready.");return;}
        session.managerBundle=bundle;
        StoreOperationState previous=journal.read();
        if(previous.phase==StoreOperationState.Phase.FILES_CHECKED_START_UNKNOWN &&
                StoreReviewTarget.canAssociate(previous,target(),false)){
            readOverview(info->{
                if(!previous.encode().equals(journal.read().encode())||session.managerBundle!=bundle||
                        !StoreReviewTarget.canAssociate(previous,target(),false)){show("Store state changed. Try again.");return;}
                try{
                    if(info.storeAbsent()){
                        journal.confirmedRemoval(previous,ManagerSetup.newOperation(),previous.kit,target());
                        installConfirmed();
                    }else if(previous.kit.equals(info.storeKit()) && info.managerState().equals("running")){
                        journal.save(previous.with(StoreOperationState.Phase.COMPLETE));
                        if(bundle.digest().equals(previous.kit)){show("Store is installed and running.");afterChange.run();}
                        else installConfirmed();
                    }else if(previous.kit.equals(info.storeKit()) && bundle.digest().equals(previous.kit)){
                        startInstalledConfirmed(false);
                    }else review(bundle,false,()->{if(!journal.read().blocksInstall())installConfirmed();});
                }catch(IOException error){show(error.getMessage());}
            });
            return;
        }
        if(previous.blocksInstall() && !canRecoverPreparation(previous,bundle,target())){
            review(bundle,false,()->{if(!journal.read().blocksInstall())installConfirmed();});
            return;
        }
        installConfirmed();
    }

    private boolean canRecoverPreparation(StoreOperationState previous,ManagerBundle.ImportedBundle bundle,String current){
        return previous.phase==StoreOperationState.Phase.MAY_HAVE_RUN && ssh.isEthernetConnection() &&
                previous.kit.equals(bundle.digest()) && StoreReviewTarget.canAssociate(previous,current,false);
    }

    void startInstalled(ManagerBundle.ImportedBundle bundle){
        if(bundle!=null)session.managerBundle=bundle;
        if(!allowed(true))return;
        startInstalledConfirmed(false);
    }
    void startCoreStore(String kit){
        long generation=ssh.generation();
        run("Starting iDrive Store",()->{
            ssh.requireWiredInstall();
            SshClient.Result node=ssh.execute(BootstrapPreflight.NODE_PROBE,null,15000);
            if(node.exitCode()!=0 || generation!=ssh.generation())throw new IOException("Cannot confirm SSH connection");
            boolean remote=QnxReadCommands.throughOmap(BootstrapPreflight.omapCommand(node.output()));
            String op=ManagerSetup.newOperation();
            SshClient.Result reply=ssh.execute(CompanionRamTarget.startStore(remote,op,kit),null,135000);
            String expected="NBTPM-STORE-STARTED-1\n"+op+"\n"+kit;
            if(generation!=ssh.generation() || reply.exitCode()!=0 || !expected.equals(reply.output().replace("\r","").trim()))
                throw new IOException("Store start unconfirmed. "+reply.output().trim());
            return "Store started.";
        },afterChange);
    }
    void stopInstalledStore(){
        if(session.busy||!ssh.isEthernetConnection()){show("Connect SSH over ENET first.");return;}
        run("Stopping iDrive Store",()->{
            TransportProbeBinary.Verified unload=recoveryTool(R.raw.recovery_unload,R.raw.recovery_unload_meta);
            StoreUnloadProbe.Result result=StoreUnloadProbe.collect(ssh,unload,ManagerSetup.newOperation(),this::show);
            recordLifecycle(result.report());
            if(!result.unmapped())throw new IOException(result.summary());
            return "Store stopped.";
        },afterChange);
    }
    void storeAutostart(boolean enabled,String installedKit){
        if(session.busy||!ssh.isEthernetConnection()){show("Connect SSH over ENET first.");return;}
        lifecycle(enabled?"enable":"disable",ssh.generation(),target(),SystemClock.elapsedRealtime()+60_000,installedKit);
    }
    private TransportProbeBinary.Verified recoveryTool(int program,int metadata)throws Exception{
        try(InputStream executable=activity.getResources().openRawResource(program);
            InputStream pin=activity.getResources().openRawResource(metadata)){
            return TransportProbeBinary.load(executable,pin);
        }
    }

    void removeKit(boolean removeBluetooth,Runnable done){
        long generation=ssh.generation();
        String identity=target();
        run(removeBluetooth?"Removing Store and Bluetooth":"Preparing Store reinstall",()->{
            ssh.requireWiredInstall();
            SshClient.Result node=ssh.execute(BootstrapPreflight.NODE_PROBE,null,15000);
            if(node.exitCode()!=0)throw new IOException("Cannot identify the HU. Reconnect ENET.");
            boolean remote=QnxReadCommands.throughOmap(BootstrapPreflight.omapCommand(node.output()));
            return KitRemoval.run(new KitRemoval.Target(){
                void check()throws IOException{
                    if(generation!=ssh.generation() || !identity.equals(target()) || !ssh.isEthernetConnection())
                        throw new IOException("ENET changed. Reconnect to the same HU before continuing.");
                }
                public boolean storePresent()throws Exception{
                    check();
                    show("Checking Store files on the HU");
                    SshClient.Result presence=ssh.execute(CompanionRamTarget.storePresence(remote),null,8000);
                    check();
                    if(presence.exitCode()!=0 || !presence.output().trim().matches("absent|present"))
                        throw new IOException("Cannot inspect the Store directories. Bluetooth was kept.");
                    boolean present=presence.output().trim().equals("present");
                    if(!present){
                        StoreLifecycleJournal.Pending pending=lifecycleJournal.pending(identity);
                        if(pending!=null && pending.action().equals("remove")){
                            // A lost reply can leave all files gone but the phone receipt open.
                            TransportProbeBinary.Verified tool=recoveryTool(R.raw.recovery_lifecycle,R.raw.recovery_lifecycle_meta);
                            StoreLifecycle.Result previous=StoreLifecycle.checkReceipt(ssh,tool,ManagerSetup.newOperation(),
                                    "remove",pending.operation(),pending.kit(),InlineHu.this::recordLifecycle);
                            check();
                            finishLifecycle(identity,pending,previous);
                        }
                    }
                    return present;
                }
                public void removeStore()throws Exception{
                    check();
                    TransportProbeBinary.Verified tool=recoveryTool(R.raw.recovery_lifecycle,R.raw.recovery_lifecycle_meta);
                    StoreLifecycle.RemovalCheck ready=removalReadiness(tool,generation,identity);
                    check();
                    String op=ManagerSetup.newOperation();
                    StoreLifecycleJournal.Pending intent=new StoreLifecycleJournal.Pending(op,"remove",ready.kit(),journal.read());
                    lifecycleJournal.begin(identity,intent);
                    StoreLifecycle.Result result=StoreLifecycle.execute(ssh,tool,"remove",op,ready.kit(),ready.kit(),
                            InlineHu.this::show,InlineHu.this::recordLifecycle);
                    check();
                    finishLifecycle(identity,intent,result);
                }
                public void removeAgent()throws Exception{
                    check();
                    show("Stopping Bluetooth and removing the agent");
                    InstalledAgentControl.execute(ssh,"remove");
                    check();
                    session.connectionRevision++;
                    session.installedResult=false;session.alreadyInstalledResult=false;
                }
            },removeBluetooth);
        },done);
    }

    void removeStoreFiles(){
        if(session.busy||!ssh.isEthernetConnection()){show("Connect SSH over ENET first.");return;}
        long generation=ssh.generation();
        String current=target();
        new StoreSheet(activity).setTitle("Remove Store?")
            .setMessage("Store will stop and its files and startup setting will be removed. Plugins and the Bluetooth agent stay installed.")
            .setNegativeButton("Cancel",null)
            .setPositiveButton("Remove",(d,w)->checkRemoval(generation,current)).show();
    }
    private void checkRemoval(long generation,String target){
        if(session.busy||generation!=ssh.generation()||!target.equals(target())){show("ENET changed. Try again.");return;}
        StoreLifecycle.RemovalCheck[] result={null};
        session.removalReadiness="";
        run("Checking store removal readiness",()->{
            result[0]=removalReadiness(lifecycleAsset(),generation,target);
            return null;
        },()->lifecycle("remove",generation,target,SystemClock.elapsedRealtime()+60_000,result[0].kit()));
    }
    private StoreLifecycle.RemovalCheck removalReadiness(TransportProbeBinary.Verified lifecycle,long generation,String target)throws Exception{
            StoreLifecycle.RemovalCheck ready=StoreLifecycle.checkRemoval(ssh,lifecycle,ManagerSetup.newOperation(),this::recordLifecycle);
            if(ready.detail().startsWith("PM036: Store is loaded.")){
                if(generation!=ssh.generation() || !target.equals(target()))
                    throw new IOException("ENET changed before stopping Store.");
                TransportProbeBinary.Verified unload=recoveryTool(R.raw.recovery_unload,R.raw.recovery_unload_meta);
                StoreUnloadProbe.Result stopped=StoreUnloadProbe.collect(ssh,unload,ManagerSetup.newOperation(),this::show);
                recordLifecycle(stopped.report());
                if(!stopped.unmapped())throw new IOException(stopped.summary());
                if(generation!=ssh.generation() || !target.equals(target()))
                    throw new IOException("ENET changed after stopping Store. Check the HU again.");
                ready=StoreLifecycle.checkRemoval(ssh,lifecycle,ManagerSetup.newOperation(),this::recordLifecycle);
            }
            session.removalReadiness=ready.detail();
            if(!ready.ready())throw new IOException(ready.detail());
            return ready;
    }
    boolean checkPendingLifecycle(Runnable refresh){
        String target=target();
        StoreLifecycleJournal.Pending pending=lifecycleJournal.pending(target);
        if(pending==null)return false;
        long generation=ssh.generation();
        run("Checking previous store action",()->{
            try{
                TransportProbeBinary.Verified tool=pending.action().equals("remove")?
                        recoveryTool(R.raw.recovery_lifecycle,R.raw.recovery_lifecycle_meta):lifecycleAsset();
                StoreLifecycle.Result result=StoreLifecycle.checkReceipt(ssh,tool,ManagerSetup.newOperation(),
                        pending.action(),pending.operation(),pending.kit(),this::recordLifecycle);
                if(generation!=ssh.generation()||!target.equals(target()))throw new IOException("ENET changed while checking the store action.");
                finishLifecycle(target,pending,result);
                return result.summary();
            }catch(Exception e){
                recordLifecycle("Operation "+pending.operation()+": "+e.getMessage());
                throw new IOException("Previous store action is still unconfirmed. "+e.getMessage(),e);
            }
        },refresh);
        return true;
    }
    private TransportProbeBinary.Verified lifecycleAsset()throws Exception{
        if(NativeRelease.current()==null)return recoveryTool(R.raw.recovery_lifecycle,R.raw.recovery_lifecycle_meta);
        return TransportProbeBinary.load(NativeRelease.open("store-lifecycle/lifecycle.bin"),NativeRelease.open("store-lifecycle/metadata.properties"));
    }
    private void recordLifecycle(String detail){session.sessionLog.record("STORE LIFECYCLE","Store helper",detail);}
    private void finishLifecycle(String target,StoreLifecycleJournal.Pending pending,StoreLifecycle.Result result)throws IOException{
        if(pending.action().equals("remove")){
            StoreOperationState original=journal.read();
            if(original.phase!=StoreOperationState.Phase.REMOVED||!original.operation.equals(pending.operation()))
                journal.confirmedRemoval(pending.previous(),pending.operation(),result.kit(),target);
            session.installedResult=false;session.alreadyInstalledResult=false;session.removalReadiness="";
        }
        lifecycleJournal.confirmed(target,pending,result.summary());
        session.connectionRevision++;
    }
    private void lifecycle(String action,long generation,String target,long expires){
        lifecycle(action,generation,target,expires,"");
    }
    private void lifecycle(String action,long generation,String target,long expires,String removalKit){
        if(session.busy||!ssh.isEthernetConnection()||generation!=ssh.generation()||!target.equals(target())||SystemClock.elapsedRealtime()>expires){show("Confirmation expired or ENET changed. Start the store action again.");return;}
        StoreOperationState original=journal.read();
        run(action.equals("remove")?"Delete store files":action.equals("enable")?"Enable store autostart":"Disable store autostart",()->{
            TransportProbeBinary.Verified binary=lifecycleAsset();
            String kit;
            if(!removalKit.isEmpty())kit=removalKit;
            else try(InputStream input=NativeRelease.open("store-install/kit.sha256")){kit=new String(CompanionAgentAsset.read(input,66),java.nio.charset.StandardCharsets.US_ASCII).trim();}
            String operation=ManagerSetup.newOperation();
            StoreLifecycleJournal.Pending pending=new StoreLifecycleJournal.Pending(operation,action,kit,original);
            lifecycleJournal.begin(target,pending);
            recordLifecycle("Operation "+operation+" action="+action+" sent over ENET");
            StoreLifecycle.Result result=StoreLifecycle.execute(ssh,binary,action,operation,kit,action.equals("remove")?removalKit:"",this::show,this::recordLifecycle);
            finishLifecycle(target,pending,result);
            return result.summary();
        },afterChange);
    }

    void startAgent(String enrollment,boolean restart,Runnable ready){
        if(session.busy || !ssh.isEthernetConnection()){show("Connect over ENET first.");return;}
        run(restart?"Restarting Bluetooth agent":"Starting Bluetooth agent",()->{
            // The HU checks SDP during startup, before its ENET status becomes ready.
            try{BluetoothCompanion.prepareListening(activity);}
            catch(IOException unavailable){session.sessionLog.record("BLUETOOTH","SDP unavailable before agent start",unavailable.getMessage());}
            InstalledAgentControl.start(ssh,enrollment,restart);
            return "Bluetooth agent started.";
        },ready);
    }
    void installAgent(Consumer<BluetoothCompanion.Lease> ready){
        if(session.busy||!ssh.isEthernetConnection()){show("Connect SSH over ENET first.");return;}
        BluetoothCompanion.Lease[] lease={null};
        run("Install Bluetooth agent",()->{
            lease[0]=CompanionBootstrap.install(activity,ssh,this::show);
            show("Installing \u00b7 100% \u00b7 4/4 Agent installed");
            return "Bluetooth agent installed.";
        },()->{if(lease[0]!=null)ready.accept(lease[0]);});
    }
    void agentControl(String action,Consumer<CompanionClient.AgentState> ready){
        if(session.busy||!ssh.isEthernetConnection()){show("Connect over Bluetooth or ENET first.");return;}
        CompanionClient.AgentState[] result={null};
        run("Bluetooth agent: "+action,()->{result[0]=InstalledAgentControl.execute(ssh,action);return result[0].message();},()->{if(result[0]!=null)ready.accept(result[0]);});
    }

    void checkStore(){
        if(session.busy||!ssh.isConnected()||session.managerBundle==null){show("Connect SSH and keep the bundled store kit selected.");return;}
        ManagerBundle.ImportedBundle selected=session.managerBundle;
        run("Check installed store",()->{
            StoreVerification.Result result=StoreVerification.collect(ssh,selected,session.appVersion,this::show,true);
            return retain(result);
        },null);
    }

    void readOverview(Consumer<HuOverview> ready){
        if(session.busy||!ssh.isEthernetConnection())return;
        long generation=ssh.generation();
        HuOverview[] result={null};
        run("Reading head unit details",()->{
            SshClient.Result node=ssh.execute(BootstrapPreflight.NODE_PROBE,null,15000);
            if(node.exitCode()!=0)throw new IOException("Cannot identify SSH node");
            boolean remote=QnxReadCommands.throughOmap(BootstrapPreflight.omapCommand(node.output()));
            SshClient.Result details=ssh.execute(CompanionRamTarget.installedControl(remote,"details"),null,30000);
            if(details.exitCode()==0)result[0]=HuOverview.parse(details.output());
            else {
                StoreLifecycle.AutostartCheck store=StoreLifecycle.readAutostart(ssh,lifecycleAsset(),ManagerSetup.newOperation(),this::recordLifecycle);
                String autostart="unknown";
                if(details.exitCode()!=52){
                    try{autostart=InstalledAgentControl.execute(ssh,"status").autostart()?"on":"off";}
                    catch(Exception unavailable){}
                }
                result[0]=new HuOverview(store.kit(),store.status(),details.exitCode()==52?"Absent":"Unreported",autostart,false);
            }
            if(!result[0].storeAbsent() && result[0].storeKit().isEmpty() && generation==ssh.generation()){
                SshClient.Result presence=ssh.execute(CompanionRamTarget.storePresence(remote),null,5000);
                if(presence.exitCode()==0 && presence.output().trim().equals("absent"))result[0]=result[0].withoutStore();
            }
            if(generation!=ssh.generation()||!ssh.isEthernetConnection())throw new IOException("ENET changed while reading HU details");
            return null;
        },()->{if(result[0]!=null&&generation==ssh.generation()&&ssh.isEthernetConnection())ready.accept(result[0]);});
    }

    void operationStatus(){
        if(session.busy||!ssh.isConnected()){show("Connect SSH over ENET first.");return;}
        run("Last operation status",()->QnxDiagnostics.run(ssh,Commands.STATUS),null);
    }

    void review(ManagerBundle.ImportedBundle bundle){
        review(bundle,false,null);
    }
    void reviewForSelection(ManagerBundle.ImportedBundle bundle,Runnable resume){
        review(bundle,false,resume);
    }
    private void review(ManagerBundle.ImportedBundle bundle,boolean sameVehicleConfirmed,Runnable afterBaseline){
        if(bundle==null){show("The bundled store kit is not ready.");return;}
        session.managerBundle=bundle;
        StoreOperationState receipt=journal.read();
        if(session.busy||!ssh.isEthernetConnection()){show("Connect the HU before checking the previous operation.");return;}
        if(!receipt.blocksInstall()&&receipt.phase!=StoreOperationState.Phase.REJECTED_BEFORE_PUBLICATION&&receipt.phase!=StoreOperationState.Phase.BASELINE_INTACT){checkStore();return;}
        String current=target();long generation=ssh.generation();
        session.sessionLog.record("REVIEW","Phone operation identity","phase="+receipt.phase+" operation="+receipt.operation+" kit_match="+receipt.kit.equals(bundle.digest())+" target_match="+receipt.target.equals(current)+" key_match="+StoreReviewTarget.sameKey(receipt.target,current)+" same_vehicle_confirmed="+sameVehicleConfirmed);
        if(StoreReviewTarget.identified(receipt)&&!receipt.target.startsWith("BT:")&&!StoreReviewTarget.canAssociate(receipt,current,sameVehicleConfirmed)){
            new StoreSheet(activity).setTitle("Review on the same vehicle?")
                .setMessage("The previous operation was saved without this SSH identity. Continue only if this ENET cable is connected to the same vehicle. Installed files and the original operation's transaction records will be checked before installation can be unlocked.")
                .setNegativeButton("Read report only",(d,w)->collectUnassociatedReview(receipt,bundle))
                .setPositiveButton("Same vehicle - check",(d,w)->{if(generation==ssh.generation()&&current.equals(target()))review(bundle,true,afterBaseline);else show("SSH changed. Start the review again.");}).show();return;
        }
        if(!StoreReviewTarget.identified(receipt)||receipt.target.startsWith("BT:")){collectUnassociatedReview(receipt,bundle);return;}
        boolean[] baselineReady={false};
        run("Checking installation result",()->{
            StoreVerification.Result check=StoreVerification.collect(ssh,bundle,session.appVersion,this::show);
            if(afterBaseline!=null && check.recoveryClear() && receipt.kit.equals(check.kitDigest())
                    && !receipt.kit.equals(bundle.digest()) && StoreReviewTarget.canAssociate(receipt,current,false)){
                if(generation!=ssh.generation() || !current.equals(target()) || !receipt.encode().equals(journal.read().encode()))
                    throw new IOException("Connection or installation changed during review.");
                // All nine files match the prior build. This confirms files only, not a launch.
                journal.save(receipt.with(StoreOperationState.Phase.ALREADY_INSTALLED));
                baselineReady[0]=true;
                return "Previous Store verified. Continuing with the selected release.";
            }
            TransportProbeBinary.Verified checker=TransportProbeBinary.load(NativeRelease.open("store-lifecycle/lifecycle.bin"),NativeRelease.open("store-lifecycle/metadata.properties"));
            SshClient.Result artifacts=StoreLifecycle.reviewArtifacts(ssh,checker,receipt,reportText->session.sessionLog.record("REVIEW","Original operation artifacts",reportText));
            String report=retain(new StoreVerification.Result(check.summary(),check.report()+"\n--- ORIGINAL OPERATION ARTIFACTS ---\n"+artifacts.output()+"\n"+artifacts.stderr(),check.filesConfirmed(),check.kitState(),check.recoveryClear(),check.history()));
            if(generation!=ssh.generation()||!current.equals(target()))throw new IOException("SSH changed; review cannot update the receipt");
            StoreOperationState.Phase reviewed=StoreHistory.reviewedPhase(check,artifacts.output(),artifacts.exitCode()==0,receipt,bundle.digest(),current,sameVehicleConfirmed);
            if(reviewed!=null)journal.saveReview(receipt,new StoreOperationState(reviewed,receipt.operation,receipt.kit,current));
            baselineReady[0]=reviewed==StoreOperationState.Phase.BASELINE_INTACT;
            String outcome=reviewed==StoreOperationState.Phase.BASELINE_INTACT?"Ready to retry. The previous store is intact.":reviewed==StoreOperationState.Phase.FILES_CHECKED_START_UNKNOWN?"Store files verified. Startup needs confirmation.":"Installation needs review. Save the session log for the details.";
            show(outcome);return report+"\n\n"+outcome;
        },()->{if(baselineReady[0]&&afterBaseline!=null&&generation==ssh.generation()&&current.equals(target()))afterBaseline.run();});
    }
    private void collectUnassociatedReview(StoreOperationState receipt,ManagerBundle.ImportedBundle bundle){
        run("Read previous operation report",()->{
            String report=retain(StoreVerification.collect(ssh,bundle,session.appVersion,this::show));
            String reason=!StoreReviewTarget.identified(receipt)?"The old receipt has no recoverable operation ID.":"Review this Bluetooth operation through its original session.";
            return report+"\n"+reason+" No operation was cleared.";
        },null);
    }

    private void installConfirmed(){
        if(session.busy||session.managerBundle==null||!ssh.isEthernetConnection())return;
        ManagerBundle.ImportedBundle selected=session.managerBundle;
        long generation=ssh.generation();
        String current=target();
        StoreOperationState previous=journal.read();
        boolean recover=canRecoverPreparation(previous,selected,current);
        if(!recover && !allowed(false))return;
        run("Install / update store",()->{
            show("Installing \u00b7 2% \u00b7 1/4 Checking Store");
            NativeRelease installer=NativeRelease.current();
            if(installer==null || !selected.digest().equals(installer.kit))throw new IOException("Selected Store changed. Try again.");
            if(recover){
                String minimum=previous.kit.equals(StoreBaseline.RELEASE_0127.get("bootstrap.npm"))?"0.2.13":
                        previous.kit.equals(StoreBaseline.RELEASE_0126.get("bootstrap.npm"))?"0.2.9":null;
                if(minimum!=null && NativeRelease.compare(installer.version,minimum)<0){
                    show("Checking the matching Store installer");
                    installer=NativeRelease.fetchMatchingInstaller(NativeRelease.latest("v"+minimum,false),previous.kit);
                }
            }
            TransportProbeBinary.Verified binary=TransportProbeBinary.load(
                installer.installerFile("installer.bin"),installer.installerFile("metadata.properties"));
            if(generation!=ssh.generation() || !current.equals(target()))
                throw new IOException("ENET changed before installation.");
            if(recover){
                if(!journal.read().encode().equals(previous.encode()))
                    throw new IOException("Previous installation changed. Open Install / update again.");
                show("Installing \u00b7 5% \u00b7 1/4 Checking previous install");
                StoreInstaller.recoverPreparation(ssh,binary,previous.operation,ManagerSetup.newOperation(),
                        detail->session.sessionLog.record("INSTALLATION","Preparation recovery",detail));
                if(generation!=ssh.generation() || !current.equals(target()))
                    throw new IOException("ENET changed during recovery. Check the installation report.");
                journal.saveReview(previous,new StoreOperationState(StoreOperationState.Phase.BASELINE_INTACT,
                        previous.operation,previous.kit,current));
                session.connectionRevision++;
            }
            String operation=ManagerSetup.newOperation();
            String receipt="operation="+operation+"\nkit="+selected.digest();
            StoreOperationState intent=new StoreOperationState(StoreOperationState.Phase.PREPARING,operation,selected.digest(),current);
            journal.save(intent);
            if(!activity.getPreferences(Activity.MODE_PRIVATE).edit().putString("store_install_receipt","UNCONFIRMED\n"+receipt).commit())throw new IOException("Cannot save operation receipt; nothing sent");
            try{
                String supported;
                try(InputStream input=NativeRelease.open("store-install/kit.sha256")){ByteArrayOutputStream bytes=new ByteArrayOutputStream();int value;while((value=input.read())!=-1){if(bytes.size()==66)throw new IOException("Oversized kit identity");bytes.write(value);}supported=new String(bytes.toByteArray(),java.nio.charset.StandardCharsets.US_ASCII).trim();}
                long installStart=System.nanoTime();
                StoreInstaller.Result result=StoreInstaller.install(ssh,selected,binary,supported,operation,this::show,report->session.sessionLog.record("INSTALLATION","Store install / update",report),()->{journal.save(intent.with(StoreOperationState.Phase.MAY_HAVE_RUN));session.connectionRevision++;});
                session.sessionLog.elapsed("ENET store installation result "+operation,installStart);
                journal.save(intent.with(result.installed()?StoreOperationState.Phase.COMPLETE:StoreOperationState.Phase.ALREADY_INSTALLED));
                session.installedResult=result.installed();session.alreadyInstalledResult=!result.installed();session.resultTarget=target();session.resultGeneration=ssh.generation();
                boolean saved=activity.getPreferences(Activity.MODE_PRIVATE).edit().putString("store_install_receipt","COMPLETED\n"+receipt).commit();
                String summary=result.summary()+(saved?"":"\nPhone receipt could not be updated; see the session log.");
                show("Installing \u00b7 100% \u00b7 4/4 Store ready");return summary;
            }catch(Exception error){
                if(error instanceof StoreInstaller.RejectedBeforePublication)journal.save(intent.with(StoreOperationState.Phase.REJECTED_BEFORE_PUBLICATION));
                else if(journal.read().phase==StoreOperationState.Phase.PREPARING)journal.save(intent.with(StoreOperationState.Phase.FAILED_BEFORE_EXECUTION));
                session.sessionLog.record("INSTALLATION","Store install / update stopped",receipt+"\n"+error.getClass().getSimpleName()+": "+error.getMessage());
                String message="Installation stopped. "+error.getMessage()+"\nNo automatic retry or HU restart.";
                show(message);throw error;
            }
        },afterChange);
    }

    void restartInstalled(ManagerBundle.ImportedBundle bundle){
        if(bundle==null||session.busy||!ssh.isEthernetConnection())return;
        session.managerBundle=bundle;
        startInstalledConfirmed(true);
    }
    private void startInstalledConfirmed(boolean restart){
        if(session.busy||!ssh.isEthernetConnection()||!allowed(true))return;
        session.connectionRevision++;
        run(restart?"Restart Store":"Start installed store once",()->{
            TransportProbeBinary.Verified binary=TransportProbeBinary.load(NativeRelease.open("store-install/installer.bin"),NativeRelease.open("store-install/metadata.properties"));
            String kit;
            try(InputStream input=NativeRelease.open("store-install/kit.sha256")){ByteArrayOutputStream bytes=new ByteArrayOutputStream();int value;while((value=input.read())!=-1){if(bytes.size()==66)throw new IOException("Oversized kit identity");bytes.write(value);}kit=new String(bytes.toByteArray(),java.nio.charset.StandardCharsets.US_ASCII).trim();}
            String operation=ManagerSetup.newOperation();String receipt="operation="+operation+"\nkit="+kit+"\n"+java.time.Instant.now();
            if(!activity.getPreferences(Activity.MODE_PRIVATE).edit().putString("manual_store_start_receipt","UNCONFIRMED\n"+receipt).commit())throw new IOException("Cannot persist manual start intent");
            journal.save(new StoreOperationState(StoreOperationState.Phase.MAY_HAVE_RUN,operation,kit,target()),"Start installed store");
            String result=StoreSessionStart.start(ssh,binary,kit,operation,this::show,report->session.sessionLog.record("MANUAL START",restart?"Restart Store":"Store session trial",report),restart);
            journal.save(new StoreOperationState(StoreOperationState.Phase.COMPLETE,operation,kit,target()));
            activity.getPreferences(Activity.MODE_PRIVATE).edit().putString("manual_store_start_receipt","ACKNOWLEDGED\n"+receipt).commit();
            return result;
        },afterChange);
    }

    private String[] proxy()throws IOException{
        String host="",portText="";
        if(activity instanceof CompanionActivity){CompanionActivity companion=(CompanionActivity)activity;host=companion.proxyHost();portText=companion.proxyPort();}
        else{android.content.SharedPreferences saved=activity.getPreferences(Activity.MODE_PRIVATE);host=saved.getString("relay_proxy_host","");portText=saved.getString("relay_proxy_port","");if(host==null)host="";if(portText==null)portText="";}
        host=host.trim();portText=portText.trim();
        if(host.isEmpty()&&portText.isEmpty())return new String[]{"","0"};
        if(host.isEmpty()||portText.isEmpty())throw new IOException("Enter both the HTTP proxy host and port, or leave both empty");
        if(!host.matches("[A-Za-z0-9.-]{1,253}"))throw new IOException("The HTTP proxy host must be a hostname or IPv4 address, without http://");
        int port;
        try{port=Integer.parseInt(portText);}catch(NumberFormatException e){throw new IOException("The HTTP proxy port must be a number from 1 to 65535");}
        if(port<1||port>65535)throw new IOException("The HTTP proxy port must be a number from 1 to 65535");
        session.sessionLog.record("ACTIVATION","HTTP proxy selected",host+":"+port);
        return new String[]{host,Integer.toString(port)};
    }

    private boolean allowed(boolean manual){
        StoreOperationState state=journal.read();
        if(state.blocksInstall()&&!(manual&&state.phase==StoreOperationState.Phase.FILES_CHECKED_START_UNKNOWN&&session.managerBundle!=null&&state.kit.equals(session.managerBundle.digest())&&state.target.equals(target()))){
            show("Previous operation needs a read-only check. No new mutation was sent.");return false;
        }
        return true;
    }

    private void discover(){
        if(session.busy||ssh.isConnected())return;
        session.activationConfirmed=false;
        session.vehicleHintIdentity="";
        int generation=session.unlockGeneration;
        List<VehicleDiscovery.Vehicle> vehicles=new ArrayList<>();Network[] car={null};
        run("Identify vehicle",()->{
            Network network=ethernet();car[0]=network;
            session.sessionLog.record("ACTIVATION","Identify vehicle before SSH","UDP 6811 / TCP 6801. Port 22 is not scanned.");
            LinkProperties links=((ConnectivityManager)activity.getSystemService(Activity.CONNECTIVITY_SERVICE)).getLinkProperties(network);
            String known=activity.getPreferences(Activity.MODE_PRIVATE).getString("ssh_hint_vehicle","");
            vehicles.addAll(AutoDiscovery.vehicles(network,links,message->{
                if(generation!=session.unlockGeneration)throw new CancellationException("Vehicle search cancelled");
                show(message);
            },vehicle->{
                if(known.isEmpty())return false;
                try{return known.equals(hex(vehicle.vin()+"\n"+vehicle.mac()));}
                catch(Exception invalid){return false;}
            }));
            if(generation!=session.unlockGeneration||!network.equals(ethernet()))throw new IOException("Vehicle discovery cancelled or ENET changed");
            return vehicles.isEmpty()?"No vehicle found. Check the ENET cable.":"";
        },()->{
            if(generation!=session.unlockGeneration||vehicles.isEmpty())return;
            Consumer<VehicleDiscovery.Vehicle> choose=vehicle->{
                if(generation!=session.unlockGeneration)return;
                session.sessionLog.hideSecret(vehicle.vin());session.sessionLog.hideSecret(vehicle.mac());
                try{session.vehicleHintIdentity=hex(vehicle.vin()+"\n"+vehicle.mac());}catch(Exception invalid){session.vehicleHintIdentity="";}
                checkExistingAccess(car[0],vehicle,generation);
            };
            if(vehicles.size()==1)choose.accept(vehicles.get(0));
            else{
                String[] labels=new String[vehicles.size()];
                for(int i=0;i<labels.length;i++)labels[i]=vehicles.get(i).vin()+" | "+vehicles.get(i).gateway();
                new StoreSheet(activity).setTitle("Choose your vehicle").setItems(labels,(dialog,index)->choose.accept(vehicles.get(index))).setNegativeButton("Cancel",null).show();
            }
        });
    }

    // A changed ENET subnet can retain the HU host number. Only reuse it for
    // the same identified vehicle, with the previous SSH key required before login.
    private String rememberedHost(LinkProperties links,VehicleDiscovery.Vehicle vehicle)throws Exception{
        var prefs=activity.getPreferences(Activity.MODE_PRIVATE);
        String old=prefs.getString("ssh_hint_address","");
        String identity=prefs.getString("ssh_hint_vehicle","");
        if(old.isEmpty() || session.vehicleHintIdentity.isEmpty() ||
                (!identity.isEmpty() && !session.vehicleHintIdentity.equals(identity)))return null;
        var pins=session.hostTrust.snapshot();
        String key=pins.get(old+":22");
        if(key==null)return null;
        if(AutoDiscovery.isUsableOnLink(java.net.InetAddress.getByName(old),links))
            return AutoDiscovery.isLocal(old,links)?null:old;
        String gateway=vehicle.gateway();
        String prefix=gateway.substring(0,gateway.lastIndexOf('.')+1);
        for(android.net.LinkAddress link:links.getLinkAddresses()){
            if(link.getPrefixLength()!=24 || !link.getAddress().getHostAddress().startsWith(prefix))continue;
            String candidate=prefix+old.substring(old.lastIndexOf('.')+1);
            if(candidate.equals(gateway) || AutoDiscovery.isLocal(candidate,links) ||
                    !AutoDiscovery.isUsableOnLink(java.net.InetAddress.getByName(candidate),links) ||
                    !key.equals(pins.getOrDefault(candidate+":22",key)))return null;
            return candidate;
        }
        return null;
    }

    // Resolve only the two supported HMI entry names on the selected ENET link.
    // Older Android versions and some HUs do not provide local name resolution.
    private String namedHost(Network car,LinkProperties links,List<String> candidates)throws Exception{
        var pool=java.util.concurrent.Executors.newFixedThreadPool(2);
        var answers=new java.util.concurrent.ExecutorCompletionService<String>(pool);
        try{
            for(String name:List.of("hu-jacinto.local","hu-omap.local")){
                answers.submit(()->{
                    try{
                        for(var ip:car.getAllByName(name)){
                            String host=ip.getHostAddress();
                            if(AutoDiscovery.isUsableOnLink(ip,links) && !AutoDiscovery.isLocal(host,links) &&
                                    (candidates==null || candidates.contains(host)))return host;
                        }
                    }catch(java.net.UnknownHostException ignored){}
                    return null;
                });
            }
            long deadline=System.nanoTime()+TimeUnit.MILLISECONDS.toNanos(750);
            for(int i=0;i<2;i++){
                var answer=answers.poll(deadline-System.nanoTime(),TimeUnit.NANOSECONDS);
                if(answer==null)break;
                String host=answer.get();
                if(host!=null && (candidates!=null || AutoDiscovery.hasSshBanner(car,host,
                        System.nanoTime()+TimeUnit.MILLISECONDS.toNanos(500),this::show)))return host;
            }
            return null;
        }finally{pool.shutdownNow();}
    }

    private void checkExistingAccess(Network car,VehicleDiscovery.Vehicle selected,int generation){
        String[] available={null};
        run("Connecting to vehicle",()->{
            if(generation!=session.unlockGeneration || !car.equals(ethernet()))throw new IOException("ENET changed");
            LinkProperties links=activity.getSystemService(ConnectivityManager.class).getLinkProperties(car);
            java.util.Set<String> addresses=new java.util.LinkedHashSet<>();
            String preferred=rememberedHost(links,selected);
            if(preferred!=null && waitForKnownHost(car,preferred,generation,1200)){
                available[0]=preferred;
                return "";
            }
            if(preferred==null){
                available[0]=namedHost(car,links,null);
                if(available[0]!=null)return "";
            }
            addresses.add(selected.gateway());
            addresses.addAll(AutoDiscovery.gatewayCandidates(links));
            addresses.remove(preferred);
            long deadline=System.nanoTime()+TimeUnit.MILLISECONDS.toNanos(1500);
            for(String address:addresses){
                if(System.nanoTime()>=deadline)break;
                if(AutoDiscovery.hasSshBanner(car,address,deadline,this::show)){
                    available[0]=address;
                    break;
                }
            }
            return "";
        },()->{
            if(generation!=session.unlockGeneration)return;
            if(available[0]!=null)signIn(available[0],car);
            else offerActivation(car,selected);
        });
    }

    private void offerActivation(Network car,VehicleDiscovery.Vehicle selected){
        long expires=SystemClock.elapsedRealtime()+60000,confirmation=++session.confirmationGeneration;
        int generation=session.unlockGeneration;
        boolean known=!session.vehicleHintIdentity.isEmpty() && session.vehicleHintIdentity.equals(
                activity.getPreferences(Activity.MODE_PRIVATE).getString("ssh_hint_vehicle",""));
        new StoreSheet(activity).setTitle("Enable SSH?")
            .setMessage((known?"":"VIN: "+selected.vin()+"\n")+"SSH did not respond. Enable it using the online service?")
            .setNegativeButton("Cancel",null)
            .setNeutralButton("Find another address",(dialog,which)->{
                if(generation==session.unlockGeneration && confirmation==session.confirmationGeneration &&
                        SystemClock.elapsedRealtime()<=expires)findSsh(car);
            })
            .setPositiveButton("Enable SSH",(dialog,which)->{
                if(confirmation!=session.confirmationGeneration||SystemClock.elapsedRealtime()>expires||generation!=session.unlockGeneration){show("Confirmation expired or connection changed. Identify the vehicle again.");return;}
                session.confirmationGeneration++;session.unlocking=true;
                final String relayHost;final int relayPort;
                try{String[] proxy=proxy();relayHost=proxy[0];relayPort=Integer.parseInt(proxy[1]);}
                catch(IOException invalid){session.unlocking=false;show(invalid.getMessage());return;}
                run("Enable SSH",()->{
                    if(!car.equals(ethernet()))throw new IOException("ENET changed; identify the vehicle again");
                    Network online=internet();
                    if(!selected.equals(VehicleDiscovery.query(car,selected.gateway())))throw new IOException("Vehicle identity changed before activation");
                    UnlockSession unlock=new UnlockSession();
                    synchronized(session){if(generation!=session.unlockGeneration)throw new IOException("SSH activation cancelled");session.activeUnlock=unlock;}
                    try{return unlock.enable(car,online,selected.gateway(),selected.diag(),selected.mac(),selected.vin(),this::show,relayHost,relayPort);}
                    finally{unlock.close();session.activeUnlock=null;}
                },()->{if(generation==session.unlockGeneration){session.activationConfirmed=true;findAfter(car,selected,generation);}});
            }).show();
    }

    private void findAfter(Network car,VehicleDiscovery.Vehicle selected,int generation){
        List<String> found=new ArrayList<>();
        run("Find SSH",()->{
            if(generation!=session.unlockGeneration||!car.equals(ethernet()))throw new IOException("ENET changed after activation; no retry");
            LinkProperties links=((ConnectivityManager)activity.getSystemService(Activity.CONNECTIVITY_SERVICE)).getLinkProperties(car);
            String hint=rememberedHost(links,selected);
            if(hint!=null && waitForKnownHost(car,hint,generation,3500))found.add(hint);
            if(found.isEmpty() && hint==null){
                String named=namedHost(car,links,null);
                if(named!=null)found.add(named);
            }
            if(found.isEmpty())found.addAll(AutoDiscovery.sshAfterActivation(car,links,selected.gateway(),session.activationConfirmed,this::show));
            if(!car.equals(ethernet()) || generation!=session.unlockGeneration)throw new IOException("ENET connection changed");
            return found.isEmpty()?"SSH was enabled, but no banner was found yet. Try Connect to HU again. Activation will not be repeated automatically.":found.size()==1?"SSH is available. Connecting...":"";
        },()->chooseHost(car,found,generation));
    }

    private void findSsh(Network network){
        int generation=session.unlockGeneration;List<String> found=new ArrayList<>();
        run("Find SSH",()->{
            if(!network.equals(ethernet()))throw new IOException("ENET changed");
            LinkProperties links=((ConnectivityManager)activity.getSystemService(Activity.CONNECTIVITY_SERVICE)).getLinkProperties(network);
            String hint=activity.getPreferences(Activity.MODE_PRIVATE).getString("ssh_hint_address","");
            if(!session.vehicleHintIdentity.isEmpty()&&session.vehicleHintIdentity.equals(activity.getPreferences(Activity.MODE_PRIVATE).getString("ssh_hint_vehicle",""))&&!hint.isEmpty()&&AutoDiscovery.isUsableOnLink(java.net.InetAddress.getByName(hint),links)&&!AutoDiscovery.isLocal(hint,links)){
                if(AutoDiscovery.hasSshBanner(network,hint,System.nanoTime()+TimeUnit.SECONDS.toNanos(2),this::show))found.add(hint);
            }
            if(found.isEmpty())found.addAll(AutoDiscovery.sshHosts(network,links,this::show));
            if(generation!=session.unlockGeneration||!network.equals(ethernet()))throw new IOException("Connection search cancelled or network changed");
            return found.isEmpty()?"No SSH reply over ENET. No login was attempted.":found.size()==1?"SSH found. Preparing sign-in...":"";
        },()->chooseHost(network,found,generation));
    }

    private void chooseHost(Network route,List<String> found,int generation){
        if(generation!=session.unlockGeneration || found.isEmpty())return;
        if(found.size()==1){signIn(found.get(0),route);return;}
        String[] match={null};
        run("Connecting to vehicle",()->{
            var prefs=activity.getPreferences(Activity.MODE_PRIVATE);
            var pins=session.hostTrust.snapshot();
            String savedVehicle=prefs.getString("ssh_hint_vehicle","");
            String savedKey=pins.get(prefs.getString("ssh_hint_address","")+":22");
            if(savedKey!=null && (savedVehicle.isEmpty() || savedVehicle.equals(session.vehicleHintIdentity))){
                for(String host:found){
                    if(generation!=session.unlockGeneration || !route.equals(ethernet()))throw new IOException("ENET changed");
                    String pinned=pins.get(host+":22");
                    if(pinned!=null && !savedKey.equals(pinned))continue;
                    try{
                        String actual=SshClient.serverKey(activity.getSystemService(ConnectivityManager.class),route,host);
                        if(savedKey.equals(actual)){match[0]=host;return "";}
                    }catch(IOException unavailable){
                        session.sessionLog.record("ENET","Key check failed",host+" "+unavailable.getMessage());
                    }
                }
                throw new IOException("Could not verify the saved HU key. Check the ENET cable and reconnect.");
            }
            if(!route.equals(ethernet()))throw new IOException("ENET changed");
            LinkProperties links=activity.getSystemService(ConnectivityManager.class).getLinkProperties(route);
            match[0]=namedHost(route,links,found);
            return "";
        },()->{
            if(generation!=session.unlockGeneration)return;
            if(match[0]!=null){signIn(match[0],route);return;}
            new StoreSheet(activity).setTitle("Could not identify the head unit")
                .setMessage("Several devices answered without a recognized HU name. Connect the phone directly to the car by ENET and retry. Use Advanced only if you already know the HU address.")
                .setNegativeButton("Cancel",null)
                .setPositiveButton("Retry",(dialog,which)->{
                    if(generation==session.unlockGeneration)findSsh(route);
                })
                .setNeutralButton("Advanced",(dialog,which)->{
                    if(generation!=session.unlockGeneration)return;
                    new StoreSheet(activity).setTitle("Known HU address")
                        .setItems(found.toArray(new String[0]),(d,index)->{
                            if(generation==session.unlockGeneration)signIn(found.get(index),route);
                        }).setNegativeButton("Cancel",null).show();
                }).show();
        });
    }

    private void signIn(String address,Network route){
        hostAddress=address;
        ConnectionDefaults.Credentials credentials=ConnectionDefaults.credentials(false,"","");
        session.sessionLog.hideSecret(credentials.password());
        connectSsh(address,22,credentials,"",true,session.unlockGeneration,route);
    }

    private void connectSsh(String address,int sshPort,ConnectionDefaults.Credentials credentials,String manual,boolean compatibility,int generation,Network requiredNetwork){
        if(session.busy||generation!=session.unlockGeneration)return;
        SshClient.HostKeyRequired[] challenge={null};Network[] attempted={null};String endpoint=address+":"+sshPort;
        run("Connect to HU",()->{
            Network selected=ethernet();
            if(requiredNetwork!=null&&!selected.equals(requiredNetwork))throw new IOException("Network changed while confirming the SSH key. Connect again.");
            if(generation!=session.unlockGeneration)throw new IOException("Connection cancelled");
            var prefs=activity.getPreferences(Activity.MODE_PRIVATE);
            var pins=session.hostTrust.snapshot();
            String expected=manual;
            if(!session.vehicleHintIdentity.isEmpty() && (prefs.getString("ssh_hint_vehicle","").isEmpty() || session.vehicleHintIdentity.equals(prefs.getString("ssh_hint_vehicle",""))))
                expected=pins.getOrDefault(prefs.getString("ssh_hint_address","")+":22",manual);
            SshHostTrust trust=SshHostTrust.from(endpoint,expected,pins);
            attempted[0]=selected;session.sshNetwork=selected;
            try{
                ssh.connect((ConnectivityManager)activity.getApplicationContext().getSystemService(Activity.CONNECTIVITY_SERVICE),selected,address,sshPort,credentials.username(),credentials.password(),trust,compatibility);
                if(generation!=session.unlockGeneration||!selected.equals(ethernet()))throw new IOException("Connection network changed; no automatic reconnect");
                SshClient.Result node=ssh.execute(BootstrapPreflight.NODE_PROBE,null,5000);
                if(node.exitCode()!=0)throw new IOException("Could not confirm the head unit. Check the ENET connection.");
                BootstrapPreflight.omapCommand(node.output());
                if(generation!=session.unlockGeneration || !selected.equals(ethernet()))throw new IOException("ENET changed");
                session.hostTrust.remember(endpoint,ssh.verifiedFingerprint());session.connectionRevision++;
                activity.getPreferences(Activity.MODE_PRIVATE).edit().putString("ssh_hint_vehicle",session.vehicleHintIdentity)
                        .putString("ssh_hint_address",address).putString("last_route","ENET").apply();
                return "ENET connected";
            }catch(SshClient.HostKeyRequired e){challenge[0]=e;session.sshNetwork=null;return "New HU SSH key. Confirm it once to continue.";}
            catch(Exception e){ssh.close();session.sshNetwork=null;throw e;}
        },()->{
            if(generation!=session.unlockGeneration||challenge[0]==null)return;
            long expires=SystemClock.elapsedRealtime()+60_000;
            new StoreSheet(activity).setTitle("Trust this ENET connection?")
                .setMessage("Continue only if this phone is connected directly to your car by ENET. The app will check the head unit before saving its key.\n\n"+endpoint+"\n"+challenge[0].fingerprint)
                .setNegativeButton("Cancel",null).setPositiveButton("Remember and connect",(d,w)->{
                    if(SystemClock.elapsedRealtime()>expires||generation!=session.unlockGeneration){show("Key confirmation expired. Connect again.");return;}
                    connectSsh(address,sshPort,credentials,challenge[0].fingerprint,compatibility,generation,attempted[0]);
                }).show();
        });
    }

    private String retain(StoreVerification.Result result)throws IOException{
        byte[] report=session.sessionLog.redact(result.report()).getBytes(java.nio.charset.StandardCharsets.UTF_8);
        if(report.length>256*1024)throw new IOException("Store check report exceeds limit");
        session.lastStoreCheck=report;
        android.util.AtomicFile file=new android.util.AtomicFile(new File(activity.getFilesDir(),"store-check.txt"));
        FileOutputStream destination=null;
        try{destination=file.startWrite();destination.write(report);file.finishWrite(destination);}
        catch(IOException failed){file.failWrite(destination);}
        String summary=result.summary()+"\nSnapshot only; check again after reconnecting or making changes.";
        show(summary);return summary;
    }

    private String target(){return ssh.isConnected()?ssh.verifiedEndpoint()+"|"+ssh.verifiedFingerprint():"";}

    private Network ethernet()throws Exception{
        ConnectivityManager cm=(ConnectivityManager)activity.getSystemService(Activity.CONNECTIVITY_SERVICE);
        Network network=EthernetAccess.select(cm);EthernetAccess.require(cm,network);return network;
    }

    private Network internet()throws IOException{
        ConnectivityManager cm=(ConnectivityManager)activity.getSystemService(Activity.CONNECTIVITY_SERVICE);
        for(Network n:cm.getAllNetworks()){
            NetworkCapabilities c=cm.getNetworkCapabilities(n);
            if(c!=null&&!c.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)&&c.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)&&c.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED))return n;
        }
        throw new IOException("Connect Wi-Fi or mobile data with working Internet for the relay service");
    }

    private void show(String text){if(text==null)return;if(session.sessionLog!=null)session.sessionLog.record("UI","Message",text);session.task.message(text);}

    static boolean connecting(WorkbenchSession s){
        return s!=null && s.busy && s.actionLabel!=null && java.util.Set.of("Connecting over ENET","Identify vehicle",
                "Connecting to vehicle","Find SSH","Connect to HU").contains(s.actionLabel);
    }
    private static final java.util.concurrent.ScheduledExecutorService deadlines=
            java.util.concurrent.Executors.newSingleThreadScheduledExecutor(r->{Thread t=new Thread(r,"HU deadline");t.setDaemon(true);return t;});

    private String bounded(String label,Callable<String> job)throws Exception{
        if(!ssh.isEthernetConnection())return job.call();
        long generation=ssh.generation();
        int seconds=label.equals("Reading head unit details")?45:300;
        java.util.concurrent.atomic.AtomicBoolean finished=new java.util.concurrent.atomic.AtomicBoolean();
        java.util.concurrent.ScheduledFuture<?> timer=deadlines.schedule(()->{
            if(finished.compareAndSet(false,true)){
                synchronized(ssh){if(generation==ssh.generation())ssh.close();}
            }
        },seconds,TimeUnit.SECONDS);
        try{return job.call();}
        finally{
            timer.cancel(false);
            if(!finished.compareAndSet(false,true))
                throw new IOException(label+" timed out. Reconnect ENET to check the HU. No command was repeated.");
        }
    }

    private void run(String label,Callable<String> job,Runnable onSuccess){
        if(session.busy||session.task.snapshot().busy()){show("An operation is running");return;}
        session.busy=true;session.actionLabel=label;
        long start=System.nanoTime();
        boolean link=connecting(session);
        int epoch=session.unlockGeneration;
        boolean started=session.task.start(label,()->{
            try{String result=bounded(label,job);return link&&epoch!=session.unlockGeneration?"Connection cancelled":result;}
            catch(Exception error){if(link&&epoch!=session.unlockGeneration)return "Connection cancelled";session.sessionLog.record("ERROR",label,error.getClass().getSimpleName()+": "+error.getMessage());throw error instanceof IOException?(IOException)error:new IOException(error.getMessage(),error);}
            finally{session.sessionLog.elapsed("ENET · "+label,start);}
        },()->{session.busy=false;session.unlocking=false;if(onSuccess!=null&&(!link||epoch==session.unlockGeneration))onSuccess.run();});
        if(!started)session.busy=false;
    }

    private static String hex(String value)throws Exception{
        StringBuilder out=new StringBuilder();
        for(byte b:java.security.MessageDigest.getInstance("SHA-256").digest(value.getBytes(java.nio.charset.StandardCharsets.US_ASCII)))out.append(String.format(java.util.Locale.ROOT,"%02x",b&255));
        return out.toString();
    }
}
