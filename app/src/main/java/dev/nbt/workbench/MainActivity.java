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
    private static final int PICK_PACKAGE = 100;
    public void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE);
        ui = new WorkbenchUi(this);
        host=ui.host; port=ui.port; user=ui.user; password=ui.password; pin=ui.pin; gateway=ui.gateway; legacy=ui.legacy;
        ui.connect.setOnClickListener(v -> {
            if(!validHost(host) || !validPort()) return;
            try { Commands.pin(pin.getText().toString().trim()); } catch(Exception e) { pin.setError(e.getMessage()); pin.requestFocus(); return; }
            String h=host.getText().toString().trim(), u=user.getText().toString().trim(), p=password.getText().toString(), k=pin.getText().toString().trim();
            if(!u.matches("[a-zA-Z0-9_-]{1,32}")) { user.setError("Enter a valid SSH username"); return; }
            String portText=port.getText().toString().trim(); boolean old=legacy.isChecked(); password.setText("");
            run(() -> { ssh.connect(ethernet(), h, Integer.parseInt(portText), u, p, k, old); return "Connected. Host fingerprint verified."; });
        });
        ui.inventory.setOnClickListener(v -> diagnostic(Commands.INVENTORY));
        ui.logs.setOnClickListener(v -> diagnostic(Commands.LOGS));
        ui.status.setOnClickListener(v -> diagnostic(Commands.STATUS));
        ui.disconnect.setOnClickListener(v -> { cancelUnlock(); ssh.close(); refresh(); show("Disconnected. Commands already sent to the vehicle cannot be undone."); });
        ui.enable.setOnClickListener(v -> { if(validHost(gateway)) prepareUnlock(); });
        ui.cancel.setOnClickListener(v -> { cancelUnlock(); show("Cancellation requested. Vehicle state may have changed; no automatic retry."); });
        ui.pick.setOnClickListener(v -> {
            if(busy) return;
            Intent picker=new Intent(Intent.ACTION_OPEN_DOCUMENT); picker.addCategory(Intent.CATEGORY_OPENABLE); picker.setType("application/zip");
            try { startActivityForResult(picker,PICK_PACKAGE); } catch(android.content.ActivityNotFoundException e) { show("No document picker available on this device."); ui.select(3); }
        });
    }
    private boolean validHost(EditText field) {
        try { Commands.host(field.getText().toString().trim()); field.setError(null); return true; }
        catch(Exception e) { field.setError(e.getMessage()); field.requestFocus(); return false; }
    }
    private boolean validPort() {
        try { int value=Integer.parseInt(port.getText().toString().trim()); if(value<1||value>65535) throw new NumberFormatException(); return true; }
        catch(NumberFormatException e) { port.setError("Use a port from 1 to 65535"); port.requestFocus(); return false; }
    }
    private void diagnostic(String command) { ui.select(3); run(() -> ssh.read(command)); }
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
                        if(sshHost.isEmpty()) return result+"\nEnter the HU SSH address separately; it may differ from the gateway. SSH access has not been verified.";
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
            if (caps!=null && caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) {
                if (found!=null) throw new Exception("Multiple Ethernet networks; disconnect extra adapters"); found=n;
            }
        }
        if(found==null) throw new Exception("No Android Ethernet network. Tethering mode may require a different network adapter implementation.");
        return found;
    }
    private void run(Callable<String> job) {
        if(busy) { show("An operation is running"); return; } busy=true; refresh(); show("Working…");
        final boolean unlockJob=unlocking; final int generation=unlockGeneration;
        worker.execute(() -> { String result; try { result=job.call(); } catch(Exception e) { result=e.getClass().getSimpleName()+": "+e.getMessage(); }
            final String text=result; runOnUiThread(() -> { busy=false; unlocking=false; if(!isDestroyed()) { refresh(); show(unlockJob && generation!=unlockGeneration ? "Activation cancelled. Commands already sent cannot be undone; no automatic retry." : text); } }); });
    }
    private void show(String s) { if(ui!=null) ui.message(s); }
    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request,result,data);
        if(request!=PICK_PACKAGE || result!=RESULT_OK || data==null || data.getData()==null) return;
        Uri uri=data.getData();
        ui.select(3);
        run(() -> {
            try(InputStream input=getContentResolver().openInputStream(uri)) {
                if(input==null) throw new IOException("Cannot open selected document");
                return PackageInspector.inspect(input).summary();
            }
        });
    }
    protected void onDestroy() { cancelUnlock(); ssh.close(); worker.shutdownNow(); super.onDestroy(); }
}
