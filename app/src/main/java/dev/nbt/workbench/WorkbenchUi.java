package dev.nbt.workbench;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.widget.*;
import java.util.ArrayList;
import java.util.List;

/** Four-step installer with one selected store kit and navigation independent of execution. */
final class WorkbenchUi {
    static final int INK=0xfff1f5fa, MUTED=0xffa5b3c5, TEAL=0xff50d6c5;
    private static final int BACKGROUND=0xff0d1118, SURFACE=0xff171e2a, FIELD=0xff202a39;
    private final Activity activity;
    private final LinearLayout root,pages;
    private final List<ScrollView> screens=new ArrayList<>();
    private final List<Button> actions=new ArrayList<>(),diagnostics=new ArrayList<>(),steps=new ArrayList<>();
    final EditText host,port,user,password,pin,gateway,proxyHost,proxyPort;
    final CheckBox legacy,customCredentials,manualGateway;
    final TextView output,detected,managerStatus;
    final Button connect,disconnect,enable,cancel,inventory,logs,status,detect,pickManager,useBundled,stageManager,installPlugin,compareHmi,findLauncher,removeStore,deleteAside,collectReport,exportReport,collectStorePlan,exportStorePlan,tetherSettings,forgetHost,findExistingSsh;
    private final TextView routeHelp;
    private final TextView connection,operation,stepLabel,installState,reportStatus,storeStatus;
    private boolean reportReady,storeReady;
    private java.util.function.Consumer<String> audit=label->{};
    final Button saveSessionLog;
    final Button checkStore,saveStoreCheck,exportFirmware,exportPlugins;
    final Button checkRecovery,saveRecoveryReport,exportStartup,armStore,loadStore,checkStartPermission,startRegisteredStore;
    private final TextView recoveryStatus;
    private boolean recoveryReportReady;
    private final TextView storeCheckStatus;
    private boolean storeCheckReady;
    final Button collectHuNetwork,saveEnetReport;
    private final TextView enetReportStatus,ethernetStatus,carStatus,huStatus,liveDetail;
    private boolean enetReportReady;
    private final ProgressBar progress;
    private final Button back,next;
    private boolean connectedNow,kitReady,vehicleReady,busyNow;
    private int current,returnStep;

