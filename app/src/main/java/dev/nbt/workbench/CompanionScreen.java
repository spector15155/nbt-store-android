package dev.nbt.workbench;

import android.app.*;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.*;
import android.view.*;
import android.widget.*;
import java.util.*;

/** Four tabs on one screen. Navigation never opens another activity. */
public final class CompanionScreen {
    private static final int INK=0xfff1f3f5,MUTED=0xffa7b1bb,ACCENT=0xff8cd7c5,BG=0xff101417,SURFACE=0xff1a2025,FIELD=0xff252d34,LINE=0xff354049,AMBER=0xffffcf93,DANGER=0xffffa9a3;
    public interface Listener {
        void onConnectHu();void onInstallStore();void onReviewOperation();void onStartInstalledStore();void onOpenTetherSettings();
        void onStoreAutostart(boolean enabled);void onRemoveStoreFiles();
        void onCheckBluetooth();default void onStopStore(){}default void onManagePlugins(){}void onUpdateStore();
        void onInstallAgent();default void onStartAgent(){}default void onRestartAgent(){}void onAgentAutostart(boolean enabled);void onRemoveAgent();void onStartSsh();
        void onPickNbtpkg();void onInstallNbtpkg();
        default void onOwnerKey(boolean export){}
        default void onAndroidChannel(boolean enabled){} default void onAndroidCheck(){} default void onAndroidInstall(){}
        default void onUnstable(boolean enabled){} default void onManageOpened(){} default void onImportRelease(){} default void onDownloadRelease(){} default void onPreviousRelease(){}
        void onOpenLog();void onCheckStore();void onOperationStatus();
        void onCancelDownload();
        default void onChooseBluetoothHeadUnit(){}
        default void onReadHuOverview(){}
        default void onRepositories(){} void onRefreshCatalog();void onRefreshInventory();void onDownload(String id);
        void onInstall(String id);void onUpdate(String id);void onRemove(String id);
    }
    private final Activity activity;private final Listener listener;private final boolean compact;
    private final LinearLayout root,catalogRows,installPage,labPage,debugPage;
    private final ScrollView storeScroll,installScroll,labScroll,debugScroll;
    private final TextView title,subtitle,connectionText,connectionDetail,agentState,installKitState,messageText,countText,enetLine;
    private final ProgressBar progress;
    private final EditText search;
    private final Button cancelDownload;
    private final Button removeStoreFiles;
    private final CheckBox storeAutostart,agentAutostart,unstable;
    private final TextView installHint;
    private final LinearLayout notice;
    private final Button dismissNotice;
    private final Runnable hideNotice=this::clearNotice;
    private final Button installAgent,removeAgent,startSsh,startAgent;
    private final TextView installedAgentState;
    private final TextView routeBadge,androidStatus;
    private final CheckBox androidChannel;
    private final Button androidCheck,androidInstall;
    private final TextView sshLine,bluetoothLine,bluetoothStage,managerInstalled,agentVersion,operationState;
    private final Button readOverview,chooseHeadUnit,addPackage;
    private final TextView removalReadiness;
    private String installedStoreVersion="";
    private boolean supportsAgentUpdate;
    private boolean storePresent,agentPresent,agentCurrent,agentAbsent;
    private boolean storeUnknown=true,agentUnknown=true,agentNewer,storeNewer,agentStopped,storeRunning;
    private String activeError;
    private boolean enrolled;
    private boolean reviewRequired;
    private boolean reviewOverBluetooth;
    private boolean storeAutostartKnown,agentAutostartKnown;
    private String enetLabel="ENET not connected";
    private final Button importRelease,getLatest,downloadRelease,previousRelease;
    private final Button storeTab,installTab,labTab,debugTab,refreshButton,inventoryButton,tetherSettings,connectHu,installStore,startStore,advancedToggle,checkBluetooth,pluginsButton,logButton,checkStore,operationStatus;
    private final EditText proxyHost,proxyPort;
    private boolean manualStartAllowed=true;
    private String localPackageSummary="";
    private boolean localPackageSupported;
    private final List<Button> filters=new ArrayList<>();
    private final Map<String,String> installed=new HashMap<>(),downloads=new HashMap<>();
    private final Map<String,AppSupport> support=new HashMap<>();
    private final Map<String,String> chosen=new HashMap<>();
    private List<CatalogRelease> releases=Collections.emptyList();
    private Button exportKey,importKey;
    private boolean storeOnly;
    public void setStoreOnly(boolean value){if(storeOnly!=value){storeOnly=value;renderRows();}updateEnabled();}
    private boolean connected,enetConnected,stale=true,snapshot,busy,agentValid,catalogLoading,catalogLoaded;
    private String query="",catalogError="",selectedName="",catalogNote="";
    private int tab,filter;

