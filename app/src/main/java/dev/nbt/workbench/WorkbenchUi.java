package dev.nbt.workbench;

import android.app.Activity;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.InputType;
import android.view.View;
import android.widget.*;
import java.util.ArrayList;
import java.util.List;

/** Task-specific ENET screens with one primary installation action. */
final class WorkbenchUi {
    static final int CONNECT=0, INSTALL=3, ACTIVITY=4;
    static final int INK=0xfff1f5fa, MUTED=0xffa5b3c5, TEAL=0xff50d6c5;
    private static final int BACKGROUND=0xff0d1118, SURFACE=0xff171e2a, FIELD=0xff202a39;
    private final Activity activity;
    private final LinearLayout root,pages;
    private final List<ScrollView> screens=new ArrayList<>();
    private final List<Button> actions=new ArrayList<>(),diagnostics=new ArrayList<>();
    final EditText host,port,user,password,pin,gateway,proxyHost,proxyPort;
    final CheckBox legacy,customCredentials,manualGateway;
    final TextView output,detected,managerStatus;
    final Button connect,disconnect,enable,cancel,inventory,logs,status,detect,pickManager,useBundled,installStore,compareHmi,findLauncher,collectReport,exportReport,collectStorePlan,exportStorePlan,tetherSettings,forgetHost,findExistingSsh;
    private final TextView routeHelp,companionGate;
    private final TextView connection,operation,installState,reportStatus,storeStatus,installConnection,installedVersion;
    private final Button back;
    private int entry=CONNECT;
    private String installedKit="UNKNOWN";
    private boolean reportReady,storeReady;
    private java.util.function.Consumer<String> audit=label->{};
    final Button saveSessionLog,cleanupOldVersions,testLiveUnload,startCompanion,startInstalledStore,installSelected;
    final Button checkStore,saveStoreCheck,exportFirmware,exportPlugins;
    final Button checkRecovery,saveRecoveryReport,exportStartup;
    private final TextView recoveryStatus;
    private boolean recoveryReportReady;
    private final TextView storeCheckStatus;
    private boolean storeCheckReady;
    final Button collectHuNetwork,saveEnetReport;
    private final TextView enetReportStatus,ethernetStatus,carStatus,huStatus,liveDetail;
    private boolean enetReportReady;
    private final ProgressBar progress;
    private final Button installationConnect,diagnosticConnect;
    private final LinearLayout connectionTools,packageOptions,startOptions;
    final Button reconcileOperation;
    private final Button done;
    private boolean blocked,manualAllowed=true,completed,alreadyInstalled,enetReady;
    private final Button connectionToolsToggle;
    private boolean companionSetup;
    private boolean connectedNow,kitReady,busyNow;
    private String installationMessage;
    private int current;

    WorkbenchUi(Activity a){
        activity=a;
        root=column();root.setBackgroundColor(BACKGROUND);
        root.setOnApplyWindowInsetsListener((v,insets)->{v.setPadding(insets.getSystemWindowInsetLeft(),insets.getSystemWindowInsetTop(),insets.getSystemWindowInsetRight(),insets.getSystemWindowInsetBottom());return insets;});
        LinearLayout header=new LinearLayout(a);header.setGravity(android.view.Gravity.CENTER_VERTICAL);header.setPadding(dp(12),dp(12),dp(20),dp(12));
        back=plainButton("");StoreIcon backIcon=new StoreIcon(StoreIcon.BACK,INK);backIcon.setBounds(0,0,dp(24),dp(24));back.setCompoundDrawables(backIcon,null,null,null);back.setPadding(dp(12),0,dp(12),0);back.setContentDescription("Back to the previous screen");back.setOnClickListener(v->activity.onBackPressed());header.addView(back,new LinearLayout.LayoutParams(dp(64),dp(48)));
        LinearLayout titles=column();titles.setPadding(dp(12),0,0,0);TextView brand=text("NBT STORE / HEAD UNIT",11,TEAL);brand.setLetterSpacing(.1f);titles.addView(brand);
        connection=text("Connection",22,INK);connection.setTypeface(null,Typeface.BOLD);titles.addView(connection);header.addView(titles,new LinearLayout.LayoutParams(0,-2,1));root.addView(header);
        operation=text("Ready · Open activity →",12,TEAL);operation.setPadding(dp(20),dp(12),dp(20),dp(12));operation.setMinHeight(dp(48));operation.setBackgroundColor(0xff13312f);operation.setOnClickListener(v->select(ACTIVITY));root.addView(operation);
        operation.setMaxLines(2);operation.setEllipsize(android.text.TextUtils.TruncateAt.END);operation.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);operation.setFocusable(true);
        progress=new ProgressBar(a,null,android.R.attr.progressBarStyleHorizontal);progress.setIndeterminate(true);progress.setVisibility(View.INVISIBLE);root.addView(progress,new LinearLayout.LayoutParams(-1,dp(3)));
        cancel=plainButton("Cancel SSH activation");cancel.setTextColor(TEAL);cancel.setOnClickListener(null);cancel.setVisibility(View.GONE);root.addView(cancel);
        pages=column();root.addView(pages,new LinearLayout.LayoutParams(-1,0,1));