    WorkbenchUi(Activity a){
        activity=a;
        root=column();root.setBackgroundColor(BACKGROUND);
        root.setOnApplyWindowInsetsListener((v,insets)->{v.setPadding(insets.getSystemWindowInsetLeft(),insets.getSystemWindowInsetTop(),insets.getSystemWindowInsetRight(),insets.getSystemWindowInsetBottom());return insets;});
        LinearLayout header=column();header.setPadding(dp(20),dp(16),dp(20),dp(12));
        TextView brand=text("NBT EVO / STORE INSTALLER",11,TEAL);brand.setLetterSpacing(.1f);header.addView(brand);
        connection=text("Connect your head unit",23,INK);connection.setTypeface(null,Typeface.BOLD);header.addView(connection);
        root.addView(header);
        LinearLayout rail=new LinearLayout(a);rail.setPadding(dp(12),0,dp(12),dp(8));
        String[] labels={"1  Connect","2  SSH","3  Version","4  Install"};
        for(int i=0;i<labels.length;i++){
            final int index=i;Button tab=plainButton(labels[i]);tab.setTextSize(11);tab.setMinWidth(0);tab.setMinimumWidth(0);tab.setPadding(0,0,0,0);tab.setOnClickListener(v->select(index));
            rail.addView(tab,new LinearLayout.LayoutParams(0,dp(48),1));steps.add(tab);
        }
        root.addView(rail);
        operation=text("Ready · Open activity →",12,TEAL);operation.setPadding(dp(20),dp(12),dp(20),dp(12));operation.setMinHeight(dp(48));operation.setBackgroundColor(0xff13312f);operation.setOnClickListener(v->select(4));root.addView(operation);
        progress=new ProgressBar(a,null,android.R.attr.progressBarStyleHorizontal);progress.setIndeterminate(true);progress.setVisibility(View.INVISIBLE);root.addView(progress,new LinearLayout.LayoutParams(-1,dp(3)));
        cancel=plainButton("Cancel SSH activation");cancel.setTextColor(TEAL);cancel.setOnClickListener(null);cancel.setVisibility(View.GONE);root.addView(cancel);
        pages=column();root.addView(pages,new LinearLayout.LayoutParams(-1,0,1));

        LinearLayout page=page("Connect","Connect the phone to the vehicle using USB-C Ethernet and ENET.");
        LinearLayout card=card(page,"Live ENET connection","Updates while this app is visible. Checks pause during activation, installation and other operations.");
        ethernetStatus=text("Ethernet: checking...",15,INK);card.addView(ethernetStatus);
        carStatus=text("Car: not checked",15,INK);card.addView(carStatus);
        huStatus=text("HU: not checked",15,INK);card.addView(huStatus);
        liveDetail=text("Waiting for Ethernet information.",12,MUTED);card.addView(liveDetail);
        routeHelp=text("Connect USB-C Ethernet → ENET → vehicle OBD port. Internet is needed only for relay SSH activation.",13,MUTED);card.addView(routeHelp);
        tetherSettings=button(card,"Open Ethernet tethering settings",false);
        hint(card,"Enable Ethernet tethering manually if your phone/setup requires it. Some phones hide tethered Ethernet from apps; the status will report that access is unavailable rather than assume the car is reachable.");
        detect=button(card,"Check Ethernet now",false);actions.add(detect);
        detected=text("No vehicle selected yet.",14,MUTED);detected.setPadding(0,dp(12),0,dp(6));card.addView(detected);
        hint(card,"Car identification and a read-only HU query do not require SSH. HU visibility does not prove SSH access or firmware compatibility.");
        Button quickConnect=button(card,"Connect automatically",true);actions.add(quickConnect);quickConnect.setOnClickListener(v->requestConnection());
        card=card(page,"What you need","Installation, diagnostics and SSH activation use ENET. Separate mobile data or Internet access is needed only for relay activation.");
        hint(card,"This APK includes a store kit. You can also select a local manager ZIP on the Version step.");

        page=page("SSH access","Use existing SSH access, or enable it after confirming the vehicle.");
        card=card(page,"Connect to your HU","The app finds SSH and uses standard NBT Evo credentials automatically. Confirm a new HU key once; saved keys are checked on later connections.");
        LinearLayout advanced=column();advanced.setVisibility(View.GONE);
        Button advancedButton=button(card,"Advanced connection settings +",false);advancedButton.setOnClickListener(v->{boolean open=advanced.getVisibility()!=View.VISIBLE;advanced.setVisibility(open?View.VISIBLE:View.GONE);advancedButton.setText(open?"Advanced connection settings −":"Advanced connection settings +");});card.addView(advanced);
        host=field(advanced,"Head unit IPv4 address","Automatic if empty",false);host.setInputType(InputType.TYPE_CLASS_PHONE);
        port=field(advanced,"SSH port","22",false);port.setText("22");port.setInputType(InputType.TYPE_CLASS_NUMBER);
        customCredentials=new CheckBox(a);customCredentials.setText("Use custom SSH credentials");customCredentials.setTextColor(INK);customCredentials.setMinHeight(dp(48));advanced.addView(customCredentials);
        user=field(advanced,"Username","root",false);user.setText("root");user.setEnabled(false);
        password=field(advanced,"Custom password","Not saved",true);password.setEnabled(false);
        customCredentials.setOnCheckedChangeListener((button,checked)->{user.setEnabled(checked);password.setEnabled(checked);audit.accept("Custom SSH credentials "+(checked?"enabled":"disabled"));if(!checked)password.setText("");});
        pin=field(advanced,"Optional verified SSH fingerprint","Automatic remembered-key check",false);
        legacy=new CheckBox(a);legacy.setText("NBT Evo SSH compatibility (RSA / SHA-1)");legacy.setTextColor(INK);legacy.setTextSize(14);legacy.setChecked(true);legacy.setOnCheckedChangeListener((button,checked)->audit.accept("SSH compatibility "+(checked?"enabled":"disabled")));advanced.addView(legacy);
        forgetHost=button(advanced,"Forget saved key for this address",false);
        connect=button(card,"Connect automatically",true);actions.add(connect);
        findExistingSsh=button(card,"Find already enabled SSH",false);actions.add(findExistingSsh);
        disconnect=button(card,"Disconnect",false);
        card=card(page,"Enable SSH automatically","ENET only. The diagnostic gateway and vehicle identity are discovered without SSH. No HU IP entry is required. Confirm the vehicle, then the app activates SSH, locates its address and connects.");
        enable=button(card,"Find car & enable SSH",true);actions.add(enable);
        LinearLayout activationAdvanced=column();activationAdvanced.setVisibility(View.GONE);
        Button activationOptions=button(card,"Advanced activation settings +",false);activationOptions.setOnClickListener(v->activationAdvanced.setVisibility(activationAdvanced.getVisibility()==View.VISIBLE?View.GONE:View.VISIBLE));card.addView(activationAdvanced);
        manualGateway=new CheckBox(a);manualGateway.setText("Use a manual diagnostic gateway");manualGateway.setTextColor(INK);manualGateway.setMinHeight(dp(48));activationAdvanced.addView(manualGateway);
        gateway=field(activationAdvanced,"Diagnostic gateway IPv4 (optional)","Discovered automatically",false);gateway.setInputType(InputType.TYPE_CLASS_PHONE);gateway.setEnabled(false);
        manualGateway.setOnCheckedChangeListener((button,checked)->{gateway.setEnabled(checked&&!busyNow&&!connectedNow);audit.accept("Manual diagnostic gateway "+(checked?"enabled":"disabled"));});
        proxyHost=field(activationAdvanced,"HTTP proxy host","Empty for a direct connection",false);
        proxyPort=field(activationAdvanced,"HTTP proxy port","8080",false);proxyPort.setInputType(InputType.TYPE_CLASS_NUMBER);
        hint(activationAdvanced,"The proxy is used only to reach the SSH enable server. The connection to the car stays direct. Leave both fields empty for no proxy.");
        hint(card,"Relay activation is experimental. Cancellation cannot undo commands already sent.");

        page=page("Store version","The version shipped in this APK is selected automatically.");
        card=card(page,"Bundled store","No release lookup or download is needed. Its archive and payload hashes are checked locally.");
        managerStatus=text("Verifying bundled store…",14,INK);managerStatus.setPadding(0,dp(12),0,dp(6));card.addView(managerStatus);
        useBundled=button(card,"Use bundled version",true);actions.add(useBundled);
        pickManager=button(card,"Choose local store ZIP",false);actions.add(pickManager);
        hint(card,"Local ZIPs must contain a complete manager bootstrap kit. Generic plugin ZIPs and installer scripts are refused. Use a trusted build.");
        card=card(page,"Native startup requires validation","The included store is a development snapshot. Startup requires an approved firmware profile, a current private arm and matching installed files. A firmware match alone does not verify UI health or recovery. Autostart stays off.");

        page=page("Install","Install, then check the store here. You can return to any step at any time.");
        card=card(page,"Start an already registered store","For the reviewed store and firmware after a reserved trial expired without native initialization. Removes only NpmManager from HMI's registry, waits for confirmation, then issues one new permission and one load. Keeps the previous permission in a permanent journal. No restart or automatic retry.");
        startRegisteredStore=button(card,"Start registered store once",true);actions.add(startRegisteredStore);diagnostics.add(startRegisteredStore);
        hint(card,"Use this for the previous duplicate-registration error. An active arm, native-attempt or stop marker blocks the operation. Any uncertain result requires review; reinstalling or deleting markers is not a retry method.");
        card=card(page,"Start the store once","Allow one start prepares a 60-second arm. Start store once checks the guard, then rechecks the arm and installed files immediately before one load request. Autostart stays off; no automatic retry.");
        checkStartPermission=button(card,"Check start permission",false);actions.add(checkStartPermission);diagnostics.add(checkStartPermission);
        armStore=button(card,"Allow one start",false);actions.add(armStore);diagnostics.add(armStore);
        loadStore=button(card,"Send load only (advanced)",false);actions.add(loadStore);diagnostics.add(loadStore);
        hint(card,"Check start permission runs a pinned RAM helper without connecting DSI or changing permission. Use it to diagnose guard errors; save Activity > Save session log. Allow one start uses the installed guard and does not open the store. A load acknowledgement alone does not confirm a healthy UI or recovery.");
        card=card(page,"Recovery diagnostics","Runs an APK-pinned diagnostic build in a separate process. Temporarily copies a small diagnostic executable to HU RAM (at most 1 MiB). No flash remount, installation, startup change or HMI restart.");
        recoveryStatus=text("Connect SSH over ENET, then check. This cannot certify automatic recovery or enable the store.",14,INK);card.addView(recoveryStatus);
        checkRecovery=button(card,"Check recovery diagnostics",true);actions.add(checkRecovery);diagnostics.add(checkRecovery);
        saveRecoveryReport=button(card,"Save recovery report",false);
        hint(card,"Temporary RAM files are removed after confirmed completion. Interrupted checks may leave them until a normal HU restart; no automatic reconnect or restart is performed.");
        exportStartup=button(card,"Export startup review ZIP",false);actions.add(exportStartup);diagnostics.add(exportStartup);
        hint(card,"For the next recovery review: reads startup configuration, process arguments and fixed loader/watchdog binary candidates. No upload or execution on the HU. Text is redacted where recognized; review the ZIP before sharing.");
        card=card(page,"Check installed store","After the car has started normally, connect SSH and check the installed files, HMI process, startup markers and firmware. Reading firmware can take a few minutes. No restart or changes to the HU.");
        storeCheckStatus=text("No check yet. Results are snapshots; run again after reconnecting or changing files.",14,INK);card.addView(storeCheckStatus);
        checkStore=button(card,"Check store",true);actions.add(checkStore);diagnostics.add(checkStore);
        saveStoreCheck=button(card,"Save check report",false);
        exportFirmware=button(card,"Export firmware review ZIP",false);actions.add(exportFirmware);diagnostics.add(exportFirmware);
        hint(card,"For offline compatibility review: saves HmiMain3D and the two framework libraries with hashes to a ZIP on your phone. Allow a few minutes and enough phone storage. Does not enable the store or modify firmware.");
        card=card(page,"Export installed plugins","Save plugin manifests, libraries and resources from the four known Plugins/PluginsCoded roots, including user plugins, to a ZIP on your phone.");
        exportPlugins=button(card,"Export all plugins ZIP",false);actions.add(exportPlugins);diagnostics.add(exportPlugins);
        hint(card,"ENET SSH required. Streams unchanged files to your selected document with SHA-256 and paths in review.json. No software upload, remount or HMI restart. May take several minutes; keep ENET connected. Skipped files and limits are reported. Dependencies outside the plugin roots are not followed. Review before sharing; this is not a restore package.");
        card=card(page,"Read-only checks","These commands do not remount, copy files, or start HMI.");
        compareHmi=button(card,"Compare HMI binary",false);actions.add(compareHmi);diagnostics.add(compareHmi);
        findLauncher=button(card,"Find HMI startup",false);actions.add(findLauncher);diagnostics.add(findLauncher);
        card=card(page,"Install store files","Install diagnostics to /opt/nbtpm, then the five plugin files to Plugins/NpmManager. Each action refuses an existing destination. HMI is not restarted.");
        installState=text("Connect SSH and select a valid store kit first.",14,MUTED);card.addView(installState);
        stageManager=button(card,"Install diagnostics",true);actions.add(stageManager);
        installPlugin=button(card,"Install plugin files",true);actions.add(installPlugin);
        removeStore=button(card,"Remove diagnostics",false);actions.add(removeStore);diagnostics.add(removeStore);
        deleteAside=button(card,"Delete aside copies",false);actions.add(deleteAside);diagnostics.add(deleteAside);
        hint(card,"Install plugin files publishes Plugins/NpmManager next to NbtAad. Remove moves the current store aside and keeps that copy. Delete aside copies removes only those nbtpm-removed directories after confirmation. HMI is not restarted.");

        page=page("Activity","Progress, installation results and recovery references.");
        card=card(page,"Session log","Records actions, timing, SSH results and errors. Passwords, VINs and MAC addresses are redacted. Addresses may remain; review before sharing.");
        saveSessionLog=button(card,"Save session log",true);
        hint(card,"The bounded log is kept privately on the phone across restarts where possible. Saving opens Android's document picker; nothing is sent automatically. Firmware bytes and relay diagnostic traffic are not logged.");
        card=card(page,"ENET network report","Save the live Ethernet status and optional read-only HU network details collected through existing ENET SSH.");
        enetReportStatus=text("No ENET report collected yet.",13,MUTED);card.addView(enetReportStatus);
        collectHuNetwork=button(card,"Collect HU network via SSH",false);actions.add(collectHuNetwork);diagnostics.add(collectHuNetwork);
        saveEnetReport=button(card,"Save ENET report",false);
        hint(card,"HU collection reads interface, route, socket and filter information. Missing tools are reported. Addresses and public SSH fingerprints remain; recognized secrets and MACs are redacted. Nothing is sent automatically.");
        card=card(page,"HU diagnostic report","Read firmware hashes, file metadata and recovery-marker presence through existing SSH. No upload, executable deployment, installation or remount is performed.");
        reportStatus=text("No report collected in this session.",13,MUTED);card.addView(reportStatus);
        collectReport=button(card,"Collect HU report",true);actions.add(collectReport);diagnostics.add(collectReport);
        exportReport=button(card,"Save report JSON",false);
        hint(card,"The report excludes VIN, MAC, SSH address, host keys, credentials and log contents. File hashes are identifiers and do not approve native compatibility. Save opens Android's document picker; nothing is sent automatically.");
        storeStatus=text("No store plan report collected in this session.",13,MUTED);card.addView(storeStatus);
        collectStorePlan=button(card,"Collect store plan report",true);actions.add(collectStorePlan);diagnostics.add(collectStorePlan);
        exportStorePlan=button(card,"Save store plan JSON",false);
        hint(card,"Adds USB mount names, tool availability, volume text, plugin names and fixed boot-file markers to the firmware report. It does not remount, install, or execute USB files. Send the saved JSON back before any store installation.");
        card=card(page,"Latest operation","Credentials are not saved. Closing the app can interrupt an operation; already sent commands cannot be undone.");
        output=text("Preparing the bundled store. No vehicle connection has been made.",13,INK);output.setTypeface(Typeface.MONOSPACE);output.setTextIsSelectable(true);output.setPadding(0,dp(12),0,dp(12));card.addView(output);
        card=card(page,"Read-only diagnostics","Available after a verified SSH connection.");
        inventory=button(card,"System & plugin inventory",false);logs=button(card,"Read manager logs",false);status=button(card,"Read operation status",false);
        diagnostics.add(inventory);diagnostics.add(logs);diagnostics.add(status);actions.add(inventory);actions.add(logs);actions.add(status);
        LinearLayout nav=new LinearLayout(a);nav.setPadding(dp(12),dp(8),dp(12),dp(8));nav.setBackgroundColor(SURFACE);
        back=plainButton("Back");back.setOnClickListener(v->select(current==4?returnStep:Math.max(0,current-1)));
        stepLabel=text("1 / 4 ▾",13,MUTED);stepLabel.setGravity(Gravity.CENTER);stepLabel.setMinHeight(dp(48));stepLabel.setContentDescription("Choose any step");stepLabel.setOnClickListener(v->new AlertDialog.Builder(activity).setTitle("Go to step").setItems(new String[]{"1 · Connect","2 · SSH","3 · Version","4 · Install","Activity"},(d,i)->select(i)).show());
        next=plainButton("Continue");next.setOnClickListener(v->select(current+1));
        nav.addView(back,new LinearLayout.LayoutParams(0,dp(48),1));nav.addView(stepLabel,new LinearLayout.LayoutParams(0,dp(48),1));nav.addView(next,new LinearLayout.LayoutParams(0,dp(48),1));root.addView(nav);
        a.setContentView(root);root.requestApplyInsets();select(0);update(false,false,false);
    }
    void select(int index){
        if(index<0||index>4)return;
        audit.accept("Open "+new String[]{"Connect","SSH","Version","Install","Activity"}[index]);
        if(index==4&&current!=4)returnStep=current;current=index;
        android.view.inputmethod.InputMethodManager keyboard=(android.view.inputmethod.InputMethodManager)activity.getSystemService(Activity.INPUT_METHOD_SERVICE);keyboard.hideSoftInputFromWindow(root.getWindowToken(),0);
        for(int i=0;i<screens.size();i++)screens.get(i).setVisibility(i==index?View.VISIBLE:View.GONE);
        for(int i=0;i<steps.size();i++){Button b=steps.get(i);b.setBackground(shape(i==index?0xff173c38:SURFACE,10));b.setTextColor(i==index?TEAL:MUTED);b.setSelected(i==index);}
        refreshSteps();
    }
    void offerAccess(){if(current==0)select(1);}
    void offerVersion(){if(current==1)select(2);}
    private void requestConnection(){select(1);connect.performClick();}
    void report(boolean ready,String summary){reportReady=ready;reportStatus.setText(summary);exportReport.setEnabled(ready&&!busyNow);}
    void storePlan(boolean ready,String summary){storeReady=ready;storeStatus.setText(summary);exportStorePlan.setEnabled(ready&&!busyNow);}
    void storeCheck(boolean ready,String summary){storeCheckReady=ready;storeCheckStatus.setText(summary);saveStoreCheck.setEnabled(ready&&!busyNow);}
    void recoveryReport(boolean ready,String summary){recoveryReportReady=ready;recoveryStatus.setText(summary);saveRecoveryReport.setEnabled(ready&&!busyNow);}
    void enetReport(boolean ready,String summary){enetReportReady=ready;enetReportStatus.setText(summary);saveEnetReport.setEnabled(ready&&!busyNow);}
    void liveEthernet(String ethernet,String car,String hu,String detail){
        ethernetStatus.setText("Ethernet: "+ethernet);ethernetStatus.setTextColor("Connected".equals(ethernet)?TEAL:MUTED);
        carStatus.setText("Car: "+car);carStatus.setTextColor(car.startsWith("Identified")?TEAL:MUTED);
        huStatus.setText("HU: "+hu);huStatus.setTextColor(hu.startsWith("Visible:")?TEAL:MUTED);liveDetail.setText(detail);
    }
    void vehicleReady(){vehicleReady=true;refreshSteps();}
    void managerKit(boolean ready,String summary){kitReady=ready;managerStatus.setText(summary);refreshSteps();}
    private void refreshSteps(){
        if(next==null)return;
        back.setText(current==4?"Back to steps":"Back");back.setEnabled(current>0);
        stepLabel.setText(current==4?"Steps ▾":(current+1)+" / 4 ▾");next.setVisibility(current>=3?View.INVISIBLE:View.VISIBLE);
        boolean ready=(current==0&&(vehicleReady||connectedNow))||(current==1&&connectedNow)||(current==2&&kitReady);
        next.setText(current==0?"Continue to SSH":ready?"Continue":"Skip step");next.setEnabled(true);
        stageManager.setEnabled(!busyNow&&connectedNow&&kitReady);
        installPlugin.setEnabled(!busyNow&&connectedNow&&kitReady);
        checkStore.setEnabled(!busyNow&&connectedNow&&kitReady);
        installState.setText(!kitReady?"Select a valid bundled or local store kit in Version.":!connectedNow?"Connect SSH in step 2 before installation.":"Already installed? Use Check store above. Otherwise install diagnostics first, then plugin files.");
    }
    void observeActions(java.util.function.Consumer<String> observer){audit=observer;}
    void update(boolean busy,boolean connected,boolean unlocking){
        busyNow=busy;connectedNow=connected;connection.setText(connected?"HU connected / ENET":"Connect your head unit");
        progress.setVisibility(busy?View.VISIBLE:View.INVISIBLE);
        for(Button button:actions)button.setEnabled(!busy);
        for(Button button:diagnostics)button.setEnabled(!busy&&connected);
        connect.setEnabled(!busy&&!connected);detect.setEnabled(!busy);disconnect.setEnabled(connected||busy);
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
    private Button plainButton(String label){Button b=new Button(activity){@Override public boolean performClick(){audit.accept(getText().toString());return super.performClick();}};b.setText(label);b.setAllCaps(false);b.setTextColor(TEAL);b.setTextSize(14);b.setMinHeight(dp(48));b.setStateListAnimator(null);b.setElevation(0);b.setBackground(shape(FIELD,10));return b;}
    private Button button(LinearLayout p,String label,boolean primary){Button b=plainButton(label);b.setTextColor(new ColorStateList(new int[][]{new int[]{-android.R.attr.state_enabled},new int[]{}},new int[]{MUTED,primary?0xff091315:TEAL}));b.setBackgroundTintList(new ColorStateList(new int[][]{new int[]{-android.R.attr.state_enabled},new int[]{}},new int[]{FIELD,primary?TEAL:0xff203a3a}));b.setPadding(dp(12),dp(10),dp(12),dp(10));LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);lp.topMargin=dp(10);p.addView(b,lp);return b;}
    private void hint(LinearLayout p,String value){TextView t=text(value,13,MUTED);t.setPadding(0,dp(7),0,dp(3));t.setLineSpacing(dp(2),1);p.addView(t);}
    private TextView text(String value,int size,int color){TextView t=new TextView(activity);t.setText(value);t.setTextSize(size);t.setTextColor(color);return t;}
    private LinearLayout column(){LinearLayout l=new LinearLayout(activity);l.setOrientation(LinearLayout.VERTICAL);return l;}
    private GradientDrawable shape(int color,int radius){GradientDrawable d=new GradientDrawable();d.setColor(color);d.setCornerRadius(dp(radius));return d;}
    private int dp(int value){return Math.round(value*activity.getResources().getDisplayMetrics().density);}
}
