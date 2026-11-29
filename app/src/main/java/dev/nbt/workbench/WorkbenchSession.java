package dev.nbt.workbench;

import android.net.Network;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;

/** Shared ENET data/work while the app owns this workspace. No Activity or View fields. */
final class WorkbenchSession {
    final RetainedTask task=new RetainedTask(r->new Handler(Looper.getMainLooper()).post(r));
    final String id=ManagerSetup.newOperation();
    String actionLabel="Check package",vehicleHintIdentity="";
    final SshClient ssh=new SshClient();
    int page=WorkbenchUi.CONNECT;
    Bundle navigation;
    java.io.File selectedArchive;
    boolean localArchive;
    String installedKit="UNKNOWN",installedLabel="On HU: connect to read the kit reference";
    long installedProbeGeneration=-1;
    long connectionRevision;
    String installationMessage;
    volatile String removalReadiness="";
    String lifecycleTarget="";
    long installationMessageGeneration=-1;
    String resultTarget="";
    long resultGeneration=-1;
    long confirmationGeneration;
    boolean installedResult,alreadyInstalledResult,selectionRequired;
    boolean unlocking;
    volatile UnlockSession activeUnlock;
    volatile int unlockGeneration;
    boolean busy;
    byte[] lastRecoveryReport,pendingRecoveryReport;
    long pendingFirmwareGeneration=-1,pendingStartupGeneration=-1,pendingPluginsGeneration=-1;
    byte[] lastStoreCheck,pendingStoreCheck;
    HuDiagnosticReport lastHuReport;
    byte[] pendingReportExport,pendingLogExport,lastStorePlan,pendingStorePlan;
    SessionLog sessionLog;
    String selectedKitName="Bundled store";
    ManagerBundle.ImportedBundle managerBundle;
    SshTrustStore hostTrust;
    volatile Network sshNetwork;
    boolean activationConfirmed;
    String appVersion="unknown";
    EnetEvidence enetEvidence;
    byte[] pendingEnetExport;
}