        LinearLayout page=page("Your head unit","Connect USB-C Ethernet and ENET to the car. Vehicle discovery and SSH sign-in stay automatic.");
        LinearLayout card=card(page,"Your connection","Status updates automatically while this screen is open.");
        ethernetStatus=text("Ethernet: checking...",15,INK);card.addView(ethernetStatus);
        carStatus=text("Car: not checked",15,INK);card.addView(carStatus);
        huStatus=text("HU: not checked",15,INK);card.addView(huStatus);
        liveDetail=text("Waiting for Ethernet information.",12,MUTED);
        routeHelp=text("Internet is required only if SSH activation is needed. The car connection uses ENET.",13,MUTED);card.addView(routeHelp);
        detected=text("The vehicle and HU address are identified automatically.",14,MUTED);detected.setPadding(0,dp(12),0,dp(6));card.addView(detected);
        connect=button(card,"Connect to HU",true);actions.add(connect);
        hint(card,"Confirm the vehicle if SSH needs enabling. A new HU key is confirmed once. No IP address or password is normally required.");
        tetherSettings=button(card,"Ethernet settings",false);
        connectionTools=column();connectionTools.setVisibility(View.GONE);
        connectionToolsToggle=button(page,"Connection tools +",false);connectionToolsToggle.setOnClickListener(v->{boolean open=connectionTools.getVisibility()!=View.VISIBLE;connectionTools.setVisibility(open?View.VISIBLE:View.GONE);connectionToolsToggle.setText(open?"Hide connection tools":"Connection tools +");});page.addView(connectionTools);
        card=card(connectionTools,"Troubleshooting","Use only if automatic connection needs help. Connection status alone does not verify SSH or firmware compatibility.");
        card.addView(liveDetail);
        detect=button(card,"Check Ethernet now",false);actions.add(detect);
        findExistingSsh=button(card,"Use already enabled SSH",false);actions.add(findExistingSsh);
        enable=button(card,"Identify car & enable SSH",false);actions.add(enable);
        disconnect=button(card,"Disconnect ENET",false);
        card=card(page,"Bluetooth debug session","Optional. Start over authenticated ENET, then return to Settings on the phone to connect Bluetooth. No boot autostart.");
        startCompanion=button(card,"Start temporary Bluetooth agent",true);actions.add(startCompanion);diagnostics.add(startCompanion);
        companionGate=text("Connect to the HU over ENET first.",13,MUTED);card.addView(companionGate);
        hint(card,"Stop Android Auto first. The debug session expires after 20 minutes and stops on HU restart.");
        card=card(connectionTools,"Manual SSH settings","Leave these unchanged for automatic connection.");
        host=field(card,"Head unit IPv4 address","Automatic if empty",false);host.setInputType(InputType.TYPE_CLASS_PHONE);
        port=field(card,"SSH port","22",false);port.setText("22");port.setInputType(InputType.TYPE_CLASS_NUMBER);
        customCredentials=new CheckBox(a);customCredentials.setText("Use custom SSH credentials");customCredentials.setTextColor(INK);customCredentials.setMinHeight(dp(48));card.addView(customCredentials);
        user=field(card,"Username","root",false);user.setText("root");user.setEnabled(false);
        password=field(card,"Custom password","Not saved",true);password.setEnabled(false);
        customCredentials.setOnCheckedChangeListener((button,checked)->{user.setEnabled(checked);password.setEnabled(checked);audit.accept("Custom SSH credentials "+(checked?"enabled":"disabled"));if(!checked)password.setText("");});
        pin=field(card,"Optional verified SSH fingerprint","Automatic remembered-key check",false);
        legacy=new CheckBox(a);legacy.setText("NBT Evo SSH compatibility (RSA / SHA-1)");legacy.setTextColor(INK);legacy.setTextSize(14);legacy.setChecked(true);legacy.setOnCheckedChangeListener((button,checked)->audit.accept("SSH compatibility "+(checked?"enabled":"disabled")));card.addView(legacy);
        forgetHost=button(card,"Forget saved key for this address",false);
        card=card(connectionTools,"Activation settings","Relay activation is experimental. Cancellation cannot undo commands already sent. Leave the gateway automatic unless investigating discovery.");
        manualGateway=new CheckBox(a);manualGateway.setText("Use a manual diagnostic gateway");manualGateway.setTextColor(INK);manualGateway.setMinHeight(dp(48));card.addView(manualGateway);
        gateway=field(card,"Diagnostic gateway IPv4 (optional)","Discovered automatically",false);gateway.setInputType(InputType.TYPE_CLASS_PHONE);gateway.setEnabled(false);
        manualGateway.setOnCheckedChangeListener((button,checked)->{gateway.setEnabled(checked&&!busyNow&&!connectedNow);audit.accept("Manual diagnostic gateway "+(checked?"enabled":"disabled"));});
        proxyHost=field(card,"HTTP proxy host","Empty for a direct connection",false);
        proxyPort=field(card,"HTTP proxy port","8080",false);proxyPort.setInputType(InputType.TYPE_CLASS_NUMBER);
        hint(card,"The optional proxy reaches only the SSH enable server. The car connection stays direct.");