    public CompanionScreen(Activity a,Listener listener){
        activity=a;this.listener=listener;compact=a.getResources().getConfiguration().screenHeightDp<500||a.getResources().getConfiguration().fontScale>=1.5f;root=column();root.setBackgroundColor(BG);root.setFocusableInTouchMode(true);root.requestFocus();
        LinearLayout header=column();header.setPadding(dp(20),dp(compact?4:20),dp(20),dp(compact?4:12));
        TextView brand=text("NBT / COMPANION",11,MUTED);brand.setLetterSpacing(.12f);header.addView(brand);if(compact)brand.setVisibility(View.GONE);
        LinearLayout titleRow=row();titleRow.setGravity(Gravity.CENTER_VERTICAL);
        title=text("Store",compact?20:32,INK);title.setTypeface(null,Typeface.BOLD);
        titleRow.addView(title,new LinearLayout.LayoutParams(0,-2,1));
        routeBadge=text("Offline",12,MUTED);
        routeBadge.setSingleLine(true);routeBadge.setGravity(Gravity.CENTER);
        routeBadge.setPadding(dp(8),dp(6),dp(8),dp(6));
        routeBadge.setOnClickListener(v->showLab());
        titleRow.addView(routeBadge,new LinearLayout.LayoutParams(-2,dp(48)));
        addPackage=iconButton(StoreIcon.PLUS,"Add local package");
        addPackage.setOnClickListener(v->openLocalPackage());titleRow.addView(addPackage,new LinearLayout.LayoutParams(dp(48),dp(48)));
        space(header,titleRow,compact?0:8);
        subtitle=text("Apps for your iDrive",14,MUTED);space(header,subtitle,4);if(compact)subtitle.setVisibility(View.GONE);root.addView(header);
        LinearLayout operation=column();operation.setPadding(dp(20),0,dp(20),0);
        progress=new ProgressBar(a,null,android.R.attr.progressBarStyleHorizontal);progress.setIndeterminate(true);progress.setVisibility(View.GONE);operation.addView(progress,new LinearLayout.LayoutParams(-1,dp(3)));
        notice=row();
        notice.setGravity(Gravity.CENTER_VERTICAL);
        messageText=text("",14,INK);
        messageText.setPadding(0,dp(8),0,dp(8));
        messageText.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        notice.addView(messageText,new LinearLayout.LayoutParams(0,-2,1));
        dismissNotice=button("\u00d7",false);
        dismissNotice.setContentDescription("Dismiss message");
        dismissNotice.setTextSize(20);
        dismissNotice.setOnClickListener(v->{activeError=null;clearNotice();});
        notice.addView(dismissNotice,new LinearLayout.LayoutParams(dp(48),dp(48)));
        notice.setVisibility(View.GONE);
        operation.addView(notice);
        cancelDownload=button("Cancel download",false);cancelDownload.setOnClickListener(v->listener.onCancelDownload());cancelDownload.setVisibility(View.GONE);operation.addView(cancelDownload);
        root.addView(operation);

        FrameLayout body=new FrameLayout(a);root.addView(body,new LinearLayout.LayoutParams(-1,0,1));

        storeScroll=new ScrollView(a);storeScroll.setFillViewport(true);body.addView(storeScroll,new FrameLayout.LayoutParams(-1,-1));
        LinearLayout store=column();store.setPadding(dp(20),dp(14),dp(20),dp(24));storeScroll.addView(store);
        LinearLayout carCard=card(store);LinearLayout carLine=row();carLine.setGravity(Gravity.CENTER_VERTICAL);
        carLine.addView(icon(StoreIcon.CAR,ACCENT,24),new LinearLayout.LayoutParams(dp(24),dp(24)));
        LinearLayout carText=column();
        carText.setPadding(dp(12),0,0,0);
        connectionText=text("Disconnected",15,INK);
        connectionText.setTypeface(null,Typeface.BOLD);
        connectionText.setSingleLine(true);
        connectionText.setEllipsize(TextUtils.TruncateAt.END);
        connectionText.setAutoSizeTextTypeUniformWithConfiguration(12,15,1,android.util.TypedValue.COMPLEX_UNIT_SP);
        carText.addView(connectionText,new LinearLayout.LayoutParams(-1,-2));
        connectionDetail=text("",12,MUTED);
        connectionDetail.setSingleLine(true);
        connectionDetail.setEllipsize(TextUtils.TruncateAt.END);
        connectionDetail.setVisibility(View.GONE);
        space(carText,connectionDetail,4);
        carLine.addView(carText,new LinearLayout.LayoutParams(0,-2,1));
        carCard.addView(carLine);
        TextView connectionAction=text("\u203a",24,MUTED);
        connectionAction.setGravity(Gravity.CENTER);
        connectionAction.setSingleLine(true);
        connectionAction.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        carLine.addView(connectionAction,new LinearLayout.LayoutParams(dp(24),-2));
        carCard.setMinimumHeight(dp(76));carCard.setBackground(interactive(SURFACE,12));carCard.setFocusable(true);carCard.setOnClickListener(v->showLab());carCard.setContentDescription("Head unit connection. Open Connect.");
        LinearLayout searchBox=row();searchBox.setGravity(Gravity.CENTER_VERTICAL);searchBox.setPadding(dp(12),0,dp(8),0);searchBox.setBackground(shape(SURFACE,12));searchBox.addView(icon(StoreIcon.SEARCH,MUTED,20),new LinearLayout.LayoutParams(dp(20),dp(20)));
        search=new EditText(a);search.setSingleLine();search.setTextSize(15);search.setTextColor(INK);search.setHintTextColor(MUTED);search.setHint("Search apps");search.setBackgroundColor(android.graphics.Color.TRANSPARENT);search.setPadding(dp(12),dp(12),0,dp(12));search.setSaveEnabled(false);search.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);search.setMinimumHeight(dp(52));searchBox.addView(search,new LinearLayout.LayoutParams(0,-2,1));space(store,searchBox,18);
        search.addTextChangedListener(new TextWatcher(){public void beforeTextChanged(CharSequence s,int start,int count,int after){}public void onTextChanged(CharSequence s,int start,int before,int count){query=s.toString().trim().toLowerCase(Locale.ROOT);renderRows();}public void afterTextChanged(Editable s){}});
        LinearLayout filterRow=row();String[] names={"All apps","Installed","Updates"};for(int i=0;i<names.length;i++){final int at=i;Button button=button(names[i],false);button.setTextSize(12);button.setPadding(dp(8),0,dp(8),0);button.setOnClickListener(v->{
            filter=at;renderRows();
            if(needsInventory() && connected && !snapshot && !busy)listener.onRefreshInventory();
        });LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(0,-2,1);if(i>0)p.leftMargin=dp(6);filterRow.addView(button,p);filters.add(button);}space(store,filterRow,14);
        LinearLayout tools=row();tools.setGravity(Gravity.CENTER_VERTICAL);countText=text("Available apps",17,INK);countText.setTypeface(null,Typeface.BOLD);tools.addView(countText,new LinearLayout.LayoutParams(0,-2,1));
        inventoryButton=iconButton(StoreIcon.CAR,"Refresh installed apps");inventoryButton.setOnClickListener(v->listener.onRefreshInventory());tools.addView(inventoryButton,new LinearLayout.LayoutParams(dp(48),dp(48)));
        refreshButton=iconButton(StoreIcon.REFRESH,"Refresh catalog");refreshButton.setOnClickListener(v->listener.onRefreshCatalog());tools.addView(refreshButton,new LinearLayout.LayoutParams(dp(48),dp(48)));space(store,tools,12);catalogRows=column();store.addView(catalogRows);

        installScroll=new ScrollView(a);installScroll.setFillViewport(false);body.addView(installScroll,new FrameLayout.LayoutParams(-1,-1));installPage=column();installPage.setPadding(dp(20),0,dp(20),dp(24));installScroll.addView(installPage);
        LinearLayout connection=section(installPage,"CONNECTION","Head unit");
        enetLine=text("ENET: not detected",14,MUTED);space(connection,enetLine,8);
        sshLine=text("SSH: not connected",14,MUTED);space(connection,sshLine,4);
        bluetoothLine=text("Bluetooth: disconnected",14,MUTED);space(connection,bluetoothLine,4);
        tetherSettings=button("Ethernet settings",false);tetherSettings.setOnClickListener(v->listener.onOpenTetherSettings());
        connectHu=button("Connect",true);connectHu.setOnClickListener(v->listener.onConnectHu());LinearLayout enetActions=row();twoButtons(enetActions,tetherSettings,connectHu);space(connection,enetActions,16);
        readOverview=button("Refresh HU details",false);
        readOverview.setOnClickListener(v->listener.onReadHuOverview());
        space(installPage,readOverview,8);
        LinearLayout installation=section(installPage,"STORE","NBT Store");
        managerInstalled=text("Version unknown",14,MUTED);space(installation,managerInstalled,6);
        installKitState=text("Store components",13,MUTED);space(installation,installKitState,8);
        getLatest=button("Download components",false);
        getLatest.setOnClickListener(v->listener.onDownloadRelease());
        space(installation,getLatest,8);
        getLatest.setVisibility(View.GONE);
        installStore=button("Install / update store",true);installStore.setOnClickListener(v->requestStoreInstall());
        installHint=text("Connect to the HU to install or update the store.",13,MUTED);space(installation,installHint,8);
        startStore=button("Start",false);startStore.setOnClickListener(v->{if(connected && !enetConnected && storeRunning)listener.onStopStore();else if(enetConnected)listener.onStartInstalledStore();});
        storeAutostart=autostartCheck("Store autostart",listener::onStoreAutostart);space(installation,storeAutostart,8);
        removeStoreFiles=button("Remove",false);danger(removeStoreFiles);removeStoreFiles.setOnClickListener(v->listener.onRemoveStoreFiles());
        componentActions(installation,installStore,startStore,removeStoreFiles);
        pluginsButton=button("Manage plugins",false);
        pluginsButton.setOnClickListener(v->listener.onManagePlugins());
        space(installation,pluginsButton,10);
        removalReadiness=text("",13,MUTED);removalReadiness.setVisibility(View.GONE);space(installation,removalReadiness,8);
        labScroll=new ScrollView(a);labScroll.setFillViewport(false);body.addView(labScroll,new FrameLayout.LayoutParams(-1,-1));labPage=column();labPage.setPadding(dp(20),0,dp(20),dp(24));labScroll.addView(labPage);
        installPage.removeView(connection);labPage.addView(connection);
        LinearLayout bluetooth=section(labPage,"BLUETOOTH","Connect to the paired HU");
        agentState=text("No Bluetooth agent",13,MUTED);space(bluetooth,agentState,8);
        bluetoothStage=text("Choose the paired head unit to connect.",13,MUTED);space(bluetooth,bluetoothStage,6);
        checkBluetooth=button("Check Bluetooth connection",false);checkBluetooth.setOnClickListener(v->listener.onCheckBluetooth());space(bluetooth,checkBluetooth,16);
        chooseHeadUnit=button("Choose paired HU",false);chooseHeadUnit.setOnClickListener(v->listener.onChooseBluetoothHeadUnit());space(bluetooth,chooseHeadUnit,8);
        startSsh=button("Start stock SSH",true);startSsh.setOnClickListener(v->listener.onStartSsh());space(bluetooth,startSsh,8);

