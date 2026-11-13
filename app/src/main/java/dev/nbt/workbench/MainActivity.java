package dev.nbt.workbench;

import android.app.*;
import android.content.Intent;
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
    private static final int PICK_MANAGER = 101, SAVE_HU_REPORT = 102, SAVE_SESSION_LOG = 103, SAVE_WIRELESS = 104, SAVE_STORE_PLAN = 105;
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
    private WirelessEvidence wirelessEvidence;
    private byte[] pendingWirelessExport;
    public void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE);
        String version="unknown";
        try{version=getPackageManager().getPackageInfo(getPackageName(),0).versionName;}catch(Exception ignored){}
        appVersion=version;
        sessionLog=SessionLog.open(getFilesDir(),version);
        wirelessEvidence=new WirelessEvidence(getFilesDir(),version);
        sessionLog.hideSecret(ConnectionDefaults.credentials(false,"","").password());
        ui = new WorkbenchUi(this);
        ui.observeActions(label->sessionLog.record("ACTION",label,""));
        ssh.observeCommands((label,result)->sessionLog.record("SSH",label,"Exit: "+result.exitCode()+"\nSTDOUT:\n"+result.output()+"\nSTDERR:\n"+result.stderr()));
        ui.saveSessionLog.setOnClickListener(v->saveSessionLog());
        ui.collectWireless.setOnClickListener(v->collectWireless());
        ui.collectHuNetwork.setOnClickListener(v->collectHuNetwork());
        ui.saveWireless.setOnClickListener(v->saveWireless());
        ui.wireless(wirelessEvidence.ready(),wirelessEvidence.ready()?"Previous wireless evidence is available. Collect another snapshot or save the report.":"Collect phone Wi-Fi and HU network snapshots, then save one report.");
        hostTrust=new SshTrustStore(this);
        host=ui.host; port=ui.port; user=ui.user; password=ui.password; pin=ui.pin; gateway=ui.gateway; legacy=ui.legacy;
        ui.proxyHost.setText(getPreferences(MODE_PRIVATE).getString("relay_proxy_host",""));
        ui.proxyPort.setText(getPreferences(MODE_PRIVATE).getString("relay_proxy_port",""));
        ui.transport.setOnCheckedChangeListener((group,id)->{
            cancelUnlock();activationConfirmed=false;managerPlan=null;host.setText("");pin.setText("");password.setText("");gateway.setText("");port.setText("22");ui.routeChanged();
            sessionLog.record("CONNECTION","Mode selected",ui.wifiMode()?"CarPlay Wi-Fi":"ENET");
            getPreferences(MODE_PRIVATE).edit().putBoolean("wifi_mode",ui.wifiMode()).apply();
        });
        ui.wifiSettings.setOnClickListener(v->{
            try{startActivity(new Intent(android.provider.Settings.ACTION_WIFI_SETTINGS));}
            catch(android.content.ActivityNotFoundException e){show("Open Wi-Fi in Android settings and keep the existing CarPlay connection.");}
        });
        ui.connect.setOnClickListener(v -> startSimpleConnect());
        ui.forgetHost.setOnClickListener(v -> forgetSavedHost());
        ui.detect.setOnClickListener(v -> discover());
        ui.collectReport.setOnClickListener(v->collectHuReport());
        ui.exportReport.setOnClickListener(v->saveHuReport());
        ui.collectStorePlan.setOnClickListener(v->collectStorePlan());
        ui.fakeWritable.setOnClickListener(v->fakeWritable());
        ui.removeStore.setOnClickListener(v->confirmRemoveStore());
        ui.exportStorePlan.setOnClickListener(v->saveStorePlan());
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
        ui.precheckManager.setOnClickListener(v -> {ui.select(4);run(() -> {managerPlan=ManagerSetup.inspect(ssh);return managerPlan.report().summary();});});
        ui.useBundled.setOnClickListener(v -> loadBundledStore());
        ui.stageManager.setOnClickListener(v -> prepareManagerInstall());
        ui.reconcileManager.setOnClickListener(v -> {ui.select(4);run(() -> {
            String saved=getPreferences(MODE_PRIVATE).getString("manager_setup_receipt","");
            java.util.regex.Matcher op=java.util.regex.Pattern.compile("(?m)^operation=([0-9a-f]{32})$").matcher(saved);
            java.util.regex.Matcher hash=java.util.regex.Pattern.compile("(?m)^digest=([0-9a-f]{64})$").matcher(saved);
            if(!op.find() || !hash.find())return "No saved setup operation to check.";
            ManagerSetup.Plan plan=ManagerSetup.inspect(ssh);
            String prefix=plan.command().startsWith("on ")?"/net/hu-omap":"";
            boolean finalInstall=saved.contains("mode=final-install\n");
            String path=finalInstall?prefix+"/var/opt/nbtpm-bootstrap-"+op.group(1)+".state":prefix+"/var/opt/nbtpm-stage-"+op.group(1);
            String markerState=new String(ssh.readRemoteFile(finalInstall?path:path+"/state.txt",8192),java.nio.charset.StandardCharsets.US_ASCII);
            String expected=finalInstall?"NBTPM-INSTALL-1\noperation="+op.group(1)+"\ndigest="+hash.group(1)+"\nstatus=installed\nhmi_startup=blocked\n":"NBTPM-STAGED-1\noperation="+op.group(1)+"\ndigest="+hash.group(1)+"\nactivation=blocked\n";
            if(!markerState.equals(expected))throw new IOException("Previous setup is not confirmed complete. Keep its journal and backups; do not automatically retry. State: "+markerState);
            byte[] manifest=ssh.readRemoteFile(finalInstall?prefix+"/fs/sda0/opt/nbtpm/bootstrap.npm":path+"/bootstrap.npm",8192);
            byte[] digest=java.security.MessageDigest.getInstance("SHA-256").digest(manifest);
            StringBuilder actual=new StringBuilder();for(byte b:digest)actual.append(String.format(java.util.Locale.ROOT,"%02x",b&255));
            if(!actual.toString().equals(hash.group(1)))throw new IOException("Staged manifest does not match the saved receipt");
            return (finalInstall?"Final-path installation receipt":"Previous inactive staging receipt")+" and bootstrap manifest match the saved operation. Payload files have not been revalidated. Native HMI startup remains blocked.\n"+path;
        });});
        String receipt=getPreferences(MODE_PRIVATE).getString("manager_setup_receipt","");
        if(!receipt.isEmpty())show("Previous initial setup operation:\n"+receipt+"\nNo automatic retry. Read the operation result before changing or restarting the HU.");
        watchConnectionNetwork();
        ui.selectTransport(getPreferences(MODE_PRIVATE).getBoolean("wifi_mode",false));
        loadBundledStore();
    }
    private void startSimpleConnect(){
        if(busy || ssh.isConnected())return;
        if(host.getText().toString().trim().isEmpty()){if(ui.wifiMode() || activationConfirmed)findSshForConnect();else prepareUnlock();return;}
        if(!validHost(host) || !validPort())return;
        String manual=pin.getText().toString().trim();
        try{if(!manual.isEmpty())Commands.pin(manual);}catch(Exception e){pin.setError(e.getMessage());return;}
        ConnectionDefaults.Credentials credentials;
        try{credentials=ConnectionDefaults.credentials(ui.customCredentials.isChecked(),user.getText().toString().trim(),password.getText().toString());}
        catch(IllegalArgumentException e){show(e.getMessage());return;}
        sessionLog.hideSecret(credentials.password());
        password.setText("");
        connectSsh(host.getText().toString().trim(),Integer.parseInt(port.getText().toString().trim()),credentials,manual,legacy.isChecked(),ui.wifiMode(),unlockGeneration,null);
    }
    private void findSshForConnect(){
        boolean wifi=ui.wifiMode();int generation=unlockGeneration;
        java.util.List<String> found=new java.util.ArrayList<>();
        run(()->{
            Network network=wifi?CarWifi.network(this):ethernet();
            LinkProperties links=((ConnectivityManager)getSystemService(CONNECTIVITY_SERVICE)).getLinkProperties(network);
            found.addAll(wifi?CarWifi.discover(network,links,message->sessionLog.record("DISCOVERY","Wi-Fi probe",message)):AutoDiscovery.sshHosts(network,links));
            if(generation!=unlockGeneration || !network.equals(wifi?CarWifi.network(this):ethernet()))throw new IOException("Connection search cancelled or network changed");
            return found.isEmpty()?(wifi?"No SSH reply over CarPlay Wi-Fi. SSH must already be enabled and reachable. Use ENET to enable or investigate access; no firewall changes were made.":"No SSH reply over ENET. Use Find car & enable SSH if activation is needed. No login or activation was attempted."):"SSH found. Preparing automatic sign-in...";
        },()->{
            if(generation!=unlockGeneration || wifi!=ui.wifiMode())return;
            if(found.size()==1)connectDiscoveredHost(found.get(0));
            else if(found.size()>1)new AlertDialog.Builder(this).setTitle("Choose your HU SSH address")
                .setItems(found.toArray(new String[0]),(d,i)->{if(generation==unlockGeneration && wifi==ui.wifiMode())connectDiscoveredHost(found.get(i));})
                .setNegativeButton("Cancel",(cancelDialog,cancelWhich)->sessionLog.record("ACTION","Dialog cancelled","")).show();
        });
    }
    private void connectDiscoveredHost(String address){
        String explicitPin=pin.getText().toString();
        setDiscoveredHost(address);pin.setText(explicitPin);startSimpleConnect();
    }
    private void connectSsh(String address,int sshPort,ConnectionDefaults.Credentials credentials,String manual,boolean compatibility,boolean wifi,int generation,Network requiredNetwork){
        if(busy || generation!=unlockGeneration)return;
        SshClient.HostKeyRequired[] challenge={null};Network[] attempted={null};
        String endpoint=address+":"+sshPort;
        run(()->{
            if(wifi && networkWatcher==null)throw new IOException("Wi-Fi monitoring is unavailable. Restart the app or use ENET.");
            Network selected=wifi?CarWifi.network(this):ethernet();
            if(requiredNetwork!=null && !selected.equals(requiredNetwork))throw new IOException("Network changed while confirming the SSH key. Connect again.");
            if(wifi)CarWifi.requireHost(((ConnectivityManager)getSystemService(CONNECTIVITY_SERVICE)).getLinkProperties(selected),address);
            if(generation!=unlockGeneration)throw new IOException("Connection cancelled");
            SshHostTrust trust=SshHostTrust.from(endpoint,manual,hostTrust.snapshot());
            sessionLog.record("CONNECTION","SSH attempt",endpoint+" over "+(wifi?"CarPlay Wi-Fi":"ENET")+"; compatibility="+compatibility+"; credentials omitted");
            attempted[0]=selected;sshNetwork=selected;
            try{
                ssh.connect(selected,address,sshPort,credentials.username(),credentials.password(),trust,compatibility,wifi);
                if(generation!=unlockGeneration || !selected.equals(wifi?CarWifi.network(this):ethernet()))throw new IOException("Connection network changed; no automatic reconnect");
                if(wifi)CarWifi.requireHost(((ConnectivityManager)getSystemService(CONNECTIVITY_SERVICE)).getLinkProperties(selected),address);
                hostTrust.remember(endpoint,ssh.verifiedFingerprint());
                return wifi?"Connected over CarPlay Wi-Fi. SSH key matches a trusted key. Collect a report or read status/logs. Wireless installation is not available yet.":"Connected over ENET. SSH key checked. Continue to Version or Install.";
            }catch(SshClient.HostKeyRequired e){challenge[0]=e;sshNetwork=null;return "New HU SSH key. Confirm it once to continue; no password was sent.";}
            catch(Exception e){ssh.close();sshNetwork=null;throw e;}
        },()->{
            if(generation!=unlockGeneration)return;
            if(challenge[0]!=null){
                long expires=android.os.SystemClock.elapsedRealtime()+60_000;
                new AlertDialog.Builder(this).setTitle("Trust this HU SSH key?")
                    .setMessage("Address: "+endpoint+"\nKey: "+challenge[0].fingerprint+"\n\nThis is a first-use trust decision, not independent vehicle identification. Continue only on your car's connection and verify the key separately if uncertain. The app remembers this public key and rejects later changes. Passwords are not saved.")
                    .setNegativeButton("Cancel",(cancelDialog,cancelWhich)->sessionLog.record("ACTION","Dialog cancelled","")).setPositiveButton("Remember and connect",(d,w)->{
                        if(android.os.SystemClock.elapsedRealtime()>expires || generation!=unlockGeneration || wifi!=ui.wifiMode()){show("Key confirmation expired or connection changed. Connect again.");return;}
                        sessionLog.record("TRUST","New key accepted",endpoint+" "+challenge[0].fingerprint);
                        try{hostTrust.remember(endpoint,challenge[0].fingerprint);}
                        catch(Exception e){show(e.getMessage());return;}
                        connectSsh(address,sshPort,credentials,manual,compatibility,wifi,generation,attempted[0]);
                    }).show();
            }else if(ssh.isConnected()){if(wifi)ui.select(4);else ui.offerVersion();}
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
    private void confirmRemoveStore(){
        if(busy || !ssh.isConnected()){show("Connect SSH over ENET before removing the store.");return;}
        if(ssh.isReadOnlyConnection() || ui.wifiMode()){show("Removing the store requires ENET.");return;}
        new AlertDialog.Builder(this).setTitle("Remove the store from the head unit?")
            .setMessage("This moves Plugin Manager files aside under /fs/sda0/opt/nbtpm-removed-.... Android Auto stays installed. The volume is made writable for the move, then returned read-only. The iDrive menu is not restarted.")
            .setNegativeButton("Cancel",(d,w)->sessionLog.record("ACTION","Remove store cancelled",""))
            .setPositiveButton("Remove store",(d,w)->{
                ui.select(4);
                run(()->ManagerSetup.remove(ssh));
            }).show();
    }
    private void fakeWritable(){
        if(busy || !ssh.isConnected()){show("Connect SSH over ENET first.");return;}
        if(ssh.isReadOnlyConnection() || ui.wifiMode()){show("Fake system writable requires ENET. Wi-Fi stays read-only.");return;}
        ui.select(4);
        run(()->WritableProbe.run(ssh));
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
        if(ui.wifiMode() || ssh.isReadOnlyConnection()){show("Initial installation requires ENET. CarPlay Wi-Fi is read-only in this version.");ui.select(4);return;}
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
        if(ui.wifiMode() || ssh.isReadOnlyConnection()){show("Disconnect Wi-Fi SSH and select ENET for initial installation.");return;}
        ManagerBundle.ImportedBundle selected=managerBundle;
        ManagerSetup.Plan plan=managerPlan;
        if(plan==null || plan.session()!=ssh.generation() || System.nanoTime()-plan.createdNanos()>60_000_000_000L){show("Run Check HU for initial setup in Review, then confirm within 60 seconds.");ui.select(4);return;}
        if(plan.report().blocked()){show("Initial installation blocked. Existing manager files, device profile, lock or recovery state must be inspected; nothing will be overwritten.");ui.select(4);return;}
        new AlertDialog.Builder(this).setTitle("Install manager to the head unit?")
            .setMessage("Verified SSH endpoint: "+ssh.verifiedEndpoint()+"\nVersion: "+selectedKitName+"\nKit: "+selected.digest()+"\n\nConfirm the vehicle is parked with stable power and that this local build is trusted. The installer makes the application volume writable, executes the diagnostic reader, and installs tools into /opt/nbtpm and the native plugin into HMI's Plugins/NpmManager directory. It returns the volume to read-only.\n\nThis native plugin has not been tested on your HU. Loading it can crash HMI even before its startup checks. The compiled firmware and one-shot startup gates remain in place; this installer does not bypass them. Automatic boot recovery is not installed.\n\nNo automatic HMI restart or retry. Existing manager installations are refused.")
            .setNegativeButton("Cancel",(cancelDialog,cancelWhich)->sessionLog.record("ACTION","Dialog cancelled","")).setPositiveButton("Install manager",(d,w)->{
                String operation=ManagerSetup.newOperation();
                ui.select(4);
                run(() -> {
                    String receipt="mode=final-install\noperation="+operation+"\npath=/var/opt/nbtpm-bootstrap-"+operation+".state\ndigest="+selected.digest();
                    if(!getPreferences(MODE_PRIVATE).edit().putString("manager_setup_receipt","UNCONFIRMED\n"+receipt).commit())throw new IOException("Cannot save local setup receipt; nothing sent");
                    try{
                        String template;
                        try(InputStream asset=getAssets().open("manager-install.sh")){java.io.ByteArrayOutputStream bytes=new java.io.ByteArrayOutputStream();byte[] buffer=new byte[4096];int n;while((n=asset.read(buffer))!=-1){if(bytes.size()+n>120000)throw new IOException("Installer asset exceeds limit");bytes.write(buffer,0,n);}template=new String(bytes.toByteArray(),java.nio.charset.StandardCharsets.US_ASCII);}
                        String destination=ManagerSetup.install(ssh,selected,plan,operation,template,message->runOnUiThread(()->{if(!isDestroyed())show(message);}));
                        boolean saved=getPreferences(MODE_PRIVATE).edit().putString("manager_setup_receipt","INSTALLED - HMI STARTUP BLOCKED\n"+receipt).commit();
                        return "Manager installed in final locations\nTools: "+destination+"\nPlugin: /fs/sda0/opt/hmi/ID5/data/ro/Plugins/NpmManager\nKit: "+selected.digest()+"\n\nApplication volume returned read-only. No restart performed. HMI startup is still blocked by the native firmware/arm checks; installation does not establish hardware compatibility. No automatic boot recovery has been configured."+(saved?"":"\nWarning: completed receipt could not be saved on phone.");
                    }catch(Exception e){throw new IOException("Setup completion unconfirmed. Do not retry automatically. Reference: "+operation+". Inspect the persistent installation journal and retained transaction files; changes may already have reached final paths. "+e.getMessage(),e);}
                });
            }).show();
    }
    private void discover() {
        if(ui.wifiMode())discoverWifi();else discoverEnetVehicle(false);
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
            if(generation!=unlockGeneration || ui.wifiMode() || vehicles.isEmpty())return;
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
    private void discoverWifi(){
        String originalHost=host.getText().toString();int generation=unlockGeneration;
        run(()->{
            Network network=CarWifi.network(this);
            ConnectivityManager cm=(ConnectivityManager)getSystemService(CONNECTIVITY_SERVICE);
            LinkProperties properties=cm.getLinkProperties(network);
            java.util.List<String> candidates=CarWifi.candidates(properties);
            java.util.List<String> hosts=CarWifi.discover(network,properties,message->sessionLog.record("DISCOVERY","Wi-Fi probe",message));
            if(generation!=unlockGeneration || !network.equals(CarWifi.network(this)))throw new IOException("Wi-Fi check cancelled or network changed; results discarded");
            if(!candidates.equals(CarWifi.candidates(cm.getLinkProperties(network))))throw new IOException("Wi-Fi addresses changed; check again");
            runOnUiThread(()->{
                if(isDestroyed() || generation!=unlockGeneration || !ui.wifiMode())return;
                ui.detected.setText("Wi-Fi SSH candidates: "+hosts+"\nPhone addresses: "+safeWifiLinks(properties)+"\nNo vehicle identity was queried. A candidate is not yet a verified QNX HU.");
                if(!host.getText().toString().equals(originalHost))return;
                if(hosts.size()==1)setDiscoveredHost(hosts.get(0));
                else if(hosts.size()>1)new AlertDialog.Builder(this).setTitle("Choose a Wi-Fi SSH candidate").setItems(hosts.toArray(new String[0]),(d,i)->setDiscoveredHost(hosts.get(i))).setNegativeButton("Keep manual address",null).show();
            });
            return "CarPlay Wi-Fi check finished: "+hosts.size()+" SSH candidates. Addresses: "+hosts+". Phone addresses: "+CarWifi.links(properties)+".\nOnly port 22 on at most four on-link CarPlay/gateway addresses was checked. No login, activation, upload or network change was performed.\n"+(hosts.isEmpty()?"No reply does not prove SSH is disabled. Check the Wi-Fi address and advanced SSH port manually, or use ENET. The firewall or SSH binding may prevent Wi-Fi access; this app does not change either.":"Choose Connect automatically in SSH. Confirm a new HU key once; saved keys are checked automatically.");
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
        if(ui.wifiMode()){show("SSH activation requires ENET. Wi-Fi mode uses existing SSH only.");return;}
        discoverEnetVehicle(true);
    }
    private void confirmUnlock(Network car,VehicleDiscovery.Vehicle selected){
        long expires=android.os.SystemClock.elapsedRealtime()+60000;int generation=unlockGeneration;
        new AlertDialog.Builder(this).setTitle("Enable SSH on this vehicle?")
            .setMessage("VIN: "+selected.vin()+"\nDiagnostic gateway: "+selected.gateway()+"\n\nThe HU SSH address will be found after activation. Confirm this is your vehicle, parked with stable power. The third-party service pretzel.bavarian-aa.uk receives VIN, MAC, diagnostic address and diagnostic traffic, and sends filtered commands to the vehicle. Cancellation cannot undo commands already sent.")
            .setNegativeButton("Cancel",(dialog,which)->sessionLog.record("ACTION","SSH activation cancelled before relay",""))
            .setNeutralButton("SSH already enabled",(dialog,which)->{
                if(generation!=unlockGeneration || ui.wifiMode())return;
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
                    if(generation!=unlockGeneration || ui.wifiMode())return;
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
            else if(found.size()>1)new AlertDialog.Builder(this).setTitle("Choose the HU SSH address").setItems(found.toArray(new String[0]),(dialog,index)->{if(generation==unlockGeneration && !ui.wifiMode())connectDiscoveredHost(found.get(index));})
                .setNegativeButton("Cancel",(dialog,which)->sessionLog.record("ACTION","SSH selection cancelled","")).show();
        });
    }
    private Network ethernet() throws Exception {
        ConnectivityManager cm=(ConnectivityManager)getSystemService(CONNECTIVITY_SERVICE);
        Network found=null;
        for (Network n:cm.getAllNetworks()) {
            NetworkCapabilities caps=cm.getNetworkCapabilities(n);
            if (caps!=null && caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) && !caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) {
                if (found!=null) throw new Exception("Multiple Ethernet networks; disconnect extra adapters"); found=n;
            }
        }
        if(found==null) throw new Exception("No Android Ethernet network. Tethering mode may require a different network adapter implementation.");
        return found;
    }
    private void watchConnectionNetwork(){
        ConnectivityManager cm=(ConnectivityManager)getSystemService(CONNECTIVITY_SERVICE);
        networkWatcher=new ConnectivityManager.NetworkCallback(){
            @Override public void onLost(Network network){
                if(!network.equals(sshNetwork))return;
                ssh.close();sshNetwork=null;cancelUnlock();
                runOnUiThread(()->{if(!isDestroyed()){managerPlan=null;refresh();show("HU connection network was lost. SSH closed; no automatic reconnect or retry. Any in-progress report must be collected again.");}});
            }
        };
        try{cm.registerNetworkCallback(new NetworkRequest.Builder()
                .removeCapability(NetworkCapabilities.NET_CAPABILITY_TRUSTED)
                .removeCapability(NetworkCapabilities.NET_CAPABILITY_NOT_RESTRICTED)
                .removeCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN).build(),networkWatcher);}
        catch(RuntimeException e){networkWatcher=null;show("Network monitoring is unavailable. Connection loss will be detected by SSH timeouts.");}
    }
    private void run(Callable<String> job){run(job,null);}
    private void run(Callable<String> job,Runnable onSuccess){
        if(busy){show("An operation is running");return;}
        long started=System.nanoTime();sessionLog.record("OPERATION","Started","");
        busy=true;refresh();show("Working...");
        final boolean unlockJob=unlocking;final int generation=unlockGeneration;
        worker.execute(()->{
            String result;boolean success=false;
            try{result=job.call();success=true;}catch(Exception e){result=e.getClass().getSimpleName()+": "+e.getMessage();sessionLog.record("ERROR","Operation failed",exceptionDetail(e));}
            sessionLog.record("OPERATION",success?"Completed":"Failed","Duration ms: "+TimeUnit.NANOSECONDS.toMillis(System.nanoTime()-started));
            final String text=result;final boolean completed=success;
            runOnUiThread(()->{
                busy=false;unlocking=false;
                if(!isDestroyed()){
                    refresh();show(unlockJob&&generation!=unlockGeneration?"Activation cancelled. Commands already sent cannot be undone; no automatic retry.":text);
                    if(completed && onSuccess!=null)onSuccess.run();
                }
            });
        });
    }
    private void show(String s) { if(sessionLog!=null)sessionLog.record("UI","Message",s);if(ui!=null)ui.message(s); }
    private static String exceptionDetail(Throwable error){
        StringBuilder text=new StringBuilder();int depth=0;
        while(error!=null && depth++<4){text.append(error.getClass().getName()).append(": ").append(error.getMessage()).append('\n');int count=0;for(StackTraceElement frame:error.getStackTrace()){if(count++>=8)break;text.append("  at ").append(frame).append('\n');}error=error.getCause();}
        return text.toString();
    }
    private static String safeWifiLinks(LinkProperties properties){try{return CarWifi.links(properties).toString();}catch(Exception e){return "unavailable";}}
    private void collectWireless(){
        if(busy)return;
        String[] labels={"Android Auto running","Android Auto stopped","Android Auto state not specified"};
        new AlertDialog.Builder(this).setTitle("Capture Wi-Fi diagnostics")
            .setItems(labels,(dialog,index)->{
                int generation=unlockGeneration;String mode=ui.wifiMode()?"Wi-Fi mode":"ENET mode";ui.select(4);
                run(()->{
                    String snapshot=WirelessDiagnostics.phone(this,labels[index]+"; "+mode,appVersion,true,()->generation==unlockGeneration && !isDestroyed(),message->runOnUiThread(()->{if(!isDestroyed())show(message);}));
                    wirelessEvidence.add("phone.0",sessionLog.redact(snapshot));
                    return "Phone wireless snapshot saved privately. No login, activation or vehicle changes. Collect HU network details through existing ENET SSH, then Save wireless report. You can capture another phone snapshot with Android Auto in a different state.";
                },()->ui.wireless(wirelessEvidence.ready(),"Phone snapshot captured. Save the combined report, or add HU network details through existing SSH."));
            }).setNegativeButton("Cancel",null).show();
    }
    private void collectHuNetwork(){
        if(busy || !ssh.isConnected()){show("Connect existing SSH over ENET first. This collector never enables SSH or changes networking.");return;}
        int generation=unlockGeneration;ui.select(4);
        run(()->{
            HuNetworkCollector.collect(ssh,appVersion,()->generation==unlockGeneration && !isDestroyed(),message->runOnUiThread(()->{if(!isDestroyed())show(message);}),
                (key,snapshot)->wirelessEvidence.add(key,sessionLog.redact(snapshot)));
            return "HU network snapshots saved privately, including unavailable checks and exit codes. No configuration, firewall, processes or files on the HU were changed. Add a phone Wi-Fi snapshot, then Save wireless report. Successful collection does not prove wireless access.";
        },()->ui.wireless(wirelessEvidence.ready(),"HU network evidence captured. Missing tools and failed commands remain visible in the report."));
    }
    private void saveWireless(){
        if(busy || !wirelessEvidence.ready())return;
        pendingWirelessExport=wirelessEvidence.bytes();
        String stamp=java.time.format.DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss").withZone(java.time.ZoneOffset.UTC).format(java.time.Instant.now());
        Intent picker=new Intent(Intent.ACTION_CREATE_DOCUMENT);picker.addCategory(Intent.CATEGORY_OPENABLE);picker.setType("text/plain");picker.putExtra(Intent.EXTRA_TITLE,"nbt-wireless-"+stamp+".txt");
        try{startActivityForResult(picker,SAVE_WIRELESS);}catch(android.content.ActivityNotFoundException e){pendingWirelessExport=null;show("No document picker available to save the wireless report");}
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
        if(request==SAVE_WIRELESS){
            byte[] snapshot=pendingWirelessExport;pendingWirelessExport=null;
            if(result!=RESULT_OK || data==null || data.getData()==null)return;
            if(snapshot==null){show("Export snapshot was lost after screen recreation. The private wireless snapshots remain available; save again.");return;}
            Uri target=data.getData();if(!"content".equals(target.getScheme())){show("Expected a destination from Android's document picker");return;}
            run(()->{try(java.io.OutputStream out=getContentResolver().openOutputStream(target,"wt")){if(out==null)throw new IOException("Cannot open report destination");out.write(snapshot);out.flush();}return "Wireless report saved. Nothing was sent automatically. Review addresses and redacted remote output before sharing.";});return;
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
    protected void onDestroy() {
        if(networkWatcher!=null){try{((ConnectivityManager)getSystemService(CONNECTIVITY_SERVICE)).unregisterNetworkCallback(networkWatcher);}catch(RuntimeException ignored){}}
        sessionLog.record("LIFECYCLE","Activity destroyed","SSH closed; no automatic reconnect");
        cancelUnlock();ssh.close();sshNetwork=null;worker.shutdownNow();super.onDestroy();
    }
}