        page=page("Store on your HU","One place to install, update or check NBT Plugin Manager.");
        card=card(page,"Head unit","The connection is shared with the other ENET tools.");
        installConnection=text("Not connected ? ENET",16,INK);card.addView(installConnection);
        Button connectionDetails=button(card,"Connection details",false);connectionDetails.setOnClickListener(v->{select(CONNECT);});
        card=card(page,"NBT Plugin Manager","Included with this app. No download required for the bundled version.");
        installedVersion=text("On HU: connect to read the kit reference",14,MUTED);card.addView(installedVersion);
        managerStatus=text("Verifying bundled store...",14,INK);managerStatus.setPadding(0,dp(8),0,dp(6));card.addView(managerStatus);
        packageOptions=column();packageOptions.setVisibility(View.GONE);
        Button changePackage=button(card,"Change package +",false);changePackage.setOnClickListener(v->{boolean open=packageOptions.getVisibility()!=View.VISIBLE;packageOptions.setVisibility(open?View.VISIBLE:View.GONE);changePackage.setText(open?"Hide package options":"Change package +");});card.addView(packageOptions);
        pickManager=button(packageOptions,"Choose local store ZIP",false);actions.add(pickManager);
        useBundled=button(packageOptions,"Use bundled version",false);actions.add(useBundled);
        hint(packageOptions,"Only complete store kits supported by this installer are accepted. Generic plugin ZIPs and scripts are refused.");
        card=card(page,"Ready when you are","The next required action appears below.");
        installState=text("Connect to the HU before installation.",14,MUTED);card.addView(installState);
        installationConnect=button(card,"Connect to HU",true);installationConnect.setOnClickListener(v->{if(!busyNow)connect.performClick();});actions.add(installationConnect);
        installStore=button(card,"Install / update store",true);actions.add(installStore);
        reconcileOperation=button(card,"Check previous operation",true);actions.add(reconcileOperation);
        done=button(card,"Done - return to Store",true);done.setOnClickListener(v->activity.finish());actions.add(done);
        hint(card,"Keep CarPlay and Android Auto off, the vehicle parked with stable power, and ENET connected. Installation never restarts the HU automatically.");
        startOptions=column();startOptions.setVisibility(View.GONE);
        Button moreActions=button(page,"More store actions +",false);moreActions.setOnClickListener(v->{boolean open=startOptions.getVisibility()!=View.VISIBLE;startOptions.setVisibility(open?View.VISIBLE:View.GONE);moreActions.setText(open?"Hide store actions":"More store actions +");});page.addView(startOptions);
        card=card(startOptions,"Install the selected build","Uses the same native precheck and backup rules. An identical installed kit is not overwritten to replay a launch.");
        installSelected=button(card,"Install / update selected build",false);actions.add(installSelected);
        card=card(startOptions,"Start without reinstalling","After a normal HMI restart, start this APK's exact installed version once. Prior trial records are preserved; a blocked start is not automatically retried.");
        startInstalledStore=button(card,"Start installed store once",false);actions.add(startInstalledStore);

