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
    private static final int PICK_MANAGER = 101, SAVE_HU_REPORT = 102;
    private HuDiagnosticReport lastHuReport;
    private byte[] pendingReportExport;
    private String selectedKitName="Bundled store";
    private ManagerBundle.ImportedBundle managerBundle;
    private ManagerSetup.Plan managerPlan;
    private volatile Network sshNetwork;
    private ConnectivityManager.NetworkCallback networkWatcher;
    public void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE);
        ui = new WorkbenchUi(this);
        host=ui.host; port=ui.port; user=ui.user; password=ui.password; pin=ui.pin; gateway=ui.gateway; legacy=ui.legacy;
        ui.transport.setOnCheckedChangeListener((group,id)->{
            cancelUnlock();managerPlan=null;host.setText("");pin.setText("");password.setText("");gateway.setText("");port.setText("22");ui.routeChanged();
        });
        ui.wifiSettings.setOnClickListener(v->{
            try{startActivity(new Intent(android.provider.Settings.ACTION_WIFI_SETTINGS));}
            catch(android.content.ActivityNotFoundException e){show("Open Wi-Fi in Android settings and keep the existing CarPlay connection.");}
        });
        ui.connect.setOnClickListener(v -> {
            if(!validHost(host) || !validPort()) return;
            try { Commands.pin(pin.getText().toString().trim()); } catch(Exception e) { pin.setError(e.getMessage()); pin.requestFocus(); return; }
            String h=host.getText().toString().trim(), u=user.getText().toString().trim(), p=password.getText().toString(), k=pin.getText().toString().trim();
            if(!u.matches("[a-zA-Z0-9_-]{1,32}")) { user.setError("Enter a valid SSH username"); return; }
            String portText=port.getText().toString().trim(); boolean old=legacy.isChecked(); password.setText("");
            boolean wifi=ui.wifiMode();int generation=unlockGeneration;
            run(() -> {
                if(wifi && networkWatcher==null)throw new IOException("Wi-Fi network monitoring is unavailable. Restart the app or use ENET; wireless access was not opened.");
                Network selected=wifi?CarWifi.network(this):ethernet();
                if(wifi)CarWifi.requireHost(((ConnectivityManager)getSystemService(CONNECTIVITY_SERVICE)).getLinkProperties(selected),h);
                if(generation!=unlockGeneration)throw new IOException("Connection cancelled");
                sshNetwork=selected;
                try{
                    ssh.connect(selected,h,Integer.parseInt(portText),u,p,k,old,wifi);
                    if(generation!=unlockGeneration || !selected.equals(wifi?CarWifi.network(this):ethernet()))throw new IOException("Connection network changed; no automatic reconnect");
                    if(wifi)CarWifi.requireHost(((ConnectivityManager)getSystemService(CONNECTIVITY_SERVICE)).getLinkProperties(selected),h);
                }catch(Exception e){ssh.close();sshNetwork=null;throw e;}
                return wifi?"Connected over CarPlay Wi-Fi. Host fingerprint verified. Open Collect HU report or read status/logs. This session cannot install files or enable SSH.":"Connected over ENET. Host fingerprint verified. Continue to Version or Install.";
            },()->{if(ssh.isConnected()){if(wifi)ui.select(4);else ui.offerVersion();}});
        });
        ui.detect.setOnClickListener(v -> discover());
        ui.collectReport.setOnClickListener(v->collectHuReport());
        ui.exportReport.setOnClickListener(v->saveHuReport());
        ui.inventory.setOnClickListener(v -> diagnostic(Commands.INVENTORY));
        ui.logs.setOnClickListener(v -> diagnostic(Commands.LOGS));
        ui.status.setOnClickListener(v -> diagnostic(Commands.STATUS));
        ui.disconnect.setOnClickListener(v -> { cancelUnlock(); ssh.close();sshNetwork=null; refresh(); show("Disconnected. Commands already sent to the vehicle cannot be undone."); });
        ui.enable.setOnClickListener(v -> { if(validHost(gateway)) prepareUnlock(); });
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
        loadBundledStore();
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
            .setNegativeButton("Cancel",null).setPositiveButton("Install manager",(d,w)->{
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
        if(ui.wifiMode()){discoverWifi();return;}
        String originalHost=host.getText().toString(), originalGateway=gateway.getText().toString();
        int generation=unlockGeneration;
        run(() -> {
            Network network=ethernet();
            ConnectivityManager cm=(ConnectivityManager)getSystemService(CONNECTIVITY_SERVICE);
            LinkProperties links=cm.getLinkProperties(network);
            if(links==null) throw new IOException("Ethernet link information is unavailable");
            java.util.List<VehicleDiscovery.Vehicle> vehicles=AutoDiscovery.vehicles(network,links);
            if(Thread.currentThread().isInterrupted() || generation!=unlockGeneration) throw new IOException("Discovery cancelled");
            runOnUiThread(() -> { if(!isDestroyed()) show("Vehicle query complete. Looking for SSH hosts…"); });
            java.util.List<String> hosts=AutoDiscovery.sshHosts(network,links);
            if(!network.equals(ethernet()) || generation!=unlockGeneration) throw new IOException("Network changed or discovery cancelled; results discarded");
            runOnUiThread(() -> {
                if(isDestroyed() || generation!=unlockGeneration) return;
                ui.detected.setText(vehicles.size()+" vehicle replies · "+hosts.size()+" SSH candidates\nSSH identity still requires a verified host key.");
                Runnable chooseHosts=() -> {
                    if(!host.getText().toString().equals(originalHost)) return;
                    if(hosts.size()==1) setDiscoveredHost(hosts.get(0));
                    else if(hosts.size()>1) new AlertDialog.Builder(this).setTitle("Choose an SSH candidate")
                        .setItems(hosts.toArray(new String[0]),(d,i)->setDiscoveredHost(hosts.get(i))).setNegativeButton("Keep manual address",null).show();
                };
                if(!gateway.getText().toString().equals(originalGateway)) { chooseHosts.run(); return; }
                if(vehicles.size()==1) { setDiscoveredVehicle(vehicles.get(0)); chooseHosts.run(); }
                else if(vehicles.size()>1) {
                    String[] labels=new String[vehicles.size()];
                    for(int i=0;i<labels.length;i++) labels[i]=vehicles.get(i).vin()+" · "+vehicles.get(i).gateway();
                    new AlertDialog.Builder(this).setTitle("Choose your vehicle").setItems(labels,(d,i)->{setDiscoveredVehicle(vehicles.get(i));chooseHosts.run();})
                        .setNegativeButton("Keep manual address",(d,w)->chooseHosts.run()).show();
                } else chooseHosts.run();
            });
            return "Discovery finished: "+vehicles.size()+" vehicle replies, "+hosts.size()+" SSH candidates.\nReturn to Access to review the detected values. No match does not prove the HU is absent or SSH is disabled. Manual addresses remain available.";
        });
    }
    private void discoverWifi(){
        String originalHost=host.getText().toString();int generation=unlockGeneration;
        run(()->{
            Network network=CarWifi.network(this);
            ConnectivityManager cm=(ConnectivityManager)getSystemService(CONNECTIVITY_SERVICE);
            LinkProperties properties=cm.getLinkProperties(network);
            java.util.List<String> candidates=CarWifi.candidates(properties);
            java.util.List<String> hosts=CarWifi.discover(network,properties);
            if(generation!=unlockGeneration || !network.equals(CarWifi.network(this)))throw new IOException("Wi-Fi check cancelled or network changed; results discarded");
            if(!candidates.equals(CarWifi.candidates(cm.getLinkProperties(network))))throw new IOException("Wi-Fi addresses changed; check again");
            runOnUiThread(()->{
                if(isDestroyed() || generation!=unlockGeneration || !ui.wifiMode())return;
                ui.detected.setText("Wi-Fi: "+hosts.size()+" SSH candidates from "+candidates.size()+" local addresses.\nNo VIN or vehicle identity was queried. Verify the SSH key independently.");
                if(!host.getText().toString().equals(originalHost))return;
                if(hosts.size()==1)setDiscoveredHost(hosts.get(0));
                else if(hosts.size()>1)new AlertDialog.Builder(this).setTitle("Choose a Wi-Fi SSH candidate").setItems(hosts.toArray(new String[0]),(d,i)->setDiscoveredHost(hosts.get(i))).setNegativeButton("Keep manual address",null).show();
            });
            return "CarPlay Wi-Fi check finished: "+hosts.size()+" SSH candidates.\nOnly port 22 on at most four on-link CarPlay/gateway addresses was checked. No login, activation, upload or network change was performed.\n"+(hosts.isEmpty()?"No reply does not prove SSH is disabled. Check the Wi-Fi address and advanced SSH port manually, or use ENET. The firewall or SSH binding may prevent Wi-Fi access; this app does not change either.":"Continue to SSH and use a host fingerprint verified through a trusted connection.");
        });
    }
    private void setDiscoveredHost(String address) {
        if(!address.equals(host.getText().toString().trim())) pin.setText("");
        host.setText(address); port.setText("22");ui.vehicleReady();ui.offerAccess();
    }
    private void setDiscoveredVehicle(VehicleDiscovery.Vehicle vehicle) {
        gateway.setText(vehicle.gateway());ui.vehicleReady();ui.offerAccess();
        ui.detected.setText("VIN: "+vehicle.vin()+"\nGateway: "+vehicle.gateway()+"\nMAC: "+vehicle.mac()+" · Diagnostic address: "+vehicle.diag()+"\nVerify the SSH candidate separately.");
    }
    private boolean validHost(EditText field) {
        try { Commands.host(field.getText().toString().trim()); field.setError(null); return true; }
        catch(Exception e) { field.setError(e.getMessage()); field.requestFocus(); return false; }
    }
    private boolean validPort() {
        try { int value=Integer.parseInt(port.getText().toString().trim()); if(value<1||value>65535) throw new NumberFormatException(); return true; }
        catch(NumberFormatException e) { port.setError("Use a port from 1 to 65535"); port.requestFocus(); return false; }
    }
    private void diagnostic(String command) { ui.select(4); run(() -> ssh.read(command)); }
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
    private void prepareUnlock() {
        if(ui.wifiMode()){show("SSH activation requires ENET. Wi-Fi mode uses existing SSH only.");return;}
        String address=gateway.getText().toString().trim();
        unlocking=true;
        int generation=unlockGeneration;
        run(() -> {
            Network car=ethernet(); internet();
            VehicleDiscovery.Vehicle selected=VehicleDiscovery.query(car,address);
            runOnUiThread(() -> { if(!isDestroyed() && !isFinishing() && generation==unlockGeneration) confirmUnlock(car,selected); });
            return "Vehicle identified. Check the VIN before enabling SSH.";
        });
    }
    private void confirmUnlock(Network car, VehicleDiscovery.Vehicle selected) {
        long expires=android.os.SystemClock.elapsedRealtime()+60000;
        int generation=unlockGeneration;
        new AlertDialog.Builder(this).setTitle("Enable SSH on this vehicle?")
            .setMessage("VIN: "+selected.vin()+"\nGateway: "+selected.gateway()+
                "\n\nConfirm that this is your vehicle, parked with stable power. The third-party service pretzel.bavarian-aa.uk receives VIN, MAC, diagnostic address and diagnostic traffic, and sends commands to the vehicle.\n\nThis implementation is not HU-tested. Unexpected commands stop activation. Cancellation cannot undo commands already sent.")
            .setNegativeButton("Cancel",null)
            .setPositiveButton("Confirm and enable",(dialog,which) -> {
                if(android.os.SystemClock.elapsedRealtime()>expires) { show("Confirmation expired. Identify the vehicle again."); return; }
                String sshHost=host.getText().toString().trim(), sshPort=port.getText().toString().trim();
                unlocking=true;
                run(() -> {
                    if(!car.equals(ethernet())) throw new IOException("Ethernet network changed; identify again");
                    Network online=internet();
                    if(!selected.equals(VehicleDiscovery.query(car,selected.gateway()))) throw new IOException("Vehicle identity changed");
                    UnlockSession session=new UnlockSession();
                    synchronized(this) {
                        if(generation!=unlockGeneration || Thread.currentThread().isInterrupted()) throw new IOException("SSH activation cancelled");
                        activeUnlock=session;
                    }
                    try {
                        String result=session.enable(car,online,selected.gateway(),selected.diag(),selected.mac(),selected.vin(),
                            message -> runOnUiThread(() -> { if(!isDestroyed() && activeUnlock==session) show(message); }));
                        if(sshHost.isEmpty()) {
                            if(generation!=unlockGeneration) return result+"\nCancelled before SSH discovery. Remote commands cannot be undone.";
                            LinkProperties links=((ConnectivityManager)getSystemService(CONNECTIVITY_SERVICE)).getLinkProperties(car);
                            if(links==null) return result+"\nEthernet disappeared. SSH access has not been verified.";
                            java.util.List<String> candidates=AutoDiscovery.sshHosts(car,links);
                            runOnUiThread(() -> {
                                if(isDestroyed() || generation!=unlockGeneration || !host.getText().toString().trim().isEmpty()) return;
                                if(candidates.size()==1) setDiscoveredHost(candidates.get(0));
                                else if(candidates.size()>1) new AlertDialog.Builder(this).setTitle("Choose an SSH candidate")
                                    .setItems(candidates.toArray(new String[0]),(d,i)->setDiscoveredHost(candidates.get(i))).setNegativeButton("Cancel",null).show();
                            });
                            return result+"\nFound "+candidates.size()+" SSH candidates. Review the address in Access and verify its host key. No automatic login or activation retry.";
                        }
                        try {
                            boolean reachable=VehicleDiscovery.sshAvailable(car,sshHost,Integer.parseInt(sshPort));
                            return result+(reachable?"\nSSH banner received. Connect using the verified host key.":"\nNo SSH banner received at the entered HU address. Do not automatically repeat activation.");
                        } catch(Exception e) { return result+"\nSSH verification failed; check the HU address and port separately."; }
                    } finally { session.close(); activeUnlock=null; }
                });
            }).show();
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
        busy=true;refresh();show("Working...");
        final boolean unlockJob=unlocking;final int generation=unlockGeneration;
        worker.execute(()->{
            String result;boolean success=false;
            try{result=job.call();success=true;}catch(Exception e){result=e.getClass().getSimpleName()+": "+e.getMessage();}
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
    private void show(String s) { if(ui!=null) ui.message(s); }
    @Override protected void onActivityResult(int request,int result,Intent data){
        super.onActivityResult(request,result,data);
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
        cancelUnlock();ssh.close();sshNetwork=null;worker.shutdownNow();super.onDestroy();
    }
}