        LinearLayout installedService=section(installPage,"BLUETOOTH","Bluetooth agent");
        agentVersion=text("Version unknown",14,MUTED);space(installedService,agentVersion,6);
        installedAgentState=text("Install once over ENET. Autostart starts the agent with the store.",13,MUTED);space(installedService,installedAgentState,8);
        installAgent=button("Install",true);
        installAgent.setOnClickListener(v->{
            if(NativeRelease.current()==null){listener.onInstallAgent();return;}
            if(agentUnknown){listener.onReadHuOverview();return;}
            if(agentNewer)return;
            listener.onInstallAgent();
        });
        agentAutostart=autostartCheck("Agent autostart",listener::onAgentAutostart);space(installedService,agentAutostart,8);
        removeAgent=button("Remove",false);danger(removeAgent);removeAgent.setOnClickListener(v->listener.onRemoveAgent());
        startAgent=button("Start",false);
        startAgent.setOnClickListener(v->{
            if(enetConnected && agentPid>0 && enrolled)listener.onRestartAgent();
            else if(enetConnected)listener.onStartAgent();
        });
        componentActions(installedService,installAgent,startAgent,removeAgent);

        debugScroll=new ScrollView(a);debugScroll.setFillViewport(false);body.addView(debugScroll,new FrameLayout.LayoutParams(-1,-1));debugPage=column();debugPage.setPadding(dp(20),0,dp(20),dp(24));debugScroll.addView(debugPage);
        LinearLayout sources=section(debugPage,"STORE","Plugin sources");
        Button repositories=button("Repositories",false);
        repositories.setOnClickListener(v->listener.onRepositories());
        space(sources,repositories,8);
        LinearLayout phone=section(debugPage,"UPDATES","NBT Store for Android");
        androidStatus=text("",14,MUTED);
        space(phone,androidStatus,8);
        androidChannel=autostartCheck("Include unstable releases",listener::onAndroidChannel);
        androidChannel.setText("Include unstable releases");
        space(phone,androidChannel,8);
        androidCheck=button("Check for updates",false);
        androidCheck.setOnClickListener(v->listener.onAndroidCheck());
        space(phone,androidCheck,8);
        androidInstall=button("Update",true);
        androidInstall.setVisibility(View.GONE);
        androidInstall.setOnClickListener(v->listener.onAndroidInstall());
        space(phone,androidInstall,8);
        LinearLayout updates=section(debugPage,"HEAD UNIT","Store and agent");
        unstable=autostartCheck("Include unstable releases",listener::onUnstable);
        unstable.setText("Include unstable releases");
        space(updates,unstable,8);
        downloadRelease=button("Download for offline use",false);
        downloadRelease.setOnClickListener(v->listener.onDownloadRelease());
        space(updates,downloadRelease,16);
        importRelease=button("Import test kit (.nbtkit)",false);
        importRelease.setOnClickListener(v->listener.onImportRelease());
        space(updates,importRelease,8);
        previousRelease=button("Use previous download",false);
        previousRelease.setOnClickListener(v->listener.onPreviousRelease());
        space(updates,previousRelease,8);
        LinearLayout diagnostics=section(debugPage,"DIAGNOSTICS","Logs and checks");
        logButton=button("Session log",false);logButton.setOnClickListener(v->listener.onOpenLog());space(diagnostics,logButton,16);
        checkStore=button("Check installed store",false);checkStore.setOnClickListener(v->listener.onCheckStore());space(diagnostics,checkStore,8);
        operationStatus=button("Last operation status",false);operationStatus.setOnClickListener(v->listener.onOperationStatus());space(diagnostics,operationStatus,8);

        LinearLayout keys=section(debugPage,"OWNER ACCESS","Key backup");
        note(keys,"Connect over Bluetooth. Export a password-protected backup, then import it on another phone. Both phones keep owner access.");
        exportKey=button("Export key",false);importKey=button("Import key",false);
        exportKey.setOnClickListener(v->listener.onOwnerKey(true));
        importKey.setOnClickListener(v->listener.onOwnerKey(false));
        LinearLayout keyActions=row();twoButtons(keyActions,exportKey,importKey);space(keys,keyActions,12);
        LinearLayout lastAction=section(debugPage,"ACTIVITY","Last store action");
        operationState=text("No store action recorded.",13,MUTED);space(lastAction,operationState,8);
        advancedToggle=button("SSH proxy",false);space(debugPage,advancedToggle,16);
        LinearLayout advanced=column();advanced.setVisibility(View.GONE);
        advancedToggle.setOnClickListener(v->{boolean open=advanced.getVisibility()!=View.VISIBLE;advanced.setVisibility(open?View.VISIBLE:View.GONE);advancedToggle.setText(open?"Hide SSH proxy":"SSH proxy");});
        note(advanced,"Optional HTTP proxy for enabling SSH. The car connection stays direct.");
        proxyHost=field(advanced,"HTTP proxy host","Empty for a direct connection");
        proxyPort=field(advanced,"HTTP proxy port","8080");proxyPort.setInputType(InputType.TYPE_CLASS_NUMBER);
        debugPage.addView(advanced);

        LinearLayout details=section(debugPage,"CONNECTION","Connection details");
        for(TextView line:new TextView[]{enetLine,sshLine,bluetoothLine}){
            connection.removeView(line);
            space(details,line,6);
        }
        String version="";try{version=a.getPackageManager().getPackageInfo(a.getPackageName(),0).versionName;}catch(Exception ignored){}
        TextView about=text("NBT Store  "+version,12,MUTED);about.setGravity(Gravity.CENTER);space(debugPage,about,18);