        page=page("Diagnostics","Session logs, read-only checks and advanced recovery tools.");
        diagnosticConnect=button(page,"Connect for HU checks",false);diagnosticConnect.setOnClickListener(v->{if(!busyNow)connect.performClick();});
        card=card(page,"Session log","Records actions, timing, SSH results and errors. Passwords, VINs and MAC addresses are redacted. Addresses may remain; review before sharing.");
        saveSessionLog=button(card,"Save session log",true);
        hint(card,"The bounded log is kept privately on the phone across restarts where possible. Saving opens Android's document picker; nothing is sent automatically. Firmware bytes and relay diagnostic traffic are not logged.");
        card=card(page,"Advanced diagnostics","Optional HU checks, exports and recovery tools. Open only when you need them.");
        LinearLayout advancedDiagnostics=column();advancedDiagnostics.setVisibility(View.GONE);
        Button advancedDiagnosticsToggle=button(card,"Show advanced diagnostics +",false);
        advancedDiagnosticsToggle.setOnClickListener(v->{boolean open=advancedDiagnostics.getVisibility()!=View.VISIBLE;advancedDiagnostics.setVisibility(open?View.VISIBLE:View.GONE);advancedDiagnosticsToggle.setText(open?"Hide advanced diagnostics −":"Show advanced diagnostics +");});
        card.addView(advancedDiagnostics);
        card=card(advancedDiagnostics,"Experimental live unload","A separate test of unloading only NpmManager from a running HMI. It may crash or restart HMI. No automatic reload or re-enable action.");
        testLiveUnload=button(card,"Test live unload of store",false);actions.add(testLiveUnload);diagnostics.add(testLiveUnload);
        hint(card,"Switch the HU to a stock screen before testing. Requires a loaded pinned store. Keeps the unload journal and observes HMI for 20 seconds. Save the session log afterwards.");
        card=card(advancedDiagnostics,"Old versions","Remove copies retained by the earlier installer. Current store files and backups from Install / update store are excluded.");
        cleanupOldVersions=button(card,"Clean up old versions",false);actions.add(cleanupOldVersions);diagnostics.add(cleanupOldVersions);
        hint(card,"Lists nbtpm-removed copies first. Deletion requires confirmation and cannot be undone.");
        card=card(advancedDiagnostics,"ENET network report","Save the live Ethernet status and optional read-only HU network details collected through existing ENET SSH.");
        enetReportStatus=text("No ENET report collected yet.",13,MUTED);card.addView(enetReportStatus);
        collectHuNetwork=button(card,"Collect HU network via SSH",false);actions.add(collectHuNetwork);diagnostics.add(collectHuNetwork);
        saveEnetReport=button(card,"Save ENET report",false);
        hint(card,"HU collection reads interface, route, socket and filter information. Missing tools are reported. Addresses and public SSH fingerprints remain; recognized secrets and MACs are redacted. Nothing is sent automatically.");
        card=card(advancedDiagnostics,"HU diagnostic report","Read firmware hashes, file metadata and recovery-marker presence through existing SSH. No upload, executable deployment, installation or remount is performed.");
        reportStatus=text("No report collected in this session.",13,MUTED);card.addView(reportStatus);
        collectReport=button(card,"Collect HU report",true);actions.add(collectReport);diagnostics.add(collectReport);
        exportReport=button(card,"Save report JSON",false);
        hint(card,"The report excludes VIN, MAC, SSH address, host keys, credentials and log contents. File hashes are identifiers and do not approve native compatibility. Save opens Android's document picker; nothing is sent automatically.");
        storeStatus=text("No store plan report collected in this session.",13,MUTED);card.addView(storeStatus);
        collectStorePlan=button(card,"Collect store plan report",true);actions.add(collectStorePlan);diagnostics.add(collectStorePlan);
        exportStorePlan=button(card,"Save store plan JSON",false);
        hint(card,"Adds USB mount names, tool availability, volume text, plugin names and fixed boot-file markers to the firmware report. It does not remount, install, or execute USB files. Send the saved JSON back before any store installation.");
        card=card(advancedDiagnostics,"Check installed store","After the car has started normally, connect SSH and check installed files, HMI process, startup markers and firmware. No restart or changes to the HU.");
        storeCheckStatus=text("No check yet. Results are snapshots; run again after reconnecting or changing files.",14,INK);card.addView(storeCheckStatus);
        checkStore=button(card,"Check store",true);actions.add(checkStore);diagnostics.add(checkStore);
        saveStoreCheck=button(card,"Save check report",false);
        card=card(advancedDiagnostics,"Recovery diagnostics","Runs an APK-pinned diagnostic build in a separate process. Temporarily copies a small diagnostic executable to HU RAM (at most 1 MiB). No flash remount, installation, startup change or HMI restart.");
        recoveryStatus=text("Connect SSH over ENET, then check. This cannot certify automatic recovery or enable the store.",14,INK);card.addView(recoveryStatus);
        checkRecovery=button(card,"Check recovery diagnostics",true);actions.add(checkRecovery);diagnostics.add(checkRecovery);
        saveRecoveryReport=button(card,"Save recovery report",false);
        hint(card,"Temporary RAM files are removed after confirmed completion. Interrupted checks may leave them until a normal HU restart; no automatic reconnect or restart is performed.");
        exportStartup=button(card,"Export startup review ZIP",false);actions.add(exportStartup);diagnostics.add(exportStartup);
        hint(card,"Reads startup configuration, process arguments and fixed loader/watchdog binary candidates. No upload or execution on the HU. Text is redacted where recognized; review the ZIP before sharing.");
        card=card(advancedDiagnostics,"Firmware and plugins","Save HU firmware libraries or installed plugin files for offline review.");
        exportFirmware=button(card,"Export firmware review ZIP",false);actions.add(exportFirmware);diagnostics.add(exportFirmware);
        hint(card,"Saves HmiMain3D and the two framework libraries with hashes to a ZIP on your phone. Allow a few minutes and enough phone storage. Does not enable the store or modify firmware.");
        exportPlugins=button(card,"Export all plugins ZIP",false);actions.add(exportPlugins);diagnostics.add(exportPlugins);
        hint(card,"Saves manifests, libraries and resources from the four known Plugins/PluginsCoded roots. Skipped files and limits are reported. This is not a restore package; review before sharing.");
        card=card(advancedDiagnostics,"Read-only checks","These commands do not remount, copy files, or start HMI.");
        compareHmi=button(card,"Compare HMI binary",false);actions.add(compareHmi);diagnostics.add(compareHmi);
        findLauncher=button(card,"Find HMI startup",false);actions.add(findLauncher);diagnostics.add(findLauncher);
        card=card(advancedDiagnostics,"Read-only diagnostics","Available after a verified SSH connection.");
        inventory=button(card,"System & plugin inventory",false);logs=button(card,"Read manager logs",false);status=button(card,"Read operation status",false);
        diagnostics.add(inventory);diagnostics.add(logs);diagnostics.add(status);actions.add(inventory);actions.add(logs);actions.add(status);
        card=card(page,"Latest operation","Credentials are not saved. Closing the app can interrupt an operation; already sent commands cannot be undone.");
        output=text("Preparing the bundled store. No vehicle connection has been made.",13,INK);output.setTypeface(Typeface.MONOSPACE);output.setTextIsSelectable(true);output.setPadding(0,dp(12),0,dp(12));card.addView(output);
        Button returnToSteps=button(page,"Back",false);returnToSteps.setOnClickListener(v->activity.onBackPressed());
        a.setContentView(root);root.requestApplyInsets();select(CONNECT);update(false,false,false);
    }
    void select(int index){
        if(index!=CONNECT&&index!=INSTALL&&index!=ACTIVITY)return;
        audit.accept("Open "+(index==CONNECT?"Connect":index==INSTALL?"Install":"Activity"));
        current=index;
        android.view.inputmethod.InputMethodManager keyboard=(android.view.inputmethod.InputMethodManager)activity.getSystemService(Activity.INPUT_METHOD_SERVICE);keyboard.hideSoftInputFromWindow(root.getWindowToken(),0);
        int position=index==CONNECT?0:index==INSTALL?1:2;
        for(int i=0;i<screens.size();i++)screens.get(i).setVisibility(i==position?View.VISIBLE:View.GONE);
        connection.setText(index==INSTALL?"Store on HU":index==ACTIVITY?"Diagnostics":"Connection");
        refreshSteps();
    }
    void entry(int page){entry=page;select(page);}
    boolean handleBack(){if(current!=entry){select(entry);return true;}return false;}
    void installedKit(String state,String label){installedKit=state;installedVersion.setText(label);refreshSteps();}
    StoreSetupState.Action primaryAction(){return StoreSetupState.primary(busyNow,connectedNow,enetReady,kitReady,blocked,completed||alreadyInstalled,installedKit).action();}
    void showBluetoothSetup(){companionSetup=true;select(CONNECT);if(connectedNow)screens.get(0).post(()->screens.get(0).smoothScrollTo(0,startCompanion.getTop()+((View)startCompanion.getParent()).getTop()));}
    void report(boolean ready,String summary){reportReady=ready;reportStatus.setText(summary);exportReport.setEnabled(ready&&!busyNow);}
    void storePlan(boolean ready,String summary){storeReady=ready;storeStatus.setText(summary);exportStorePlan.setEnabled(ready&&!busyNow);}
    void storeCheck(boolean ready,String summary){storeCheckReady=ready;storeCheckStatus.setText(summary);saveStoreCheck.setEnabled(ready&&!busyNow);}
    void recoveryReport(boolean ready,String summary){recoveryReportReady=ready;recoveryStatus.setText(summary);saveRecoveryReport.setEnabled(ready&&!busyNow);}
    void installationStatus(String message){installationMessage=message;installState.setText(message);}
    void enetReport(boolean ready,String summary){enetReportReady=ready;enetReportStatus.setText(summary);saveEnetReport.setEnabled(ready&&!busyNow);}
    void liveEthernet(String ethernet,String car,String hu,String detail){
        ethernetStatus.setText("Ethernet: "+ethernet);ethernetStatus.setTextColor("Connected".equals(ethernet)?TEAL:MUTED);
        carStatus.setText("Car: "+car);carStatus.setTextColor(car.startsWith("Identified")?TEAL:MUTED);
        huStatus.setText("HU: "+hu);huStatus.setTextColor(hu.startsWith("Visible:")?TEAL:MUTED);liveDetail.setText(detail);
    }
    void ethernetReady(boolean ready){enetReady=ready;connect.setEnabled(!busyNow&&(connectedNow||ready));refreshSteps();}
    void managerKit(boolean ready,String summary){kitReady=ready;managerStatus.setText(summary);refreshSteps();}
    private void refreshSteps(){
        companionGate.setText(!connectedNow?"Connect to the HU over ENET first.":busyNow?"Wait for the current operation to finish.":blocked?"Temporary diagnostics can start. Store updates remain blocked until the previous operation is reviewed.":"Ready for a temporary debug session. Bluetooth compatibility still needs a car test.");
        if(installationConnect==null)return;
        connect.setText(connectedNow?"Done":"Connect to HU");connect.setVisibility(companionSetup&&connectedNow?View.GONE:View.VISIBLE);
        disconnect.setVisibility(connectedNow?View.VISIBLE:View.GONE);
        diagnosticConnect.setVisibility(connectedNow?View.GONE:View.VISIBLE);diagnosticConnect.setEnabled(!busyNow&&enetReady);
        installConnection.setText(connectedNow?"Connected ? ENET / SSH":enetReady?"Ethernet ready ? SSH not connected":"Waiting for Ethernet / IPv4");installConnection.setTextColor(connectedNow?TEAL:MUTED);
        StoreSetupState.Primary state=StoreSetupState.primary(busyNow,connectedNow,enetReady,kitReady,blocked,completed||alreadyInstalled,installedKit);
        installationConnect.setVisibility(state.action()==StoreSetupState.Action.CONNECT?View.VISIBLE:View.GONE);
        reconcileOperation.setVisibility(state.action()==StoreSetupState.Action.REVIEW?View.VISIBLE:View.GONE);
        done.setVisibility(state.action()==StoreSetupState.Action.DONE?View.VISIBLE:View.GONE);
        installStore.setVisibility(state.action()==StoreSetupState.Action.INSTALL||state.action()==StoreSetupState.Action.CHECK||state.action()==StoreSetupState.Action.PACKAGE||state.action()==StoreSetupState.Action.WAIT?View.VISIBLE:View.GONE);
        Button primary=state.action()==StoreSetupState.Action.CONNECT?installationConnect:state.action()==StoreSetupState.Action.REVIEW?reconcileOperation:state.action()==StoreSetupState.Action.DONE?done:installStore;
        primary.setText(state.label());primary.setEnabled(state.enabled());
        installSelected.setEnabled(!busyNow&&connectedNow&&kitReady);installSelected.setText(blocked?"Check before installation":"Install / update selected build");
        startInstalledStore.setEnabled(!busyNow&&connectedNow&&manualAllowed);checkStore.setEnabled(!busyNow&&connectedNow&&kitReady);
        installState.setText(installationMessage!=null?installationMessage+"\n\n"+state.detail():state.detail());
    }
    void operationState(StoreOperationState state){blocked=state.blocksInstall();manualAllowed=state.allowsManualStart();startCompanion.setEnabled(!busyNow&&connectedNow);cleanupOldVersions.setEnabled(!busyNow&&connectedNow&&!blocked);testLiveUnload.setEnabled(!busyNow&&connectedNow&&!blocked);refreshSteps();}
    void completed(boolean installed,boolean existing){completed=installed;alreadyInstalled=existing;if(existing)startOptions.setVisibility(View.VISIBLE);refreshSteps();}
    void resetResult(){completed=false;alreadyInstalled=false;installationMessage=null;refreshSteps();}
    int selectedPage(){return current;}
    android.os.Bundle saveNavigation(){android.os.Bundle b=new android.os.Bundle();b.putInt("page",current);b.putBoolean("tools",connectionTools.getVisibility()==View.VISIBLE);b.putBoolean("packages",packageOptions.getVisibility()==View.VISIBLE);b.putBoolean("start",startOptions.getVisibility()==View.VISIBLE);b.putBoolean("custom",customCredentials.isChecked());b.putBoolean("manual",manualGateway.isChecked());b.putBoolean("legacy",legacy.isChecked());EditText[] fields={host,port,user,pin,gateway,proxyHost,proxyPort};for(int i=0;i<fields.length;i++)b.putString("field"+i,fields[i].getText().toString());return b;}
    void restoreNavigation(android.os.Bundle b){if(b==null)return;customCredentials.setChecked(b.getBoolean("custom"));manualGateway.setChecked(b.getBoolean("manual"));legacy.setChecked(b.getBoolean("legacy",true));EditText[] fields={host,port,user,pin,gateway,proxyHost,proxyPort};for(int i=0;i<fields.length;i++)fields[i].setText(b.getString("field"+i,fields[i].getText().toString()));connectionTools.setVisibility(b.getBoolean("tools")?View.VISIBLE:View.GONE);packageOptions.setVisibility(b.getBoolean("packages")?View.VISIBLE:View.GONE);startOptions.setVisibility(b.getBoolean("start")?View.VISIBLE:View.GONE);select(b.getInt("page",CONNECT));}
    void observeActions(java.util.function.Consumer<String> observer){audit=observer;}
    void update(boolean busy,boolean connected,boolean unlocking){
        busyNow=busy;connectedNow=connected;
        progress.setVisibility(busy?View.VISIBLE:View.INVISIBLE);
        for(Button button:actions)button.setEnabled(!busy);
        for(Button button:diagnostics)button.setEnabled(!busy&&connected);
        connect.setEnabled(!busy&&(connected||enetReady));detect.setEnabled(!busy);disconnect.setEnabled(connected||busy);
        cancel.setVisibility(unlocking?View.VISIBLE:View.GONE);exportReport.setEnabled(reportReady&&!busy);
        exportStorePlan.setEnabled(storeReady&&!busy);saveSessionLog.setEnabled(!busy);saveEnetReport.setEnabled(enetReportReady&&!busy);
        saveStoreCheck.setEnabled(storeCheckReady&&!busy);
        saveRecoveryReport.setEnabled(recoveryReportReady&&!busy);
        enable.setEnabled(!busy&&!connected);findExistingSsh.setEnabled(!busy&&!connected);
        manualGateway.setEnabled(!busy&&!connected);gateway.setEnabled(manualGateway.isChecked()&&!busy&&!connected);
        proxyHost.setEnabled(!busy&&!connected);proxyPort.setEnabled(!busy&&!connected);
        tetherSettings.setEnabled(!busy);forgetHost.setEnabled(!busy&&!connected);refreshSteps();
    }
    void message(String message){output.setText(message);String first=message.split("\\n",2)[0];operation.setText((first.length()>75?first.substring(0,72)+"…":first)+" · Activity →");}
    private LinearLayout page(String title,String subtitle){ScrollView s=new ScrollView(activity);s.setFillViewport(true);LinearLayout c=column();c.setPadding(dp(18),dp(20),dp(18),dp(20));TextView h=text(title,28,INK);h.setTypeface(null,Typeface.BOLD);c.addView(h);hint(c,subtitle);s.addView(c);pages.addView(s,new LinearLayout.LayoutParams(-1,-1));screens.add(s);return c;}
    private LinearLayout card(LinearLayout p,String title,String subtitle){LinearLayout c=column();c.setPadding(dp(18),dp(18),dp(18),dp(18));c.setBackground(shape(SURFACE,16));LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);lp.topMargin=dp(16);p.addView(c,lp);TextView t=text(title,18,INK);t.setTypeface(null,Typeface.BOLD);c.addView(t);hint(c,subtitle);return c;}
    private EditText field(LinearLayout p,String label,String placeholder,boolean secret){TextView caption=text(label,13,INK);caption.setPadding(0,dp(16),0,dp(6));p.addView(caption);EditText e=new EditText(activity);e.setId(View.generateViewId());caption.setLabelFor(e.getId());e.setHint(placeholder);e.setHintTextColor(MUTED);e.setTextColor(INK);e.setTextSize(15);e.setSingleLine(true);e.setSaveEnabled(false);e.setPadding(dp(12),dp(10),dp(12),dp(10));e.setMinHeight(dp(50));e.setBackground(shape(FIELD,10));e.setInputType(InputType.TYPE_CLASS_TEXT|(secret?InputType.TYPE_TEXT_VARIATION_PASSWORD:InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS));e.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);p.addView(e,new LinearLayout.LayoutParams(-1,-2));return e;}
    private Button plainButton(String label){Button b=new Button(activity){@Override public boolean performClick(){audit.accept(getText().toString());return super.performClick();}};b.setText(label);b.setAllCaps(false);b.setTextColor(TEAL);b.setTextSize(14);b.setMinHeight(dp(48));b.setStateListAnimator(null);b.setElevation(0);GradientDrawable focus=shape(FIELD,10);focus.setStroke(dp(2),INK);android.graphics.drawable.StateListDrawable states=new android.graphics.drawable.StateListDrawable();states.addState(new int[]{android.R.attr.state_focused},focus);states.addState(new int[]{},shape(FIELD,10));b.setBackground(new android.graphics.drawable.RippleDrawable(ColorStateList.valueOf(0x3350d6c5),states,null));return b;}
    private Button button(LinearLayout p,String label,boolean primary){Button b=plainButton(label);b.setTextColor(new ColorStateList(new int[][]{new int[]{-android.R.attr.state_enabled},new int[]{}},new int[]{MUTED,primary?0xff091315:TEAL}));b.setBackgroundTintList(new ColorStateList(new int[][]{new int[]{-android.R.attr.state_enabled},new int[]{}},new int[]{FIELD,primary?TEAL:0xff203a3a}));b.setPadding(dp(12),dp(10),dp(12),dp(10));LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);lp.topMargin=dp(10);p.addView(b,lp);return b;}
    private void hint(LinearLayout p,String value){TextView t=text(value,13,MUTED);t.setPadding(0,dp(7),0,dp(3));t.setLineSpacing(dp(2),1);p.addView(t);}
    private TextView text(String value,int size,int color){TextView t=new TextView(activity);t.setText(value);t.setTextSize(size);t.setTextColor(color);return t;}
    private LinearLayout column(){LinearLayout l=new LinearLayout(activity);l.setOrientation(LinearLayout.VERTICAL);return l;}
    private GradientDrawable shape(int color,int radius){GradientDrawable d=new GradientDrawable();d.setColor(color);d.setCornerRadius(dp(radius));return d;}
    private int dp(int value){return Math.round(value*activity.getResources().getDisplayMetrics().density);}
}
