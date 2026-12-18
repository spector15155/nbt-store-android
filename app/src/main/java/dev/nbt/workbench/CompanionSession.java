package dev.nbt.workbench;

import android.os.*;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

/** Retained data and work, with no owned View or Activity. */
final class CompanionSession {
    final String id=ManagerSetup.newOperation();
    String catalogNote="";
    final RetainedTask task=new RetainedTask(r->new Handler(Looper.getMainLooper()).post(r));
    java.lang.ref.WeakReference<CompanionActivity> owner=new java.lang.ref.WeakReference<>(null);
    Bundle navigation;
    final Object enetOwner=new Object();
    long enetRevision=-1;
    String lastHost="";
    long renderedRoute=-1;
    long wiredOverviewGeneration=-1;
    volatile HuOverview wiredOverview=HuOverview.empty(),bluetoothOverview=HuOverview.empty();
    volatile String bluetoothStage="";
    volatile BluetoothCompanion.Stage bluetoothPhase;
    volatile BluetoothCompanion.Stage lastBluetoothProgress;
    volatile boolean bluetoothNeedsAttention;
    volatile boolean userDisconnected;
    volatile int bluetoothAttempts=1;
    volatile long nextPing;
    volatile boolean restartRequested;
    volatile boolean agentStopped;
    volatile boolean refreshAfterAction;
    volatile int listenerRevision;
    long pausedAt;
    volatile boolean bluetoothOverviewRead;
    String deferredArchive;
    String bundledAgentVersion="";
    java.util.function.Consumer<CompanionActivity> afterKitReady;
    volatile boolean bluetoothPairingProblem;
    boolean bluetoothPermissionDenied;
    volatile HuOverview lastObservedOverview=HuOverview.empty();
    String lastFailure="";
    String bundledVersion="Unverified",bundledDigest="";
    volatile boolean catalogLoaded,catalogFailed;
    volatile boolean downloading;
    final java.util.concurrent.atomic.AtomicBoolean cancelDownload=new java.util.concurrent.atomic.AtomicBoolean();
    final Map<String,String> downloads=new ConcurrentHashMap<>();
    String selectionError="";
    final ExecutorService catalogWorker=Executors.newSingleThreadExecutor(r->{Thread t=new Thread(r,"store-catalog-reader");t.setDaemon(true);return t;});
    volatile boolean catalogBusy;
    CatalogRepository catalog;
    SessionLog sessionLog;
    volatile BluetoothCompanion.Lease lease;
    volatile BluetoothCompanion bluetooth;
    final AtomicBoolean listening=new AtomicBoolean();
    volatile CompanionClient.Status status;
    volatile CompanionClient.AgentState agentState;
    String selectedAddress;
    List<CatalogRelease> releases=new ArrayList<>();
    Map<String,String> inventory=Map.of();
    volatile boolean inventoryConfirmed,taskBusy;
    ManagerBundle.ImportedBundle storeBundle;
    File storeArchive;
    String storeVersion;
    NbtpkgArchive.Verified nbtpkg;
    volatile boolean openVerifiedPackage;
    boolean checkStartupOnBluetooth;

}
