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
    final EditText host,port,user,password,pin,gateway;
    final CheckBox legacy;
    final RadioGroup transport;
    private final RadioButton enetChoice,wifiChoice;
    final TextView output,detected,managerStatus;
    final Button connect,disconnect,enable,cancel,inventory,logs,status,detect,pickManager,useBundled,precheckManager,stageManager,reconcileManager,collectReport,exportReport,wifiSettings;
    private final TextView routeHelp;
    private final TextView connection,operation,stepLabel,installState,reportStatus;
    private boolean reportReady;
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

        LinearLayout page=page("Connect","Use ENET for initial setup, or existing CarPlay Wi-Fi for read-only access.");
        LinearLayout card=card(page,"Connection","Choose the connection before checking access. Changing it clears the previous address and fingerprint.");
        transport=new RadioGroup(a);transport.setOrientation(RadioGroup.VERTICAL);
        enetChoice=new RadioButton(a);enetChoice.setId(View.generateViewId());enetChoice.setText("ENET · initial setup and diagnostics");enetChoice.setTextColor(INK);enetChoice.setMinHeight(dp(48));transport.addView(enetChoice);
        wifiChoice=new RadioButton(a);wifiChoice.setId(View.generateViewId());wifiChoice.setText("CarPlay Wi-Fi · read-only access");wifiChoice.setTextColor(INK);wifiChoice.setMinHeight(dp(48));transport.addView(wifiChoice);
        transport.check(enetChoice.getId());card.addView(transport);
        routeHelp=text("Connect USB-C Ethernet → ENET → vehicle OBD port. Internet is needed only for relay SSH activation.",13,MUTED);card.addView(routeHelp);
        wifiSettings=button(card,"Open Android Wi-Fi settings",false);
        card=card(page,"Check access","Park the vehicle and keep power stable. ENET searches vehicle identity and SSH hosts. Wi-Fi checks only the local CarPlay address and gateway candidates on port 22.");
        detect=button(card,"Search for the car",true);actions.add(detect);
        detected=text("No vehicle selected yet.",14,MUTED);detected.setPadding(0,dp(12),0,dp(6));card.addView(detected);
        hint(card,"Searching does not enable SSH or install anything. If several vehicles or SSH servers respond, you choose the target.");
        Button manual=button(card,"Enter connection details manually",false);manual.setOnClickListener(v->select(1));
        card=card(page,"What you need","Initial installation and SSH activation use ENET. Wireless diagnostics require an existing SSH server reachable from the CarPlay Wi-Fi. Wireless Android Auto alone does not prove SSH access.");
        hint(card,"This APK includes a store kit. You can also select a local manager ZIP on the Version step.");

        page=page("SSH access","Use existing SSH access, or enable it after confirming the vehicle.");
        card=card(page,"Connect securely","Detected addresses are filled in automatically. Verify the SSH host key using a trusted connection before signing in.");
        host=field(card,"Head unit IPv4 address","Detected or entered manually",false);host.setInputType(InputType.TYPE_CLASS_PHONE);
        user=field(card,"Username","root",false);user.setText("root");
        password=field(card,"Password","Not saved",true);
        pin=field(card,"Verified SSH fingerprint","SHA256:…",false);
        LinearLayout advanced=column();advanced.setVisibility(View.GONE);
        Button advancedButton=button(card,"Advanced connection settings +",false);advancedButton.setOnClickListener(v->{boolean open=advanced.getVisibility()!=View.VISIBLE;advanced.setVisibility(open?View.VISIBLE:View.GONE);advancedButton.setText(open?"Advanced connection settings −":"Advanced connection settings +");});card.addView(advanced);
        port=field(advanced,"SSH port","22",false);port.setText("22");port.setInputType(InputType.TYPE_CLASS_NUMBER);
        legacy=new CheckBox(a);legacy.setText("Legacy RSA / SHA-1 compatibility");legacy.setTextColor(INK);legacy.setTextSize(14);advanced.addView(legacy);
        connect=button(card,"Connect to head unit",true);actions.add(connect);
        disconnect=button(card,"Disconnect",false);
        Button reportFromSsh=button(card,"Collect HU report without installing",false);actions.add(reportFromSsh);diagnostics.add(reportFromSsh);reportFromSsh.setOnClickListener(v->requestReport());
        card=card(page,"SSH not enabled?","ENET only. Requires a separate Internet connection. Vehicle selection and data sharing are confirmed before any activation commands are sent.");
        gateway=field(card,"Diagnostic gateway IPv4","Detected or entered manually",false);gateway.setInputType(InputType.TYPE_CLASS_PHONE);
        enable=button(card,"Identify vehicle & enable SSH…",false);actions.add(enable);
        hint(card,"Relay activation is experimental. Cancellation cannot undo commands already sent.");

        page=page("Store version","The version shipped in this APK is selected automatically.");
        card=card(page,"Bundled store","No release lookup or download is needed. Its archive and payload hashes are checked locally.");
        managerStatus=text("Verifying bundled store…",14,INK);managerStatus.setPadding(0,dp(12),0,dp(6));card.addView(managerStatus);
        useBundled=button(card,"Use bundled version",true);actions.add(useBundled);
        pickManager=button(card,"Choose local store ZIP",false);actions.add(pickManager);
        hint(card,"Local ZIPs must contain a complete manager bootstrap kit. Generic plugin ZIPs and installer scripts are refused. Use a trusted build.");
        card=card(page,"Native startup is still restricted","The included store is a development snapshot. Its native firmware allowlist is empty. Files can be installed, but the store will not start in iDrive until its native firmware and startup requirements are met.");

        page=page("Install","The app checks the HU before presenting the final confirmation.");
        card=card(page,"Install the selected store","Tools go to /opt/nbtpm and the plugin to HMI Plugins/NpmManager. Existing installations are refused. HMI is not restarted automatically.");
        installState=text("Connect SSH and select a valid store kit first.",14,MUTED);card.addView(installState);
        Button reportInstead=button(card,"Collect report instead of installing",false);actions.add(reportInstead);diagnostics.add(reportInstead);reportInstead.setOnClickListener(v->requestReport());
        stageManager=button(card,"Install now",true);actions.add(stageManager);
        precheckManager=button(card,"Run checks only",false);actions.add(precheckManager);diagnostics.add(precheckManager);
        hint(card,"The installer verifies copies and the read-only volume state. The native startup restrictions stay in place. Installation and recovery have not been qualified on your HU.");
        reconcileManager=button(card,"Check previous installation",false);actions.add(reconcileManager);diagnostics.add(reconcileManager);

        page=page("Activity","Progress, installation results and recovery references.");
        card=card(page,"HU diagnostic report","Read firmware hashes, file metadata and recovery-marker presence through existing SSH. No upload, executable deployment, installation or remount is performed.");
        reportStatus=text("No report collected in this session.",13,MUTED);card.addView(reportStatus);
        collectReport=button(card,"Collect HU report",true);actions.add(collectReport);diagnostics.add(collectReport);
        exportReport=button(card,"Save report JSON",false);
        hint(card,"The report excludes VIN, MAC, SSH address, host keys, credentials and log contents. File hashes are identifiers and do not approve native compatibility. Save opens Android's document picker; nothing is sent automatically.");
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
        if(index==4&&current!=4)returnStep=current;current=index;
        android.view.inputmethod.InputMethodManager keyboard=(android.view.inputmethod.InputMethodManager)activity.getSystemService(Activity.INPUT_METHOD_SERVICE);keyboard.hideSoftInputFromWindow(root.getWindowToken(),0);
        for(int i=0;i<screens.size();i++)screens.get(i).setVisibility(i==index?View.VISIBLE:View.GONE);
        for(int i=0;i<steps.size();i++){Button b=steps.get(i);b.setBackground(shape(i==index?0xff173c38:SURFACE,10));b.setTextColor(i==index?TEAL:MUTED);b.setSelected(i==index);}
        refreshSteps();
    }
    void offerAccess(){if(current==0)select(1);}
    void offerVersion(){if(current==1)select(2);}
    private void requestReport(){collectReport.performClick();}
    void report(boolean ready,String summary){reportReady=ready;reportStatus.setText(summary);exportReport.setEnabled(ready&&!busyNow);}
    void vehicleReady(){vehicleReady=true;refreshSteps();}
    void managerKit(boolean ready,String summary){kitReady=ready;managerStatus.setText(summary);refreshSteps();}
    private void refreshSteps(){
        if(next==null)return;
        back.setText(current==4?"Back to steps":"Back");back.setEnabled(current>0);
        stepLabel.setText(current==4?"Steps ▾":(current+1)+" / 4 ▾");next.setVisibility(current>=3?View.INVISIBLE:View.VISIBLE);
        boolean ready=(current==0&&(vehicleReady||connectedNow))||(current==1&&connectedNow)||(current==2&&kitReady);
        next.setText(ready?"Continue":"Skip step");next.setEnabled(true);
        stageManager.setEnabled(!busyNow&&connectedNow&&kitReady&&!wifiMode());
        installState.setText(wifiMode()?"CarPlay Wi-Fi is read-only. Disconnect and select ENET in Connect for initial installation.":!kitReady?"Select a valid bundled or local store kit in Version.":!connectedNow?"Connect SSH in step 2 before installation.":"Ready to check this HU and review installation. Native HMI startup remains restricted.");
    }
    boolean wifiMode(){return transport.getCheckedRadioButtonId()==wifiChoice.getId();}
    void routeChanged(){
        vehicleReady=false;detected.setText("No target selected for this connection.");
        detect.setText(wifiMode()?"Check CarPlay Wi-Fi SSH":"Search for the car");
        routeHelp.setText(wifiMode()?"Keep the phone on the existing CarPlay Wi-Fi used by Android Auto. The app does not join or reconfigure networks. SSH must already be enabled; no relay or installation is available over Wi-Fi.":"Connect USB-C Ethernet → ENET → vehicle OBD port. Internet is needed only for relay SSH activation.");
        update(busyNow,connectedNow,false);
    }
    void update(boolean busy,boolean connected,boolean unlocking){busyNow=busy;connectedNow=connected;connection.setText(connected?(wifiMode()?"HU connected · Wi-Fi read-only":"HU connected · ENET"):"Connect your head unit");progress.setVisibility(busy?View.VISIBLE:View.INVISIBLE);for(Button b:actions)b.setEnabled(!busy);for(Button b:diagnostics)b.setEnabled(!busy&&connected);connect.setEnabled(!busy&&!connected);detect.setEnabled(!busy&&!connected);disconnect.setEnabled(connected||busy);cancel.setVisibility(unlocking?View.VISIBLE:View.GONE);exportReport.setEnabled(reportReady&&!busy);enable.setEnabled(!busy&&!connected&&!wifiMode());enetChoice.setEnabled(!busy&&!connected);wifiChoice.setEnabled(!busy&&!connected);wifiSettings.setEnabled(!busy&&!connected);refreshSteps();}
    void message(String message){output.setText(message);String first=message.split("\\n",2)[0];operation.setText((first.length()>75?first.substring(0,72)+"…":first)+" · Activity →");}
    private LinearLayout page(String title,String subtitle){ScrollView s=new ScrollView(activity);s.setFillViewport(true);LinearLayout c=column();c.setPadding(dp(18),dp(20),dp(18),dp(20));TextView h=text(title,28,INK);h.setTypeface(null,Typeface.BOLD);c.addView(h);hint(c,subtitle);s.addView(c);pages.addView(s,new LinearLayout.LayoutParams(-1,-1));screens.add(s);return c;}
    private LinearLayout card(LinearLayout p,String title,String subtitle){LinearLayout c=column();c.setPadding(dp(18),dp(18),dp(18),dp(18));c.setBackground(shape(SURFACE,16));LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);lp.topMargin=dp(16);p.addView(c,lp);TextView t=text(title,18,INK);t.setTypeface(null,Typeface.BOLD);c.addView(t);hint(c,subtitle);return c;}
    private EditText field(LinearLayout p,String label,String placeholder,boolean secret){TextView caption=text(label,13,INK);caption.setPadding(0,dp(16),0,dp(6));p.addView(caption);EditText e=new EditText(activity);e.setId(View.generateViewId());caption.setLabelFor(e.getId());e.setHint(placeholder);e.setHintTextColor(MUTED);e.setTextColor(INK);e.setTextSize(15);e.setSingleLine(true);e.setSaveEnabled(false);e.setPadding(dp(12),dp(10),dp(12),dp(10));e.setMinHeight(dp(50));e.setBackground(shape(FIELD,10));e.setInputType(InputType.TYPE_CLASS_TEXT|(secret?InputType.TYPE_TEXT_VARIATION_PASSWORD:InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS));e.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);p.addView(e,new LinearLayout.LayoutParams(-1,-2));return e;}
    private Button plainButton(String label){Button b=new Button(activity);b.setText(label);b.setAllCaps(false);b.setTextColor(TEAL);b.setTextSize(14);b.setMinHeight(dp(48));b.setStateListAnimator(null);b.setElevation(0);b.setBackground(shape(FIELD,10));return b;}
    private Button button(LinearLayout p,String label,boolean primary){Button b=plainButton(label);b.setTextColor(new ColorStateList(new int[][]{new int[]{-android.R.attr.state_enabled},new int[]{}},new int[]{MUTED,primary?0xff091315:TEAL}));b.setBackgroundTintList(new ColorStateList(new int[][]{new int[]{-android.R.attr.state_enabled},new int[]{}},new int[]{FIELD,primary?TEAL:0xff203a3a}));b.setPadding(dp(12),dp(10),dp(12),dp(10));LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);lp.topMargin=dp(10);p.addView(b,lp);return b;}
    private void hint(LinearLayout p,String value){TextView t=text(value,13,MUTED);t.setPadding(0,dp(7),0,dp(3));t.setLineSpacing(dp(2),1);p.addView(t);}
    private TextView text(String value,int size,int color){TextView t=new TextView(activity);t.setText(value);t.setTextSize(size);t.setTextColor(color);return t;}
    private LinearLayout column(){LinearLayout l=new LinearLayout(activity);l.setOrientation(LinearLayout.VERTICAL);return l;}
    private GradientDrawable shape(int color,int radius){GradientDrawable d=new GradientDrawable();d.setColor(color);d.setCornerRadius(dp(radius));return d;}
    private int dp(int value){return Math.round(value*activity.getResources().getDisplayMetrics().density);}
}