        LinearLayout nav=row();nav.setGravity(Gravity.CENTER);nav.setPadding(dp(8),dp(6),dp(8),dp(6));nav.setBackgroundColor(SURFACE);
        storeTab=navButton("Store",StoreIcon.STORE,0);installTab=navButton("Manage HU",StoreIcon.DOWNLOAD,1);labTab=navButton("Connect",StoreIcon.BLUETOOTH,2);debugTab=navButton("Tools",StoreIcon.LOG,3);
        nav.addView(labTab,new LinearLayout.LayoutParams(0,-2,1));nav.addView(installTab,new LinearLayout.LayoutParams(0,-2,1));nav.addView(storeTab,new LinearLayout.LayoutParams(0,-2,1));nav.addView(debugTab,new LinearLayout.LayoutParams(0,-2,1));
        storeTab.setMinimumHeight(dp(52));installTab.setMinimumHeight(dp(52));labTab.setMinimumHeight(dp(52));debugTab.setMinimumHeight(dp(52));
        root.addView(nav,new LinearLayout.LayoutParams(-1,-2));
        root.setOnApplyWindowInsetsListener((v,insets)->{v.setPadding(insets.getSystemWindowInsetLeft(),insets.getSystemWindowInsetTop(),insets.getSystemWindowInsetRight(),insets.getSystemWindowInsetBottom());return insets;});
        showCatalogScreen();updateConnectionCard();renderRows();updateEnabled();
    }

    public View getView(){return root;}
    public int selectedTab(){return tab;}
    boolean needsInventory(){return tab==0 && filter!=0;}
    public void setDownloadCancelable(boolean cancelable){cancelDownload.setVisibility(cancelable?View.VISIBLE:View.GONE);}
    public void setProxy(String host,String port){proxyHost.setText(host==null?"":host);proxyPort.setText(port==null?"":port);}
    public String proxyHost(){return proxyHost.getText().toString().trim();}
    public String proxyPort(){return proxyPort.getText().toString().trim();}
    public void setManualStartAllowed(boolean allowed){manualStartAllowed=allowed;updateEnabled();}
    void setInstalledStoreVersion(String version){installedStoreVersion=version;updateEnabled();}
    public void setOperationReviewRequired(boolean required,boolean bluetooth){
        reviewRequired=required;
        reviewOverBluetooth=bluetooth;
        updateEnabled();
    }
    public android.os.Bundle saveNavigation(){
        android.os.Bundle b=new android.os.Bundle();
        b.putInt("tab",tab);b.putInt("filter",filter);b.putString("search",search.getText().toString());
        b.putInt("storeScroll",storeScroll.getScrollY());b.putInt("installScroll",installScroll.getScrollY());b.putInt("labScroll",labScroll.getScrollY());b.putInt("debugScroll",debugScroll.getScrollY());
        return b;
    }
    public void restoreNavigation(android.os.Bundle b){
        if(b==null)return;
        filter=Math.max(0,Math.min(2,b.getInt("filter")));
        search.setText(b.getString("search",""));
        int restored=b.getInt("tab");
        if(restored==1 && b.containsKey("advanced") && !b.containsKey("installScroll")) restored=2;
        select(Math.max(0,Math.min(3,restored)));
        renderRows();
        storeScroll.post(()->storeScroll.scrollTo(0,b.getInt("storeScroll")));
        installScroll.post(()->installScroll.scrollTo(0,b.getInt("installScroll",b.getInt("settingsScroll"))));
        labScroll.post(()->labScroll.scrollTo(0,b.getInt("labScroll",b.getInt("settingsScroll"))));
        debugScroll.post(()->debugScroll.scrollTo(0,b.getInt("debugScroll")));
    }
    public void showSettings(){showDebug();}
    public void showLab(){select(2);}
    public void showInstall(){select(1);}
    public void showDebug(){select(3);}
    public void showCatalogScreen(){select(0);}
    private void select(int at){
        tab=at;
        storeScroll.setVisibility(at==0?View.VISIBLE:View.GONE);
        installScroll.setVisibility(at==1?View.VISIBLE:View.GONE);
        labScroll.setVisibility(at==2?View.VISIBLE:View.GONE);
        debugScroll.setVisibility(at==3?View.VISIBLE:View.GONE);
        addPackage.setVisibility(at==0?View.VISIBLE:View.GONE);
        title.setText(at==0?"Store":at==1?"Manage HU":at==2?"Connect":"Tools");
        subtitle.setText(at==0?"Apps for your iDrive":at==1?"Versions, updates and autostart":at==2?"ENET, SSH and Bluetooth":"Logs and checks");
        tabAppearance(storeTab,at==0,StoreIcon.STORE);
        tabAppearance(installTab,at==1,StoreIcon.DOWNLOAD);
        tabAppearance(labTab,at==2,StoreIcon.BLUETOOTH);
        tabAppearance(debugTab,at==3,StoreIcon.LOG);
        android.view.inputmethod.InputMethodManager keyboard=(android.view.inputmethod.InputMethodManager)activity.getSystemService(Activity.INPUT_METHOD_SERVICE);
        keyboard.hideSoftInputFromWindow(root.getWindowToken(),0);
    }
    public boolean handleBack(){if(tab!=0){showCatalogScreen();return true;}return false;}
    public void setHeadUnit(String name){selectedName=name==null?"":name;}
    public void androidUpdate(String version,boolean previews,String note,AndroidRelease release){
        androidChannel.setChecked(previews);
        androidStatus.setText("Installed "+version+(note.isEmpty()?"":"\n"+note));
        androidInstall.setVisibility(release==null?View.GONE:View.VISIBLE);
        if(release!=null)androidInstall.setText("Update to "+release.version);
        androidChannel.setEnabled(!busy);
        androidCheck.setEnabled(!busy);
        androidInstall.setEnabled(!busy);
    }

    public void setUnstable(boolean enabled){unstable.setChecked(enabled);}
    public void setLatest(NativeRelease latest){
        NativeRelease current=NativeRelease.current();
        boolean switchBack=current!=null && current.preview && !unstable.isChecked();
        downloadRelease.setText(switchBack?"Download stable release":"Download for offline use");
        boolean available=latest!=null && (latest.newerThan(current) || switchBack && !latest.preview && !latest.version.equals(current.version));
        getLatest.setVisibility(available?View.VISIBLE:View.GONE);
        if(available)getLatest.setText((latest.preview?"Pre-release ":"Stable ")+latest.version+" \u00b7 Download");
    }
    public void setStoreKit(String summary){installKitState.setText(summary);}
    public void setLinkDetails(String ethernet,String ssh,String bluetooth){
        if(!ethernet.contentEquals(enetLine.getText()))enetLine.setText(ethernet);
        if(!ssh.contentEquals(sshLine.getText()))sshLine.setText(ssh);
        if(!bluetooth.contentEquals(bluetoothLine.getText()))bluetoothLine.setText(bluetooth);
    }
    public void setBluetoothProgress(String text){if(!text.contentEquals(bluetoothStage.getText()))bluetoothStage.setText(text);}
    public void setBluetoothAction(String action){if(!action.contentEquals(checkBluetooth.getText()))checkBluetooth.setText(action);}
    public void setRemovalReadiness(String readiness){
        removalReadiness.setText(readiness);removalReadiness.setVisibility(readiness.isEmpty()?View.GONE:View.VISIBLE);
    }
    public void setHuOverview(String installed,String bundledStore,String bundledAgent,HuOverview info,
                              boolean observed,boolean stopped,boolean running){
        agentPid=info.agentPid();agentStopped=stopped;
        if(stopped)agentState.setText("Bluetooth agent stopped");
        storeRunning=running;
        storeUnknown=installedStoreVersion.isEmpty() && (!observed || info.storeKit().isEmpty() && !info.storeAbsent());
        storeNewer=HuOverview.compare(installed,bundledStore)==HuOverview.Version.NEWER;
        HuOverview.Version agent=HuOverview.compare(info.agentVersion(),bundledAgent);
        agentUnknown=agent==HuOverview.Version.UNKNOWN && !(bundledAgent.isEmpty() && observed);
        agentNewer=agent==HuOverview.Version.NEWER;
        storePresent=!info.storeKit().isEmpty();
        agentAbsent=info.agentVersion().equals("Absent");
        agentPresent=!info.agentVersion().isEmpty() && !agentAbsent && !info.agentVersion().equals("Unreported");
        agentCurrent=agent==HuOverview.Version.CURRENT;
        supportsAgentUpdate=agent==HuOverview.Version.OLDER &&
                HuOverview.compare(info.agentVersion(),"0.2.18-dev")!=HuOverview.Version.OLDER;
        String version=!installedStoreVersion.isEmpty()?installedStoreVersion:storePresent?installed:info.storeAbsent()?"Not installed":"Version unknown";
        managerInstalled.setText(version+(running?" \u00b7 Running":info.managerState().equals("inactive")?" \u00b7 Inactive":storeNewer?" \u00b7 Newer than download":""));
        agentVersion.setText((agentPresent?info.agentVersion():agentAbsent?"Not installed":"Version unknown")+(bundledAgent.isEmpty()?"":" \u00b7 Available "+bundledAgent));
        String ssh=info.omapSsh().equals("unknown")?"":" \u00b7 OMAP SSH "+info.omapSsh();
        installedAgentState.setText(agentPid>0?"Running \u00b7 PID "+agentPid+ssh:agentPid==0?"Stopped"+ssh:connected?"Running \u00b7 Connected":agentStopped?"Stopped":agentNewer?"Newer than download":agentCurrent && enrolled?"Paired with this phone":bundledAgent.isEmpty()?"Download components in Tools":"Available offline");
        updateEnabled();
    }
    public void setAutostartState(HuOverview store,HuOverview agent){
        boolean storeOn=store.storeAutostart().equals("on"),agentOn=agent.agentAutostart().equals("on");
        storeAutostartKnown=storeOn||store.storeAutostart().equals("off");
        boolean agentAbsent=agent.agentVersion().equals("Absent");
        agentAutostartKnown=!agentAbsent&&(agentOn||agent.agentAutostart().equals("off"));
        storeAutostart.setChecked(storeOn);
        agentAutostart.setChecked(agentOn&&agentAutostartKnown);
        storeAutostart.setText(!storeAutostartKnown?"Store autostart \u00b7 Unverified":"Store autostart");
        agentAutostart.setText(agentAbsent?"Agent autostart \u00b7 Agent not installed":
                !agentAutostartKnown?"Agent autostart \u00b7 Unverified":
                agentOn&&agent.storeAutostart().equals("off")?"Agent autostart \u00b7 Store autostart is off":"Agent autostart");
        updateEnabled();
    }
    private CheckBox autostartCheck(String label,java.util.function.Consumer<Boolean> action){
        CheckBox check=new CheckBox(activity);
        check.setText(label+" \u00b7 Unverified");
        check.setTextSize(14);
        check.setMinHeight(dp(48));
        check.setTextColor(new ColorStateList(new int[][]{new int[]{-android.R.attr.state_enabled},new int[]{}},new int[]{MUTED,INK}));
        check.setButtonTintList(new ColorStateList(new int[][]{new int[]{-android.R.attr.state_enabled},new int[]{android.R.attr.state_checked},new int[]{}},new int[]{MUTED,ACCENT,INK}));
        check.setOnClickListener(v->{
            boolean requested=check.isChecked();
            check.setChecked(!requested);
            action.accept(requested);
        });
        return check;
    }
    public void setStoreOperation(String label){
        operationState.setText(label.isEmpty()?"No store action recorded.":label);
    }
    public void setNbtpkg(String summary,boolean supported){
        localPackageSummary=summary==null?"":summary;localPackageSupported=supported;
    }
    AlertDialog openLocalPackage(){
        if(busy||tab!=0)return null;
        AlertDialog.Builder dialog=new AlertDialog.Builder(activity).setTitle("Install a .nbtpkg").setNegativeButton("Close",null);
        if(localPackageSummary.isEmpty()){
            return dialog.setMessage("Choose a package to verify before installing it on the HU.")
                    .setPositiveButton("Choose .nbtpkg",(d,w)->listener.onPickNbtpkg()).show();
        }
        boolean canInstall=connected&&!storeOnly&&agentValid&&localPackageSupported;
        String hint=!localPackageSupported?"\n\nThis package format cannot be installed.":
                canInstall?"":"\n\nConnect to the HU over Bluetooth to install this package.";
        dialog.setMessage(localPackageSummary+hint).setNeutralButton("Choose another",(d,w)->listener.onPickNbtpkg());
        if(canInstall)dialog.setPositiveButton("Install .nbtpkg",(d,w)->listener.onInstallNbtpkg());
        return dialog.show();
    }
    public void setCatalogNote(String note){catalogNote=note==null?"":note;}
    public void setCatalogLoading(){catalogLoading=true;catalogError="";renderRows();updateEnabled();}
    public void showCatalogError(){catalogLoading=false;catalogError="Could not refresh apps. Check the phone's Internet connection and try again.";renderRows();updateEnabled();}
    public void showCatalog(List<CatalogRelease> available,Map<String,String> versions){showCatalog(available,versions,false);}
    public void showCatalog(List<CatalogRelease> available,Map<String,String> versions,boolean live){releases=available==null?Collections.emptyList():new ArrayList<>(available);installed.clear();if(versions!=null)installed.putAll(versions);snapshot=versions!=null && live && connected && !stale;catalogLoading=false;catalogLoaded=true;catalogError="";updateConnectionCard();renderRows();updateEnabled();}
    public void showInventory(Map<String,String> versions,boolean live){installed.clear();if(versions!=null)installed.putAll(versions);snapshot=versions!=null&&live&&connected&&!stale;updateConnectionCard();renderRows();updateEnabled();}
    public void setConnection(String status,boolean connected,boolean stale){this.connected=connected;this.stale=stale;if(!connected || stale)snapshot=false;updateConnectionCard();if(status!=null)connectionText.setContentDescription(status);updateEnabled();renderRows();}
    public void setAgentState(boolean valid,String expiry){agentValid=valid;agentState.setText(storeOnly?(connected?"Connected \u00b7 Store access":"Store access"):valid?(expiry.isEmpty()?"Installed Bluetooth agent":"Bluetooth agent until "+expiry)+(connected?" \u00b7 connected":" \u00b7 waiting for the car"):"Choose a paired head unit");agentState.setTextColor(valid?ACCENT:MUTED);updateEnabled();}
    public void setInstalledAgent(boolean remembered,CompanionClient.AgentState state){
        enrolled=state!=null?state.installed():remembered;
    }
    public void setBusy(String message){setBusy(message!=null&&!message.isEmpty(),message);}
    public void setBusy(boolean value,String message){
        boolean changed=busy!=value;
        busy=value;
        androidCheck.setEnabled(!value);
        androidInstall.setEnabled(!value);
        androidChannel.setEnabled(!value);
        progress.setVisibility(value?View.VISIBLE:View.GONE);
        if(value && changed)activeError=null;
        if(value && message!=null && message.startsWith("Transfer \u00b7 ") && message.contains("%")){
            int end=message.indexOf('%');
            String percent=message.substring("Transfer \u00b7 ".length(),end);
            if(percent.matches("[0-9]{1,3}")){
                progress.setIndeterminate(false);
                progress.setProgress(Math.min(100,Integer.parseInt(percent)));
            }
        }else progress.setIndeterminate(true);
        if(activeError!=null){
            if(changed)renderRows();
            updateEnabled();
            return;
        }
        if(value){
            notice.removeCallbacks(hideNotice);
            dismissNotice.setVisibility(View.GONE);
            messageText.setTextColor(ACCENT);
            messageText.setText(message!=null && message.contains(" \u00b7 ")?message:StatusText.progress(message));
            notice.setVisibility(View.VISIBLE);
        }else if(changed)clearNotice();
        if(changed)renderRows();
        updateEnabled();
    }
    private void clearNotice(){
        notice.removeCallbacks(hideNotice);
        notice.setVisibility(View.GONE);
    }
    public void showMessage(String message){showMessage(message,false);}
    public void showFailure(String message){showMessage(message,true);}
    private void showMessage(String message,boolean failure){
        if(message==null || message.isBlank() || (busy && !failure))return;
        if(!failure && activeError!=null)return;
        if(failure)activeError=message;
        notice.removeCallbacks(hideNotice);
        messageText.setText(StatusText.summary(message,failure));
        messageText.setTextColor(failure?DANGER:INK);
        dismissNotice.setVisibility(failure?View.VISIBLE:View.GONE);
        notice.setVisibility(View.VISIBLE);
        if(!failure)notice.postDelayed(hideNotice,5000);
    }
    public void setDownloaded(String id,String version){if(!version.equals(downloads.put(id,version)))renderRows();}
    public void syncDownloads(Map<String,String> values){
        if(!downloads.equals(values)){downloads.clear();downloads.putAll(values);renderRows();}
    }
    public void setProgramSupport(String id,boolean supported,String reason){setAppSupport(id,supported,false,reason);}
    public void setAppSupport(String id,boolean install,boolean remove,String reason){if(id!=null)support.put(id,new AppSupport(install,remove,reason));renderRows();}
    private boolean huLinked(){return connected||enetConnected;}
    private boolean matches(CatalogRelease r){if(!query.isEmpty()&&!r.name.toLowerCase(Locale.ROOT).contains(query)&&!r.id.contains(query))return false;String id=r.huId;return filter==0 || snapshot && installed.containsKey(id) && (filter==1 || updateAvailable(installed.get(id),r.version));}
    private static boolean updateAvailable(String current,String latest){try{return current!=null && current.matches("[0-9]{1,3}\\.[0-9]{1,3}\\.[0-9]{1,3}") && CatalogRelease.compareVersions(latest,current)>0;}catch(RuntimeException error){return false;}}
    private void renderRows(){
        if(catalogRows==null)return;catalogRows.removeAllViews();for(int i=0;i<filters.size();i++){filters.get(i).setBackground(interactive(i==filter?0xff2b443e:SURFACE,8));filters.get(i).setTextColor(i==filter?ACCENT:MUTED);filters.get(i).setSelected(i==filter);}
        countText.setText(filter==0?"Available apps":filter==1?"Installed apps":"Available updates");
        if(filter!=0&&!snapshot){if(connected)empty("Installed list unavailable","Refresh to get a complete, current list. Missing or partial responses do not count as an empty list.","Refresh installed apps",listener::onRefreshInventory);else empty("Head unit is not connected","Installed versions appear after a Bluetooth session.","Open Bluetooth",this::showLab);return;}
        if(!catalogError.isEmpty()){TextView warning=text(catalogError,13,AMBER);space(catalogRows,warning,8);}
        if(filter==0&&catalogLoading&&releases.isEmpty()){empty("Checking for apps","The catalog downloads over your phone's Internet connection.",null,null);return;}
        if(!catalogNote.isEmpty())note(catalogRows,catalogNote);
        int shown=0;
        Set<String> catalogIds=new HashSet<>();
        Map<String,CatalogRelease> cards=new LinkedHashMap<>();
        for(CatalogRelease release:releases){
            catalogIds.add(release.huId);
            if(!cards.containsKey(release.id) || release.key().equals(chosen.get(release.id)))cards.put(release.id,release);
        }
        for(CatalogRelease release:cards.values())if(matches(release)){appRow(release);shown++;}

        if(filter==1&&snapshot)for(Map.Entry<String,String> row:installed.entrySet())if(!catalogIds.contains(row.getKey())&&(query.isEmpty()||(row.getKey().equals("NbtAad")?"android auto":row.getKey().toLowerCase(Locale.ROOT)).contains(query))){LinearLayout card=card(catalogRows);TextView name=text(row.getKey().equals("NbtAad")?"Android Auto":row.getKey(),18,INK);card.addView(name);note(card,"Installed on HU \u00b7 "+(row.getValue().equals("unknown")?"version unavailable":row.getValue()));shown++;}
        if(shown==0){String heading=!query.isEmpty()?"No matching apps":filter==1?"No installed apps":filter==2?(catalogLoading?"Checking update availability":!catalogError.isEmpty()?"Update availability unknown":"No confirmed updates"):!catalogError.isEmpty()?"Catalog unavailable":!catalogNote.isEmpty()?"No compatible catalog entries":catalogLoaded?"No apps published yet":"Catalog unavailable";String help=filter==2?"Only known installed versions can be compared with the catalog.":filter==1?"Apps reported by your head unit will appear here.":!query.isEmpty()?"Try another name or choose a different filter.":"Published apps will appear here.";if(filter==0&&query.isEmpty()&&!catalogNote.isEmpty())help=catalogNote;empty(heading,help,filter==0&&query.isEmpty()?"Refresh":null,listener::onRefreshCatalog);}
    }
    private static void applyCatalogIcon(ImageView image,CatalogRelease release){
        if(release.icon.isEmpty())return;
        try{
            byte[] data=android.util.Base64.decode(release.icon,android.util.Base64.DEFAULT);
            android.graphics.BitmapFactory.Options bounds=new android.graphics.BitmapFactory.Options();
            bounds.inJustDecodeBounds=true;
            android.graphics.BitmapFactory.decodeByteArray(data,0,data.length,bounds);
            if("image/png".equals(bounds.outMimeType) && bounds.outWidth>0 && bounds.outWidth<=256 &&
                    bounds.outHeight>0 && bounds.outHeight<=256){
                android.graphics.Bitmap icon=android.graphics.BitmapFactory.decodeByteArray(data,0,data.length);
                if(icon!=null)image.setImageBitmap(icon);
            }
        }catch(IllegalArgumentException ignored){ /* Keep the default icon. */ }
    }
    private void appRow(CatalogRelease release){
        LinearLayout card=card(catalogRows);LinearLayout heading=row();heading.setGravity(Gravity.CENTER_VERTICAL);ImageView image=icon(release.id.equals(CatalogRelease.AA_ID)?StoreIcon.CAR:StoreIcon.STORE,ACCENT,28);applyCatalogIcon(image,release);
        image.setPadding(dp(10),dp(10),dp(10),dp(10));image.setBackground(shape(0xff203d38,14));heading.addView(image,new LinearLayout.LayoutParams(dp(52),dp(52)));LinearLayout texts=column();texts.setPadding(dp(12),0,0,0);TextView name=text(release.name,18,INK);name.setTypeface(null,Typeface.BOLD);texts.addView(name);TextView version=text(release.version+" \u00b7 "+release.sourceName+(release.prerelease?" \u00b7 Pre-release":""),13,MUTED);space(texts,version,4);heading.addView(texts,new LinearLayout.LayoutParams(0,-2,1));card.addView(heading);
        String id=release.huId,current=snapshot?installed.get(id):null;String state=current==null?(snapshot?"Not installed on HU":"Installed status unavailable"):current.equals("unknown")?"Installed \u00b7 version unavailable":"Installed "+current+(updateAvailable(current,release.version)?" \u00b7 update available":"");if(release.id.equals("aa-tile"))state="Program status is not reported by this HU";
        TextView status=text(state,13,current!=null?ACCENT:MUTED);space(card,status,12);if(release.version.equals(downloads.get(release.key())))note(card,"Verified download saved on this phone");

        String downloadLabel=release.version.equals(downloads.get(release.key()))?"Download again":"Download";
        LinearLayout actions=row();
        heading.setOnClickListener(v->appDetails(release));
        Button details=button("Versions",false);details.setOnClickListener(v->appDetails(release));
        AppSupport appSupport=support.get(release.id);
        boolean supported=!storeOnly && (appSupport==null || appSupport.install);
        if(supported&&connected){
            Button primary=button(actionLabel(current,release.version),true);
            primary.setEnabled(!busy&&!catalogLoading);
            primary.setOnClickListener(v->{if(!busy)listener.onInstall(release.key());});
            Button download=button(downloadLabel,false);download.setEnabled(!busy);download.setOnClickListener(v->{if(!busy)listener.onDownload(release.key());});
            twoButtons(actions,details,download);space(card,actions,16);space(card,primary,8);
        }else{
            Button primary=button(downloadLabel,true);primary.setEnabled(!busy);primary.setOnClickListener(v->{if(!busy)listener.onDownload(release.key());});
            twoButtons(actions,details,primary);
            note(card,supported?"Connect over Bluetooth and refresh installed apps to install.":"Head-unit installation is not available for this app.");
            space(card,actions,16);
        }
    }
    private static String actionLabel(String current,String version){
        if(current==null)return "Install";
        if(current.equals("unknown"))return "Update";
        int order=CatalogRelease.compareVersions(version,current);
        return order==0?"Reinstall":order<0?"Downgrade":"Update";
    }

    private void appDetails(CatalogRelease selected){
        List<CatalogRelease> options=new ArrayList<>();
        List<String> labels=new ArrayList<>();
        Set<String> seen=new HashSet<>();
        int initial=0;
        for(CatalogRelease r:releases){
            if(!r.id.equals(selected.id))continue;
            if(r.key().equals(selected.key()))initial=options.size();
            options.add(r);
            String current=snapshot?installed.get(r.huId):null;
            labels.add(r.version+" \u00b7 "+r.sourceName+(seen.add(r.repository)?" \u00b7 Latest":"")+
                    (r.prerelease?" \u00b7 Pre-release":"")+(r.version.equals(current)?" \u00b7 Installed":"")+
                    (downloads.containsKey(r.key())?" \u00b7 Offline":""));
        }
        if(options.isEmpty())return;
        LinearLayout box=column();box.setPadding(dp(20),dp(8),dp(20),dp(12));
        Spinner versions=new Spinner(activity);
        ArrayAdapter<String> adapter=new ArrayAdapter<>(activity,android.R.layout.simple_spinner_item,labels);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        versions.setAdapter(adapter);versions.setSelection(initial);
        box.addView(versions,new LinearLayout.LayoutParams(-1,dp(52)));
        TextView info=new TextView(activity);info.setTextIsSelectable(true);
        space(box,info,10);
        ScrollView scroll=new ScrollView(activity);scroll.addView(box);
        AlertDialog dialog=new AlertDialog.Builder(activity).setTitle(selected.name).setView(scroll)
                .setNegativeButton("Close",null).setNeutralButton("Download",null).setPositiveButton("Install",null).create();
        dialog.show();
        Button install=dialog.getButton(AlertDialog.BUTTON_POSITIVE),download=dialog.getButton(AlertDialog.BUTTON_NEUTRAL);
        Runnable update=()->{
            CatalogRelease r=options.get(versions.getSelectedItemPosition());
            String current=snapshot?installed.get(r.huId):null;
            AppSupport value=support.get(r.id);
            install.setVisibility(connected&&!storeOnly&&(value==null||value.install)?View.VISIBLE:View.GONE);
            install.setEnabled(!busy&&!catalogLoading);download.setEnabled(!busy&&!catalogLoading);
            install.setText(actionLabel(current,r.version));
            info.setText(r.repository+"\n"+r.id+"\nInstalled: "+(!snapshot?"not checked":current==null?"not reported":current)+
                    (r.id.equals("aa-tile")?"\nInstalls the tile program only.":"")+
                    (value!=null&&value.reason!=null?"\n"+value.reason:"")+
                    (r.notes.isEmpty()?"":"\n\n"+r.notes));
        };
        versions.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener(){
            public void onItemSelected(AdapterView<?> parent,View view,int position,long id){update.run();}
            public void onNothingSelected(AdapterView<?> parent){}
        });
        update.run();
        dialog.setOnDismissListener(d->{
            int pos=versions.getSelectedItemPosition();
            if(pos>=0){chosen.put(selected.id,options.get(pos).key());renderRows();}
        });
        install.setOnClickListener(v->{CatalogRelease r=options.get(versions.getSelectedItemPosition());dialog.dismiss();listener.onInstall(r.key());});
        download.setOnClickListener(v->{CatalogRelease r=options.get(versions.getSelectedItemPosition());dialog.dismiss();listener.onDownload(r.key());});
    }

    private void empty(String heading,String detail,String action,Runnable callback){LinearLayout empty=column();empty.setGravity(Gravity.CENTER);empty.setPadding(dp(12),dp(38),dp(12),dp(34));ImageView icon=icon(StoreIcon.STORE,MUTED,38);empty.addView(icon,new LinearLayout.LayoutParams(dp(40),dp(40)));TextView h=text(heading,20,INK);h.setTypeface(null,Typeface.BOLD);h.setGravity(Gravity.CENTER);space(empty,h,18);TextView description=text(detail,14,MUTED);description.setGravity(Gravity.CENTER);description.setLineSpacing(dp(3),1);space(empty,description,8);        if(action!=null){Button button=button(action,false);button.setEnabled(!busy&&(!action.equals("Refresh")||!catalogLoading));button.setOnClickListener(v->{if(callback!=null)callback.run();});space(empty,button,18);}catalogRows.addView(empty);}
    private boolean canInstallBluetooth(){return connected&&(!reviewRequired||reviewOverBluetooth);}
    private AlertDialog confirmUpdate(String name,Runnable action){
        return new AlertDialog.Builder(activity).setTitle("Update "+name+"?")
            .setNegativeButton("Cancel",null)
            .setPositiveButton("Update",(d,w)->{if(!busy)action.run();}).show();
    }
    AlertDialog requestStoreInstall(){
        if(busy)return null;
        if(!reviewRequired && storeUnknown){listener.onReadHuOverview();return null;}
        if(!reviewRequired && storeNewer)return null;
        if(reviewRequired && reviewOverBluetooth && canInstallBluetooth())listener.onUpdateStore();
        else if(enetConnected){
            listener.onInstallStore();
        }else if(canInstallBluetooth())listener.onUpdateStore();
        return null;
    }
    private boolean connectingEnet,listening,ethernet;
    private String previousRoute="";
    private int agentPid=-1;
    void setRouteAction(boolean connecting,boolean waiting,boolean cable,String previous){
        connectingEnet=connecting;listening=waiting;ethernet=cable;previousRoute=previous;
        updateEnabled();updateConnectionCard();
    }
    private void updateEnabled(){
        if(exportKey!=null){exportKey.setEnabled(connected&&!busy&&!storeOnly);importKey.setEnabled(connected&&!busy&&storeOnly);}
        if(refreshButton==null)return;refreshButton.setEnabled(!catalogLoading);inventoryButton.setVisibility(connected?View.VISIBLE:View.GONE);inventoryButton.setEnabled(!busy&&connected);
        tetherSettings.setEnabled(!busy);
        connectHu.setEnabled(!busy||connectingEnet);
        connectHu.setText(connectingEnet?"Cancel":enetConnected?"Disconnect ENET":ethernet?"Connect ENET":
                connected?"Disconnect":listening?"Cancel":"Connect");
        boolean installAvailable=enetConnected||canInstallBluetooth();
        boolean installed=installAvailable&&!reviewRequired&&!installedStoreVersion.isEmpty();
        installStore.setText(reviewRequired?"Resume":installed?"Installed":storeUnknown?"Refresh":
                storeNewer?"Newer version":storePresent?"Update":"Install");
        startAgent.setVisibility(!storeOnly && enetConnected && (agentCurrent || agentNewer) && enrolled?View.VISIBLE:View.GONE);
        startAgent.setText(enetConnected && agentPid>0 && enrolled?"Restart":"Start");
        startAgent.setEnabled(!busy && !storeOnly && enetConnected);
        installAgent.setText(NativeRelease.current()==null?"Install / update":agentUnknown?"Refresh":agentNewer?"Newer version":agentCurrent && enrolled?"Installed":
                agentCurrent?"Connect":agentPresent?(enetConnected||supportsAgentUpdate?"Update":"Use ENET"):"Install");
        installStore.setEnabled(!busy && installAvailable && !installed && (!storeNewer || reviewRequired));
        String installNote=reviewRequired?"Recovery required. Resume checks the last operation first.":
                !installAvailable?"Connect to the head unit.":!enetConnected&&!storeRunning?"Start requires ENET.":"";
        installHint.setText(installNote);
        installHint.setVisibility(installNote.isEmpty()?View.GONE:View.VISIBLE);
        boolean absent=!storePresent && !storeUnknown && !installed;
        boolean canStop=connected && !enetConnected && storePresent && storeRunning;
        startStore.setText(canStop?"Stop":"Start");
        startStore.setEnabled(!busy&&(canStop || enetConnected&&manualStartAllowed&&!absent&&!storeUnknown&&!storeRunning&&!storeNewer));
        storeAutostart.setEnabled(!busy&&huLinked()&&storeAutostartKnown&&!absent);removeStoreFiles.setEnabled(!busy&&huLinked()&&storePresent&&!absent&&!storeUnknown);
        proxyHost.setEnabled(!busy&&!enetConnected);proxyPort.setEnabled(!busy&&!enetConnected);
        addPackage.setEnabled(!busy);
        pluginsButton.setVisibility(connected?View.VISIBLE:View.GONE);
        pluginsButton.setEnabled(!busy&&connected);
        checkBluetooth.setVisibility(connected || enetConnected || !listening && agentValid && ethernet?View.VISIBLE:View.GONE);
        checkBluetooth.setEnabled(!busy && !listening);
        chooseHeadUnit.setEnabled(!busy);
        readOverview.setEnabled(!busy&&(connected||enetConnected));
        startSsh.setEnabled(!busy&&connected&&!storeOnly);
        installAgent.setVisibility(storeOnly?View.GONE:View.VISIBLE);
        installAgent.setEnabled(!busy && !storeOnly && (NativeRelease.current()==null && (enetConnected || connected && enrolled && !reviewRequired) || (agentUnknown?huLinked():(enetConnected || connected && enrolled && supportsAgentUpdate && !reviewRequired) && !agentNewer && !(agentCurrent&&enrolled))));
        agentAutostart.setVisibility(!storeOnly&&enetConnected?View.VISIBLE:View.GONE);
        agentAutostart.setEnabled(!busy&&!storeOnly&&enetConnected&&agentAutostartKnown);
        removeAgent.setEnabled(!busy&&!storeOnly&&!agentAbsent&&!agentUnknown&&enetConnected);
        for(Button remove:new Button[]{removeAgent,removeStoreFiles})if(remove.getTag() instanceof Button more){
            more.setVisibility((remove==removeAgent?agentPresent&&!storeOnly&&enetConnected:storePresent)&&huLinked()?View.VISIBLE:View.GONE);
            more.setEnabled(!busy);
        }
        startStore.setVisibility(canStop || enetConnected&&!absent&&!storeUnknown&&!storeRunning?View.VISIBLE:View.GONE);
        startSsh.setVisibility(connected&&!storeOnly&&!enetConnected?View.VISIBLE:View.GONE);
        getLatest.setEnabled(!busy);
        unstable.setEnabled(!busy);
        downloadRelease.setEnabled(!busy);
        importRelease.setEnabled(!busy);
        previousRelease.setEnabled(!busy);
        logButton.setEnabled(!busy);checkStore.setEnabled(!busy&&enetConnected);operationStatus.setEnabled(!busy&&enetConnected);
        for(int i=0;i<catalogRows.getChildCount();i++)setAppButtonsEnabled(catalogRows.getChildAt(i));
    }
    public void setEnetStatus(boolean active,String label){
        if(enetConnected==active && enetLabel.equals(label))return;
        enetConnected=active;enetLabel=label==null?"ENET not connected":label;
        enetLine.setText(enetLabel);enetLine.setTextColor(active?ACCENT:MUTED);
        updateConnectionCard();
        renderRows();updateEnabled();
    }
    private void setAppButtonsEnabled(View view){if(view instanceof Button){if(busy)view.setEnabled(false);}else if(view instanceof ViewGroup){ViewGroup group=(ViewGroup)view;for(int i=0;i<group.getChildCount();i++)setAppButtonsEnabled(group.getChildAt(i));}}
    private Button navButton(String label,int icon,int index){Button b=button(label,false);b.setGravity(Gravity.CENTER);b.setTextSize(12);b.setPadding(0,dp(4),0,dp(4));b.setOnClickListener(v->{
            boolean openingManage=index==1 && tab!=1;
            select(index);
            if(openingManage)listener.onManageOpened();
            if(openingManage && huLinked() && !busy)listener.onReadHuOverview();
        });b.setContentDescription(label+" tab");return b;}
    private void updateConnectionCard(){
        routeBadge.setText(enetConnected?"ENET":connected?"Bluetooth":connectingEnet||listening?"Connecting\u2026":"Offline");
        routeBadge.setTextColor(huLinked()?ACCENT:MUTED);
        routeBadge.setContentDescription("Connection \u00b7 "+routeBadge.getText()+". Open Connect");
        routeBadge.setVisibility(compact?View.GONE:View.VISIBLE);
        connectionText.setText(enetConnected?"Connected \u00b7 ENET":connected?"Connected \u00b7 Bluetooth":connectingEnet||listening?"Connecting\u2026":"Disconnected");
        connectionText.setTextColor(huLinked()?ACCENT:INK);
        connectionDetail.setText(enetConnected&&connected?"Bluetooth ready":!huLinked()&&!previousRoute.isEmpty()?"Last connection \u00b7 "+previousRoute:"");
        connectionDetail.setVisibility(connectionDetail.length()==0?View.GONE:View.VISIBLE);
    }
    private void tabAppearance(Button b,boolean selected,int icon){if(b==null)return;b.setBackground(interactive(selected?0xff293b38:SURFACE,8));b.setTextColor(selected?ACCENT:MUTED);StoreIcon drawable=new StoreIcon(icon,selected?ACCENT:MUTED);drawable.setBounds(0,0,dp(22),dp(22));b.setCompoundDrawables(null,compact?null:drawable,null,null);b.setCompoundDrawablePadding(dp(4));b.setSelected(selected);}
    private LinearLayout card(LinearLayout parent){LinearLayout c=column();int padding=dp(compact?12:16);c.setPadding(padding,padding,padding,padding);GradientDrawable bg=shape(SURFACE,12);bg.setStroke(dp(1),LINE);c.setBackground(bg);LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(-1,-2);p.topMargin=dp(compact?8:12);parent.addView(c,p);return c;}
    private LinearLayout section(LinearLayout parent,String label,String heading){LinearLayout c=card(parent);if(!compact){TextView caption=text(label,11,MUTED);caption.setLetterSpacing(.1f);c.addView(caption);}TextView name=text(heading,compact?18:20,INK);name.setTypeface(null,Typeface.BOLD);space(c,name,compact?0:8);return c;}
    private void danger(Button b){b.setTextColor(new ColorStateList(new int[][]{new int[]{-android.R.attr.state_enabled},new int[]{}},new int[]{MUTED,DANGER}));b.setBackground(interactive(0xff382829,8));}
    private void note(LinearLayout p,String value){TextView t=text(value,13,MUTED);t.setLineSpacing(dp(2),1);space(p,t,7);}
    private EditText field(LinearLayout parent,String label,String hint){TextView caption=text(label,12,MUTED);space(parent,caption,8);EditText value=new EditText(activity);value.setHint(hint);value.setHintTextColor(MUTED);value.setTextColor(INK);value.setTextSize(14);value.setSingleLine(true);value.setPadding(dp(12),dp(8),dp(12),dp(8));value.setMinHeight(dp(48));value.setMinimumHeight(dp(48));value.setBackground(shape(FIELD,8));value.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);space(parent,value,8);return value;}
    private void space(LinearLayout p,View view,int top){LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);lp.topMargin=dp(top);p.addView(view,lp);}
    private void componentActions(LinearLayout card,Button... actions){
        LinearLayout buttons=row();
        for(Button original:actions){
            Button action=original;
            if(original==removeStoreFiles || original==removeAgent){
                boolean agent=original==removeAgent;
                action=button("\u22ee",false);
                action.setContentDescription(agent?"More agent actions":"More store actions");
                action.setOnClickListener(v->{
                    if(busy)return;
                    android.widget.PopupMenu menu=new android.widget.PopupMenu(activity,v);
                    if(agent && agentCurrent && enetConnected && enrolled)
                        menu.getMenu().add("Reinstall agent").setOnMenuItemClickListener(item->{if(!busy)listener.onInstallAgent();return true;});
                    if(!agent && enetConnected && !installedStoreVersion.isEmpty())
                        menu.getMenu().add("Verify files").setOnMenuItemClickListener(item->{if(!busy)listener.onCheckStore();return true;});
                    menu.getMenu().add(agent?"Remove agent":"Remove store").setEnabled(original.isEnabled())
                            .setOnMenuItemClickListener(item->{if(!busy && original.isEnabled())original.performClick();return true;});
                    menu.show();
                });
                original.setTag(action);
            }
            action.setTextSize(13);
            action.setMinWidth(0);
            action.setMinimumWidth(0);
            action.setPadding(dp(2),dp(8),dp(2),dp(8));
            LinearLayout.LayoutParams params=original==action?new LinearLayout.LayoutParams(0,-2,1):new LinearLayout.LayoutParams(dp(48),-2);
            if(buttons.getChildCount()>0)params.leftMargin=dp(6);
            buttons.addView(action,params);
        }
        space(card,buttons,12);
    }
    private void twoButtons(LinearLayout row,Button a,Button b){row.addView(a,new LinearLayout.LayoutParams(0,-2,1));LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(0,-2,1);p.leftMargin=dp(8);row.addView(b,p);}
    private Button iconButton(int icon,String label){Button b=button("",false);StoreIcon d=new StoreIcon(icon,MUTED);d.setBounds(0,0,dp(21),dp(21));b.setCompoundDrawables(d,null,null,null);b.setPadding(dp(13),0,0,0);b.setBackgroundColor(android.graphics.Color.TRANSPARENT);b.setContentDescription(label);return b;}
    private ImageView icon(int icon,int color,int size){ImageView image=new ImageView(activity);image.setImageDrawable(new StoreIcon(icon,color));image.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);image.setMinimumWidth(dp(size));image.setMinimumHeight(dp(size));return image;}
    private Button button(String label,boolean primary){Button b=new Button(activity);b.setText(label);b.setAllCaps(false);b.setTextSize(14);b.setTypeface(null,Typeface.BOLD);b.setMinWidth(0);b.setMinimumWidth(0);b.setMinHeight(dp(48));b.setMinimumHeight(dp(48));b.setPadding(dp(12),dp(8),dp(12),dp(8));b.setStateListAnimator(null);b.setElevation(0);b.setTextColor(new ColorStateList(new int[][]{new int[]{-android.R.attr.state_enabled},new int[]{}},new int[]{MUTED,primary?BG:INK}));android.graphics.drawable.StateListDrawable bg=new android.graphics.drawable.StateListDrawable();bg.addState(new int[]{-android.R.attr.state_enabled},shape(FIELD,8));bg.addState(new int[]{},interactive(primary?ACCENT:FIELD,8));b.setBackground(bg);b.setBackgroundTintList(null);return b;}
    private TextView text(String value,int size,int color){TextView t=new TextView(activity);t.setText(value);t.setTextColor(color);t.setTextSize(size);return t;}
    private LinearLayout column(){LinearLayout v=new LinearLayout(activity);v.setOrientation(LinearLayout.VERTICAL);return v;}
    private LinearLayout row(){return new LinearLayout(activity);}
    private android.graphics.drawable.Drawable interactive(int color,int radius){android.graphics.drawable.StateListDrawable states=new android.graphics.drawable.StateListDrawable();GradientDrawable focus=shape(color,radius);focus.setStroke(dp(2),INK);states.addState(new int[]{android.R.attr.state_focused},focus);states.addState(new int[]{},shape(color,radius));return new android.graphics.drawable.RippleDrawable(ColorStateList.valueOf(0x336ce2ca),states,null);}
    private GradientDrawable shape(int color,int radius){GradientDrawable d=new GradientDrawable();d.setColor(color);d.setCornerRadius(dp(radius));return d;}
    private int dp(int value){return Math.round(value*activity.getResources().getDisplayMetrics().density);}
    private static final class AppSupport{final boolean install,remove;final String reason;AppSupport(boolean i,boolean r,String text){install=i;remove=r;reason=text;}}
}
