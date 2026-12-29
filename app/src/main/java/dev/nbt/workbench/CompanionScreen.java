package dev.nbt.workbench;

import android.app.*;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.*;
import android.view.*;
import android.widget.*;
import java.util.*;
import androidx.recyclerview.widget.DiffUtil;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.ListAdapter;
import androidx.recyclerview.widget.RecyclerView;

/** Four tabs on one screen. Navigation never opens another activity. */
public final class CompanionScreen {
    private static final int INK=0xfff1f3f5,MUTED=0xffa7b1bb,ACCENT=0xff8cd7c5,BG=0xff101417,SURFACE=0xff1a2025,FIELD=0xff252d34,LINE=0xff354049,AMBER=0xffffcf93,DANGER=0xffffa9a3;
    public interface Listener {
        default void onSetup(){}
        default void onCoreVersions(){}
        default void onStoreVersions(){}
        default void onRemoveKit(){}
        void onConnectHu();default void onSaveProxy(String host,String port,boolean enabled){}void onInstallStore();default void onReinstallStore(){}void onReviewOperation();void onStartInstalledStore();void onOpenTetherSettings();
        void onStoreAutostart(boolean enabled);void onRemoveStoreFiles();
        void onCheckBluetooth();default void onStopStore(){}default void onRestartStore(){}default void onManagePlugins(){}void onUpdateStore();
        default void onBluetoothUpgrade(boolean agent){}
        void onInstallAgent();default void onStartAgent(){}default void onRestartAgent(){}void onAgentAutostart(boolean enabled);void onRemoveAgent();void onStartSsh();
        void onPickNbtpkg();void onInstallNbtpkg();
        default void onOwnerKey(boolean export){}
        default void onAndroidChannel(boolean enabled){} default void onAndroidCheck(){} default void onAndroidInstall(){}
        default void onUnstable(boolean enabled){} default void onManageOpened(){} default void onRefreshComponents(){} default void onImportRelease(){} default void onDownloadRelease(){} default void onVersions(){} default void onStorage(){} default void onDeleteDownload(String key){}
        void onOpenLog();void onCheckStore();void onOperationStatus();
        void onCancelDownload();
        default void onChooseBluetoothHeadUnit(){}
        default void onReadHuOverview(){}
        default void onStoreVisible(){}
        default void onPluginChannel(boolean enabled){} default void onRepositories(){} default CompanionClient.Plugin pluginState(String id){return null;}
        default void onPluginAction(CompanionClient.Plugin plugin,String action){}
        void onRefreshCatalog();void onRefreshInventory();void onDownload(String id);
        void onInstall(String id);void onUpdate(String id);void onRemove(String id);
    }
    private final Activity activity;private final Listener listener;private final boolean compact;
    private final LinearLayout root,installPage,labPage,debugPage;
    private final RefreshScroll storeScroll,installScroll;
    private final ScrollView labScroll,debugScroll;
    private final TextView title,subtitle,agentState,installKitState,messageText,enetLine;
    private final ProgressBar progress;
    private final EditText search;
    private final LinearLayout store,details,searchBox;
    private final ScrollView detailScroll;
    private final Button back;
    private String detailId,expandedNotes;
    private final RecyclerView catalogRows;
    private final CatalogAdapter catalogAdapter=new CatalogAdapter();
    private final ScrollView installContent;

    private final Button cancelDownload;
    private final Button removeStoreFiles;
    private final Switch storeAutostart,agentAutostart,unstable;
    private final TextView installHint;
    private final LinearLayout notice;
    private final Button dismissNotice;
    private final Runnable hideNotice=this::clearNotice;
    private final Button installAgent,removeAgent,startSsh,startAgent,setup;
    private final TextView installedAgentState;
    private final TextView routeBadge,androidStatus,kitNotice;
    private final Switch androidChannel,pluginChannel;
    private final Button androidCheck,androidInstall;
    private final TextView sshLine,bluetoothLine,bluetoothStage,managerInstalled,agentVersion,operationState;
    private final Button kitMenu,chooseHeadUnit,addPackage;
    private final TextView removalReadiness;
    private String installedStoreVersion="";
    private boolean supportsAgentUpdate;
    private String observedAgent="",observedStore="";
    private boolean upgradeAgent,upgradeStore;
    private boolean storePresent,agentPresent,agentCurrent,agentAbsent;
    private boolean storeUnknown=true,agentUnknown=true,agentNewer,storeNewer,agentStopped,storeRunning;
    private String activeError;
    private boolean enrolled;
    private boolean reviewRequired;
    private boolean reviewOverBluetooth;
    private boolean storeAutostartKnown,agentAutostartKnown;
    private String enetLabel="ENET not connected";
    private final Button getLatest,downloadRelease;
    private final Button storeTab,installTab,labTab,debugTab,tetherSettings,connectHu,installStore,startStore,advancedToggle,checkBluetooth,pluginsButton,logButton;
    private String proxyAddress="",proxyNumber="";
    private boolean proxyEnabled;
    private boolean manualStartAllowed=true,agentRestartCapable,storeRestartCapable;
    private final TextView storeSummary,agentSummary;
    private final LinearLayout releaseSettings;
    private Dialog componentDialog;
    private String renderedNote="";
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
        LinearLayout header=column();header.setPadding(dp(16),dp(4),dp(12),dp(4));
        LinearLayout titleRow=row();titleRow.setGravity(Gravity.CENTER_VERTICAL);
        back=button("\u2190",false);back.setTextSize(22);back.setContentDescription("Back to apps");
        back.setOnClickListener(v->closeDetails());back.setVisibility(View.GONE);
        titleRow.addView(back,new LinearLayout.LayoutParams(dp(48),dp(48)));
        title=text("Store",compact?19:24,INK);title.setSingleLine(true);title.setEllipsize(TextUtils.TruncateAt.END);title.setTypeface(null,Typeface.BOLD);
        titleRow.addView(title,new LinearLayout.LayoutParams(0,-2,1));
        routeBadge=button("Connect",false);routeBadge.setTextSize(13);
        routeBadge.setSingleLine(true);routeBadge.setGravity(Gravity.CENTER);
        routeBadge.setPadding(dp(8),dp(6),dp(8),dp(6));
        routeBadge.setOnClickListener(v->{
            if(!huLinked()){showLab();return;}
            String route=enetConnected?"ENET":"Bluetooth";
            new StoreSheet(activity).setTitle("Connected via "+route)
                .setMessage(selectedName.isEmpty()?"Head unit connected":selectedName)
                .setNegativeButton("Close",null).setNeutralButton("Connection settings",(d,w)->showLab())
                .setPositiveButton("Disconnect",(d,w)->listener.onConnectHu()).show();
        });
        titleRow.addView(routeBadge,new LinearLayout.LayoutParams(-2,dp(48)));
        addPackage=iconButton(StoreIcon.IMPORT,"Import .nbtpkg");
        addPackage.setOnClickListener(v->{if(localPackageSummary.isEmpty())listener.onPickNbtpkg();else openLocalPackage();});
        space(header,titleRow,0);
        subtitle=text("",14,MUTED);space(header,subtitle,4);if(compact)subtitle.setVisibility(View.GONE);root.addView(header);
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

        store=column();store.setPadding(dp(16),0,dp(16),0);
        body.addView(store,new FrameLayout.LayoutParams(-1,-1));
        detailScroll=new ScrollView(a);detailScroll.setVisibility(View.GONE);
        details=column();details.setPadding(dp(18),dp(10),dp(18),dp(32));detailScroll.addView(details);
        body.addView(detailScroll,new FrameLayout.LayoutParams(-1,-1));
        searchBox=row();searchBox.setGravity(Gravity.CENTER_VERTICAL);searchBox.setPadding(dp(12),0,dp(8),0);searchBox.setBackground(shape(SURFACE,12));searchBox.addView(icon(StoreIcon.SEARCH,MUTED,20),new LinearLayout.LayoutParams(dp(20),dp(20)));
        search=new EditText(a);search.setSingleLine();search.setTextSize(15);search.setTextColor(INK);search.setHintTextColor(MUTED);search.setHint("Search apps");search.setBackgroundColor(android.graphics.Color.TRANSPARENT);search.setPadding(dp(12),dp(12),0,dp(12));search.setSaveEnabled(false);search.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);search.setMinimumHeight(dp(44));searchBox.addView(search,new LinearLayout.LayoutParams(0,-2,1));searchBox.addView(addPackage,new LinearLayout.LayoutParams(dp(48),dp(48)));space(store,searchBox,4);
        search.addTextChangedListener(new TextWatcher(){public void beforeTextChanged(CharSequence s,int start,int count,int after){}public void onTextChanged(CharSequence s,int start,int before,int count){query=s.toString().trim().toLowerCase(Locale.ROOT);renderRows();}public void afterTextChanged(Editable s){}});
        LinearLayout filterRow=row();String[] names={"All apps","Installed","Updates"};for(int i=0;i<names.length;i++){final int at=i;Button button=button(names[i],false);button.setTextSize(12);button.setPadding(dp(8),0,dp(8),0);button.setOnClickListener(v->selectFilter(at));
            filterRow.addView(button,new LinearLayout.LayoutParams(0,-2,1));filters.add(button);}
        space(store,filterRow,4);
        storeScroll=new RefreshScroll(a,()->!busy&&!catalogLoading,()->{
            listener.onRefreshCatalog();
            if(huLinked())listener.onRefreshInventory();
        },delta->selectFilter(Math.min(2,Math.max(0,filter+delta))));
        catalogRows=new RecyclerView(a);
        catalogRows.setLayoutManager(new LinearLayoutManager(a));
        catalogRows.setItemAnimator(null);
        catalogRows.setOverScrollMode(View.OVER_SCROLL_NEVER);
        catalogRows.setPadding(0,0,0,dp(16));
        catalogRows.setAdapter(catalogAdapter);
        storeScroll.addView(catalogRows,new FrameLayout.LayoutParams(-1,-1));
        store.addView(storeScroll,new LinearLayout.LayoutParams(-1,0,1));

        installScroll=new RefreshScroll(a,()->!busy,listener::onRefreshComponents,null);installContent=new ScrollView(a);installContent.setFillViewport(true);installContent.setOverScrollMode(View.OVER_SCROLL_NEVER);installScroll.addView(installContent);body.addView(installScroll,new FrameLayout.LayoutParams(-1,-1));installPage=column();installPage.setPadding(dp(20),0,dp(20),dp(24));installContent.addView(installPage);
        enetLine=text("ENET: not detected",14,MUTED);
        sshLine=text("SSH: not connected",14,MUTED);
        bluetoothLine=text("Bluetooth: disconnected",14,MUTED);
        setup=button("Set up Store + Bluetooth",true);
        setup.setOnClickListener(v->{if(enetConnected)listener.onSetup();else listener.onConnectHu();});
        space(installPage,setup,16);
        Button removeKit=button("Remove Core",false);
        danger(removeKit);
        removeKit.setOnClickListener(v->{if(enetConnected)listener.onRemoveAgent();else listener.onConnectHu();});
        space(installPage,removeKit,8);
        Button controls=button("Core settings",false);
        space(installPage,controls,8);
        Button chooseComponent=button("Core versions",false);
        chooseComponent.setOnClickListener(v->{if(!busy)listener.onCoreVersions();});
        space(installPage,chooseComponent,8);
        LinearLayout installation=flatSection(installPage,"NBT Store",StoreIcon.STORE);
        managerInstalled=text("Version unknown",14,MUTED);storeSummary=componentHeader(installation,false);
        installKitState=text("Store components",13,MUTED);
        getLatest=button("Download components",false);
        getLatest.setOnClickListener(v->{dismissComponent();listener.onDownloadRelease();});
        getLatest.setVisibility(View.GONE);
        installStore=button("Install / update store",true);installStore.setOnClickListener(v->requestStoreInstall());
        installHint=text("Connect to the HU to install or update the store.",13,MUTED);space(installation,installHint,8);
        startStore=button("Start",false);startStore.setOnClickListener(v->{if(storeRunning)listener.onRestartStore();else if(enetConnected)listener.onStartInstalledStore();});
        storeAutostart=autostartCheck("Store autostart",listener::onStoreAutostart);
        removeStoreFiles=button("Remove",false);danger(removeStoreFiles);removeStoreFiles.setOnClickListener(v->listener.onRemoveStoreFiles());
        componentActions(installation,startStore,installStore);
        pluginsButton=button("Manage plugins",false);
        pluginsButton.setOnClickListener(v->listener.onManagePlugins());
        removalReadiness=text("",13,MUTED);removalReadiness.setVisibility(View.GONE);space(installation,removalReadiness,8);
        labScroll=new ScrollView(a);labScroll.setFillViewport(false);body.addView(labScroll,new FrameLayout.LayoutParams(-1,-1));labPage=column();labPage.setPadding(dp(20),0,dp(20),dp(24));labScroll.addView(labPage);
        LinearLayout vehicle=row();
        vehicle.setGravity(Gravity.CENTER_VERTICAL);
        vehicle.setPadding(0,dp(16),0,dp(14));
        ImageView car=icon(StoreIcon.CAR,ACCENT,30);
        car.setPadding(dp(11),dp(11),dp(11),dp(11));car.setBackground(shape(0xff203d38,14));
        vehicle.addView(car,new LinearLayout.LayoutParams(dp(54),dp(54)));
        LinearLayout identity=column();identity.setPadding(dp(14),0,0,0);
        chooseHeadUnit=button("Select vehicle",false);
        chooseHeadUnit.setTextSize(20);chooseHeadUnit.setGravity(Gravity.START|Gravity.CENTER_VERTICAL);
        chooseHeadUnit.setSingleLine(true);chooseHeadUnit.setEllipsize(TextUtils.TruncateAt.END);
        chooseHeadUnit.setMinHeight(0);chooseHeadUnit.setMinimumHeight(0);chooseHeadUnit.setPadding(0,0,0,0);
        chooseHeadUnit.setBackground(null);
        chooseHeadUnit.setOnClickListener(v->listener.onChooseBluetoothHeadUnit());
        identity.addView(chooseHeadUnit,new LinearLayout.LayoutParams(-1,dp(34)));
        agentState=text("Disconnected",14,MUTED);identity.addView(agentState);
        vehicle.addView(identity,new LinearLayout.LayoutParams(0,-2,1));
        vehicle.addView(icon(StoreIcon.CHEVRON,MUTED,20),new LinearLayout.LayoutParams(dp(24),dp(24)));
        vehicle.setBackground(interactive(BG,10));
        vehicle.setOnClickListener(v->{if(chooseHeadUnit.isEnabled())chooseHeadUnit.performClick();});
        labPage.addView(vehicle);
        connectHu=button("Connect",true);connectHu.setOnClickListener(v->listener.onConnectHu());
        space(labPage,connectHu,8);
        bluetoothStage=text("",14,MUTED);space(labPage,bluetoothStage,12);
        checkBluetooth=button("Check Bluetooth connection",false);
        checkBluetooth.setOnClickListener(v->listener.onCheckBluetooth());space(labPage,checkBluetooth,8);
        LinearLayout status=flatSection(labPage,"Connection details",StoreIcon.CABLE);
        space(status,bluetoothLine,12);space(status,enetLine,10);space(status,sshLine,10);
        startSsh=button("Start SSH",false);startSsh.setOnClickListener(v->listener.onStartSsh());
        space(status,startSsh,12);
        tetherSettings=button("Ethernet settings",false);
        tetherSettings.setOnClickListener(v->listener.onOpenTetherSettings());space(status,tetherSettings,10);
        animateChanges(status);

        LinearLayout installedService=flatSection(installPage,"Bluetooth agent",StoreIcon.BLUETOOTH);
        agentVersion=text("Version unknown",14,MUTED);agentSummary=componentHeader(installedService,true);
        installedAgentState=text("",13,MUTED);
        installAgent=button("Install",true);
        installAgent.setOnClickListener(v->{
            if(upgradeAgent){listener.onBluetoothUpgrade(true);return;}
            if(NativeRelease.current()==null){listener.onInstallAgent();return;}
            if(agentUnknown){listener.onReadHuOverview();return;}
            if(agentNewer)return;
            listener.onInstallAgent();
        });
        agentAutostart=autostartCheck("Agent autostart",listener::onAgentAutostart);
        removeAgent=button("Remove",false);danger(removeAgent);removeAgent.setOnClickListener(v->listener.onRemoveAgent());
        startAgent=button("Start",false);
        startAgent.setOnClickListener(v->{
            if(enetConnected && agentPid>0 && enrolled)listener.onRestartAgent();
            else if(enetConnected)listener.onStartAgent();
        });
        componentActions(installedService,startAgent,installAgent);
        installation.setVisibility(View.GONE);
        installedService.setVisibility(View.GONE);
        controls.setOnClickListener(v->openComponent(true));
        animateChanges(installation);animateChanges(installedService);

        debugScroll=new ScrollView(a);
        // Fast direction changes on this short page should never fight edge stretch.
        debugScroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        debugScroll.setVerticalScrollBarEnabled(false);
        body.addView(debugScroll,new FrameLayout.LayoutParams(-1,-1));
        debugPage=column();
        debugPage.setPadding(dp(20),0,dp(20),dp(24));
        debugScroll.addView(debugPage);
        LinearLayout sources=flatSection(debugPage,"Plugins",StoreIcon.STORE);
        pluginChannel=autostartCheck("Include unstable releases",listener::onPluginChannel);
        space(sources,pluginChannel,8);
        Button repositories=button("Repositories",false);
        repositories.setOnClickListener(v->listener.onRepositories());
        space(sources,repositories,8);
        LinearLayout phone=flatSection(debugPage,"NBT Store for Android",StoreIcon.DOWNLOAD);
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
        Button releasesButton=button("Store and agent releases",false);
        releasesButton.setOnClickListener(v->openComponent(null));
        space(installPage,releasesButton,20);
        releaseSettings=column();
        LinearLayout updates=releaseSettings;
        LinearLayout kit=row();kit.setGravity(Gravity.CENTER_VERTICAL);
        kit.addView(installKitState,new LinearLayout.LayoutParams(0,-2,1));
        kitMenu=button("\u22ee",false);kitMenu.setTextSize(21);kitMenu.setContentDescription("Manage downloads");
        kitMenu.setBackground(interactive(BG,10));
        kit.addView(kitMenu,new LinearLayout.LayoutParams(dp(48),dp(48)));
        updates.addView(kit);
        unstable=autostartCheck("Include unstable releases",listener::onUnstable);
        unstable.setText("Include unstable releases");
        space(installPage,unstable,4);
        kitNotice=text("",13,MUTED);kitNotice.setVisibility(View.GONE);space(installPage,kitNotice,4);
        space(installPage,getLatest,6);
        downloadRelease=button("Choose version",false);
        downloadRelease.setOnClickListener(v->{dismissComponent();listener.onVersions();});
        space(updates,downloadRelease,6);
        kitMenu.setOnClickListener(v->{
            PopupMenu popup=new PopupMenu(activity,v);
            popup.getMenu().add("Refresh").setOnMenuItemClickListener(item->{listener.onRefreshComponents();return true;});
            if(enetConnected){
                popup.getMenu().add("Check installed store").setOnMenuItemClickListener(item->{listener.onCheckStore();return true;});
                popup.getMenu().add("Last operation status").setOnMenuItemClickListener(item->{listener.onOperationStatus();return true;});
            }
            popup.show();
        });
        animateChanges(updates);
        LinearLayout storage=flatSection(debugPage,"Storage",StoreIcon.DOWNLOAD);
        Button files=button("Manage downloads",false);
        files.setOnClickListener(v->listener.onStorage());space(storage,files,8);
        LinearLayout diagnostics=flatSection(debugPage,"Diagnostics",StoreIcon.LOG);
        logButton=button("Session log",false);logButton.setOnClickListener(v->listener.onOpenLog());space(diagnostics,logButton,16);



        LinearLayout keys=flatSection(debugPage,"Owner key",StoreIcon.SETTINGS);
        note(keys,"Connect over Bluetooth. Export a password-protected backup, then import it on another phone. Both phones keep owner access.");
        exportKey=button("Export key",false);importKey=button("Import key",false);
        exportKey.setOnClickListener(v->listener.onOwnerKey(true));
        importKey.setOnClickListener(v->listener.onOwnerKey(false));
        LinearLayout keyActions=row();twoButtons(keyActions,exportKey,importKey);space(keys,keyActions,12);
        LinearLayout lastAction=column();space(installPage,lastAction,0);lastAction.setVisibility(View.GONE);
        operationState=text("No store action recorded.",13,MUTED);space(lastAction,operationState,8);
        LinearLayout network=flatSection(debugPage,"Network",StoreIcon.CABLE);
        advancedToggle=button("Proxy settings",false);
        space(network,advancedToggle,10);
        advancedToggle.setOnClickListener(v->proxySettings());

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
    boolean needsInventory(){return tab==0 && (filter!=0 || detailId!=null);}
    public void setDownloadCancelable(boolean cancelable){cancelDownload.setVisibility(cancelable?View.VISIBLE:View.GONE);}
    public void setProxy(String host,String port,boolean enabled){
        proxyAddress=host;proxyNumber=port;proxyEnabled=enabled;
        advancedToggle.setText(enabled?"Proxy settings  \u00b7  On":"Proxy settings");
    }
    public String proxyHost(){return proxyEnabled?proxyAddress:"";}
    public String proxyPort(){return proxyEnabled?proxyNumber:"";}
    private void proxySettings(){
        LinearLayout box=column();box.setBackgroundColor(BG);box.setPadding(dp(20),dp(12),dp(20),dp(18));
        Switch enabled=new Switch(activity);enabled.setText("Use HTTP proxy");enabled.setTextColor(INK);
        enabled.setChecked(proxyEnabled);enabled.setMinHeight(dp(48));box.addView(enabled);
        EditText host=field(box,"Server","Host or IP address");
        EditText port=field(box,"Port","8080");
        host.setSingleLine();port.setSingleLine();port.setInputType(InputType.TYPE_CLASS_NUMBER);
        host.setText(proxyAddress);port.setText(proxyNumber.isEmpty()?"8080":proxyNumber);
        note(box,"Applies to internet requests. Bluetooth and ENET always connect directly to the car.");
        ScrollView scroll=new ScrollView(activity);scroll.addView(box);
        AlertDialog dialog=new StoreSheet(activity).setTitle("Proxy settings").setView(scroll)
                .setPositiveButton("Save",null).setNegativeButton("Cancel",null).show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
            String address=host.getText().toString().trim(),number=port.getText().toString().trim();
            if(enabled.isChecked()){
                try{InternetProxy.validate(address,number);}
                catch(IllegalArgumentException ex){host.setError(ex.getMessage());return;}
            }
            listener.onSaveProxy(address,number,enabled.isChecked());dialog.dismiss();
        });
    }
    public void setManualStartAllowed(boolean allowed){manualStartAllowed=allowed;updateEnabled();}
    void setInstalledStoreVersion(String version){installedStoreVersion=version;updateEnabled();}
    public void setOperationReviewRequired(boolean required,boolean bluetooth){
        reviewRequired=required;
        reviewOverBluetooth=bluetooth;
        updateEnabled();
    }
    public android.os.Bundle saveNavigation(){
        android.os.Bundle b=new android.os.Bundle();
        b.putString("details",detailId);
        if(detailId!=null)b.putString("selectedVersion",chosen.get(detailId));

        b.putInt("tab",tab);b.putInt("filter",filter);b.putString("search",search.getText().toString());
        b.putParcelable("catalogPosition",catalogRows.getLayoutManager().onSaveInstanceState());b.putInt("installScroll",installContent.getScrollY());b.putInt("labScroll",labScroll.getScrollY());b.putInt("debugScroll",debugScroll.getScrollY());
        return b;
    }
    public void restoreNavigation(android.os.Bundle b){
        if(b==null)return;
        filter=Math.max(0,Math.min(2,b.getInt("filter")));
        search.setText(b.getString("search",""));
        detailId=b.getString("details");

        if(detailId!=null)chosen.put(detailId,b.getString("selectedVersion"));
        int restored=b.getInt("tab");
        if(restored==1 && b.containsKey("advanced") && !b.containsKey("installScroll")) restored=2;
        select(Math.max(0,Math.min(3,restored)));
        renderRows();
        catalogRows.getLayoutManager().onRestoreInstanceState(b.getParcelable("catalogPosition"));
        installScroll.post(()->installContent.scrollTo(0,b.getInt("installScroll",b.getInt("settingsScroll"))));
        labScroll.post(()->labScroll.scrollTo(0,b.getInt("labScroll",b.getInt("settingsScroll"))));
        debugScroll.post(()->debugScroll.scrollTo(0,b.getInt("debugScroll")));
    }
    public void showSettings(){showDebug();}
    public void showLab(){select(2);}
    public void showInstall(){select(1);}
    public void showDebug(){select(3);}
    public void showCatalogScreen(){select(0);}
    private void select(int at){
        boolean openingStore=at==0 && tab!=0;
        tab=at;updateConnectionCard();
        if(huLinked() && (openingStore || at==0 && detailId!=null))listener.onStoreVisible();
        boolean detail=at==0&&detailId!=null;
        store.setVisibility(at==0&&!detail?View.VISIBLE:View.GONE);
        detailScroll.setVisibility(detail?View.VISIBLE:View.GONE);
        back.setVisibility(detail?View.VISIBLE:View.GONE);
        subtitle.setVisibility(View.GONE);
        installScroll.setVisibility(at==1?View.VISIBLE:View.GONE);
        labScroll.setVisibility(at==2?View.VISIBLE:View.GONE);
        debugScroll.setVisibility(at==3?View.VISIBLE:View.GONE);
        addPackage.setVisibility(at==0&&!detail?View.VISIBLE:View.GONE);
        title.setText(detail?"Store":at==0?"Store":at==1?"Manage HU":at==2?"Connect":"Tools");
        subtitle.setText(at==0?"Apps for your iDrive":at==1?"Versions, updates and autostart":at==2?"ENET, SSH and Bluetooth":"Logs and checks");
        tabAppearance(storeTab,at==0,StoreIcon.STORE);
        tabAppearance(installTab,at==1,StoreIcon.DOWNLOAD);
        tabAppearance(labTab,at==2,StoreIcon.BLUETOOTH);
        tabAppearance(debugTab,at==3,StoreIcon.LOG);
        android.view.inputmethod.InputMethodManager keyboard=(android.view.inputmethod.InputMethodManager)activity.getSystemService(Activity.INPUT_METHOD_SERVICE);
        keyboard.hideSoftInputFromWindow(root.getWindowToken(),0);
    }
    public boolean handleBack(){if(tab!=0){showCatalogScreen();return true;}if(detailId!=null){closeDetails();return true;}return false;}
    public void setHeadUnit(String name){
        selectedName=name==null?"":name.trim();
        chooseHeadUnit.setText(selectedName.isEmpty()?"Select vehicle":selectedName);
        chooseHeadUnit.setContentDescription(selectedName.isEmpty()?"Select paired vehicle":selectedName+", change paired vehicle");
    }
    public void androidUpdate(String version,boolean previews,String note,AndroidRelease release){
        bindSwitch(androidChannel,previews);
        androidStatus.setText("Installed "+version+(note.isEmpty()?"":"\n"+note));
        androidInstall.setVisibility(release==null?View.GONE:View.VISIBLE);
        if(release!=null)androidInstall.setText("Update to "+release.version);
        androidChannel.setEnabled(!busy);
        androidCheck.setEnabled(!busy);
        androidInstall.setEnabled(!busy);
    }

    void setPluginChannel(List<CatalogSource> sources){
        boolean all=CatalogSource.allUnstable(sources);
        boolean mixed=!all && sources.stream().anyMatch(s->s.unstable);
        pluginChannel.setText(mixed?"Unstable releases \u00b7 Some repositories":"Include unstable releases");
        pluginChannel.setEnabled(!sources.isEmpty());
        bindSwitch(pluginChannel,all);
    }

    public void setUnstable(boolean enabled){bindSwitch(unstable,enabled);}
    public void setKitNotice(String message){
        kitNotice.setText(message);
        kitNotice.setVisibility(message.isEmpty()?View.GONE:View.VISIBLE);
        if(!message.isEmpty()){
            getLatest.setVisibility(View.GONE);
        }
    }
    public void setLatest(NativeRelease latest,boolean standardKit){
        NativeRelease current=NativeRelease.current();
        boolean switchBack=current!=null && current.preview && !unstable.isChecked();
        boolean available=latest!=null && (latest.newerThan(current) || switchBack && !latest.preview && !latest.version.equals(current.version));
        getLatest.setVisibility(available&&kitNotice.getVisibility()!=View.VISIBLE?View.VISIBLE:View.GONE);
        if(!huLinked() && latest!=null){
            managerInstalled.setText("Available "+latest.store);
            agentVersion.setText("Available "+latest.agent);
        }
        if(available)getLatest.setText("Download "+(latest.preview?"pre-release ":"release ")+latest.version);
        boolean remote=standardKit && connected && !enetConnected && !reviewRequired &&
                latest!=null && latest.newerThan(current) && (!latest.preview || unstable.isChecked());
        // Keep a selected offline upgrade usable. Offer a newer channel release if the
        // saved kit matches the HU, is older than it, or has not been downloaded yet.
        upgradeAgent=remote && !storeOnly && enrolled && (current==null || agentCurrent || agentNewer) &&
                HuOverview.compare(observedAgent,latest.agent)==HuOverview.Version.OLDER &&
                HuOverview.compare(observedAgent,"0.2.18-dev")!=HuOverview.Version.OLDER;
        upgradeStore=remote && (current==null || !installedStoreVersion.isEmpty() || storeNewer) &&
                HuOverview.compare(observedStore,latest.store)==HuOverview.Version.OLDER;
        if(upgradeStore)storeSummary.setText(observedStore+" \u2192 "+latest.store);
        if(upgradeAgent)agentSummary.setText(observedAgent+" \u2192 "+latest.agent);
        updateEnabled();
    }
    public void setStoreKit(String summary){installKitState.setText(summary);}
    public void setLinkDetails(String ethernet,String ssh,String bluetooth){
        if(!ethernet.contentEquals(enetLine.getText()))enetLine.setText(ethernet);
        if(!ssh.contentEquals(sshLine.getText()))sshLine.setText(ssh);
        if(!bluetooth.contentEquals(bluetoothLine.getText()))bluetoothLine.setText(bluetooth);
    }
    public void setBluetoothProgress(String text){
        String hint=selectedName.isEmpty()&&!listening?"Pair your phone in iDrive, then select your vehicle.":text;
        if(!hint.contentEquals(bluetoothStage.getText()))bluetoothStage.setText(hint);
        bluetoothStage.setVisibility(huLinked()||connectingEnet||ethernet||hint.isEmpty()?View.GONE:View.VISIBLE);
    }
    public void setBluetoothAction(String action){
        String label=connected?"Check Bluetooth connection":"Connect via Bluetooth";
        if(!label.contentEquals(checkBluetooth.getText()))checkBluetooth.setText(label);
    }
    public void setRemovalReadiness(String readiness){
        removalReadiness.setText(readiness);removalReadiness.setVisibility(readiness.isEmpty()?View.GONE:View.VISIBLE);
    }
    public void setHuOverview(String installed,String bundledStore,String bundledAgent,HuOverview info,
                              boolean observed,boolean stopped,boolean running){
        agentPid=info.agentPid();agentStopped=stopped;
        observedAgent=observed?info.agentVersion():"";
        observedStore=observed?installed:"";

        storeRunning=running;
        HuOverview.Version agentSupport=HuOverview.compare(info.agentVersion(),"0.2.33-dev");
        agentRestartCapable=agentSupport==HuOverview.Version.CURRENT||agentSupport==HuOverview.Version.NEWER;
        HuOverview.Version storeSupport=HuOverview.compare(installed,"0.1.20-dev");
        storeRestartCapable=storeSupport==HuOverview.Version.CURRENT||storeSupport==HuOverview.Version.NEWER;
        storeUnknown=installedStoreVersion.isEmpty() && (!observed || info.storeKit().isEmpty() && !info.storeAbsent());
        storeNewer=HuOverview.compare(installed,bundledStore)==HuOverview.Version.NEWER;
        HuOverview.Version agent=HuOverview.compare(info.agentVersion(),bundledAgent);
        agentUnknown=agent==HuOverview.Version.UNKNOWN && !(bundledAgent.isEmpty() && observed);
        agentNewer=agent==HuOverview.Version.NEWER;
        storePresent=!info.storeKit().isEmpty();
        if(catalogRows!=null)renderRows();
        agentAbsent=info.agentVersion().equals("Absent");
        agentPresent=!info.agentVersion().isEmpty() && !agentAbsent && !info.agentVersion().equals("Unreported");
        agentCurrent=agent==HuOverview.Version.CURRENT;
        supportsAgentUpdate=agent==HuOverview.Version.OLDER &&
                HuOverview.compare(info.agentVersion(),"0.2.18-dev")!=HuOverview.Version.OLDER;
        storeSummary.setText(!huLinked()?"Connect to check status":!observed?"Status unknown":info.storeAbsent()?"Not installed":running?"Running":info.managerState().equals("inactive")?"Stopped":"Status unknown");
        agentSummary.setText(!huLinked()?"Connect to check status":!observed?"Status unknown":agentAbsent?"Not installed":agentPid>0||connected&&!enetConnected?"Running":agentPid==0||agentStopped?"Stopped":"Status unknown");
        String version=!installedStoreVersion.isEmpty()?installedStoreVersion:storePresent?installed:info.storeAbsent()?"Not installed":"Version unknown";
        managerInstalled.setText(!huLinked()?(bundledStore.isEmpty()||bundledStore.equals("Unverified")?"Connect to check status":"Available "+bundledStore):version+(running?" \u00b7 Running":info.managerState().equals("inactive")?" \u00b7 Inactive":storeNewer?" \u00b7 Newer than download":""));
        agentVersion.setText(!huLinked()?(bundledAgent.isEmpty()?"Connect to check status":"Available "+bundledAgent):(agentPresent?info.agentVersion():agentAbsent?"Not installed":"Version unknown")+(bundledAgent.isEmpty()?"":" \u00b7 Available "+bundledAgent));
        String ssh=info.omapSsh().equals("unknown")?"":" \u00b7 OMAP SSH "+info.omapSsh();
        installedAgentState.setVisibility(huLinked()&&agentPresent?View.VISIBLE:View.GONE);
        installedAgentState.setText(agentPid>0?"Running \u00b7 PID "+agentPid+ssh:agentPid==0?"Stopped"+ssh:connected?"Running \u00b7 Connected":agentStopped?"Stopped":agentNewer?"Newer than download":agentCurrent && enrolled?"Paired with this phone":bundledAgent.isEmpty()?"Download components below":"Available offline");
        updateEnabled();
    }
    public void setAutostartState(HuOverview store,HuOverview agent){
        boolean storeOn=store.storeAutostart().equals("on"),agentOn=agent.agentAutostart().equals("on");
        storeAutostartKnown=storeOn||store.storeAutostart().equals("off");
        boolean agentAbsent=agent.agentVersion().equals("Absent");
        agentAutostartKnown=!agentAbsent&&(agentOn||agent.agentAutostart().equals("off"));
        bindSwitch(storeAutostart,storeOn);
        bindSwitch(agentAutostart,agentOn&&agentAutostartKnown);
        storeAutostart.setText("Autostart");
        agentAutostart.setText("Autostart");
        updateEnabled();
    }
    private static void bindSwitch(Switch toggle,boolean value){
        toggle.setTag(Boolean.TRUE);
        toggle.setChecked(value);
        toggle.setTag(null);
    }
    private Switch autostartCheck(String label,java.util.function.Consumer<Boolean> action){
        Switch check=new Switch(activity);
        check.setText(label+" \u00b7 Unverified");
        check.setTextSize(14);
        check.setMinHeight(dp(48));
        check.setTextColor(new ColorStateList(new int[][]{new int[]{-android.R.attr.state_enabled},new int[]{}},new int[]{MUTED,INK}));
        check.setThumbTintList(new ColorStateList(new int[][]{new int[]{android.R.attr.state_checked},new int[]{}},new int[]{ACCENT,MUTED}));
        check.setTrackTintList(new ColorStateList(new int[][]{new int[]{android.R.attr.state_checked},new int[]{}},new int[]{0xff336e62,LINE}));
        check.setSwitchPadding(dp(10));
        check.setShowText(false);
        check.setOnCheckedChangeListener((v,requested)->{
            if(Boolean.TRUE.equals(check.getTag()))return;
            bindSwitch(check,!requested);
            if(check==agentAutostart || check==storeAutostart)dismissComponent();
            action.accept(requested);
        });
        return check;
    }
    public void setStoreOperation(String label){
        ((View)operationState.getParent()).setVisibility(label.isEmpty()?View.GONE:View.VISIBLE);
        operationState.setText(label);
    }
    public void setNbtpkg(String summary,boolean supported){
        localPackageSummary=summary==null?"":summary;localPackageSupported=supported;
    }
    AlertDialog openLocalPackage(){
        if(busy||tab!=0)return null;
        AlertDialog.Builder dialog=new StoreSheet(activity).setTitle("Install a .nbtpkg").setNegativeButton("Close",null);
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
    public void setCatalogLoading(){if(catalogLoading&&catalogError.isEmpty())return;catalogLoading=true;catalogError="";renderRows();updateEnabled();}
    public void showCatalogError(String message){catalogLoading=false;catalogError=message;renderRows();updateEnabled();}
    public void showCatalog(List<CatalogRelease> available,Map<String,String> versions){showCatalog(available,versions,false);}
    public void showCatalog(List<CatalogRelease> available,Map<String,String> versions,boolean live){
        List<CatalogRelease> next=available==null?Collections.emptyList():available;
        boolean changed=!catalogLoaded||catalogLoading||!catalogError.isEmpty()||!renderedNote.equals(catalogNote)||!releases.equals(next);
        if(changed)releases=new ArrayList<>(next);
        catalogLoading=false;catalogLoaded=true;catalogError="";
        bindInventory(versions,live,changed);
    }
    void refreshPluginDetails(){
        if(detailId!=null)renderDetails();
    }
    public void showInventory(Map<String,String> versions,boolean live){bindInventory(versions,live,false);}
    private void bindInventory(Map<String,String> versions,boolean live,boolean changed){
        boolean valid=versions!=null && live && (enetConnected || connected&&!stale);
        Map<String,String> next=versions==null?Collections.emptyMap():versions;
        if(!changed && snapshot==valid && installed.equals(next))return;
        installed.clear();installed.putAll(next);snapshot=valid;
        updateConnectionCard();renderRows();updateEnabled();
    }
    public void setConnection(String status,boolean connected,boolean stale){
        boolean changed=this.connected!=connected||this.stale!=stale;
        this.connected=connected;this.stale=stale;if(!enetConnected && (!connected||stale))snapshot=false;
        updateConnectionCard();updateEnabled();if(changed)renderRows();
    }
    public void setAgentState(boolean valid,String expiry){agentValid=valid;updateEnabled();}
    public void setInstalledAgent(boolean remembered,CompanionClient.AgentState state){
        // An ENET probe can describe a different connection. Bluetooth uses its live lease.
        enrolled=connected&&!enetConnected?remembered:state!=null?state.installed():remembered;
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
        boolean install=message!=null && message.startsWith("Installing \u00b7 ");
        String prefix=install?"Installing \u00b7 ":"Transfer \u00b7 ";
        int end=message==null?-1:message.indexOf('%');
        boolean determinate=value && end>prefix.length() && message.startsWith(prefix)
                && message.substring(prefix.length(),end).matches("[0-9]{1,3}");
        progress.setIndeterminate(!determinate);
        if(determinate){
            progress.setProgress(Math.min(100,Integer.parseInt(message.substring(prefix.length(),end))));
            if(install)message=message.substring(prefix.length());
        }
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
    public void setAppSupport(String id,boolean install,boolean remove,String reason){if(id==null)return;
        AppSupport previous=support.put(id,new AppSupport(install,remove,reason));
        if(previous==null||previous.install!=install||previous.remove!=remove||!Objects.equals(previous.reason,reason))renderRows();}
    private boolean huLinked(){return connected||enetConnected;}
    private boolean matches(CatalogRelease r){if(!query.isEmpty()&&!r.name.toLowerCase(Locale.ROOT).contains(query)&&!r.id.contains(query))return false;String id=r.huId;return filter==0 || snapshot && installed.containsKey(id) && (filter==1 || updateAvailable(installed.get(id),r.version));}
    private static boolean updateAvailable(String current,String latest){try{return current!=null && current.matches("[0-9]{1,3}\\.[0-9]{1,3}\\.[0-9]{1,3}") && CatalogRelease.compareVersions(latest,current)>0;}catch(RuntimeException error){return false;}}
    private void renderRows(){
        if(catalogRows==null)return;
        renderedNote=catalogNote;
        List<CatalogRow> rows=new ArrayList<>();
        collectRows(rows);
        catalogAdapter.submitList(rows);
    }
    private int paintedFilter=-1;
    private void collectRows(List<CatalogRow> rows){
        if(detailId!=null)renderDetails();
        NativeRelease selected=NativeRelease.current();
        boolean storeUpdate=storePresent && selected!=null && HuOverview.compare(observedStore,selected.store)==HuOverview.Version.OLDER;
        int updates=storeUpdate?1:0;
        Set<String> seen=new HashSet<>();
        if(snapshot)for(CatalogRelease r:releases)if(seen.add(r.id)&&updateAvailable(installed.get(r.huId),r.version))updates++;
        String caption=updates>0?"Updates "+updates:"Updates";
        if(!caption.contentEquals(filters.get(2).getText()))filters.get(2).setText(caption);
        for(int i=0;i<filters.size();i++){
            Button item=filters.get(i);
            if(paintedFilter==filter)break;
            item.setBackground(interactive(i==filter?0xff203d38:BG,8));
            item.setTextColor(i==filter?ACCENT:MUTED);item.setSelected(i==filter);
        }
        paintedFilter=filter;
        boolean showStore=(filter==0 || filter==1&&storePresent || filter==2&&storeUpdate)
                && "idrive store nbt-store-hmi".contains(query);
        if(showStore)rows.add(new CatalogRow("system:store",null,"iDrive Store",
                storePresent?observedStore:selected==null?"Offline":selected.store,
                storeUpdate?"Update":storePresent?"Manage":"Install",!busy));
        if(filter!=0&&!snapshot){if(huLinked())empty(rows,"Installed list unavailable","Refresh to read the installed apps from the head unit.","Refresh installed apps");else empty(rows,"Head unit is not connected","Connect over Bluetooth or ENET to see installed apps.","Open Bluetooth");return;}
        if(!catalogError.isEmpty())rows.add(new CatalogRow("error",null,"",catalogError,null,false));
        if(filter!=1 && catalogLoading && releases.isEmpty())return;
        if(filter==0&&query.isEmpty()&&releases.isEmpty()&&!catalogNote.isEmpty()){
            empty(rows,"Catalog unavailable",catalogNote,"Refresh");return;
        }
        if(!catalogNote.isEmpty())rows.add(new CatalogRow("note",null,"",catalogNote,null,false));
        int shown=showStore?1:0;
        Set<String> catalogIds=new HashSet<>();
        Map<String,CatalogRelease> cards=new LinkedHashMap<>();
        for(CatalogRelease release:releases){
            catalogIds.add(release.huId);
            if(!cards.containsKey(release.id))cards.put(release.id,release);
        }
        for(CatalogRelease release:cards.values())if(matches(release)){String current=snapshot?installed.get(release.huId):null;
            AppSupport access=support.get(release.id);
            String action=access!=null&&!access.install?"Info":current==null?"Install":
                    updateAvailable(current,release.version)?"Update":"Manage";
            rows.add(new CatalogRow("app:"+release.id,release,release.name,current,action,
                    !busy&&(!catalogLoading||action.equals("Info")||action.equals("Manage"))));shown++;}

        if(filter==1&&snapshot)for(Map.Entry<String,String> row:installed.entrySet()){
            String id=row.getKey(),label=id.equals("NbtAad")?"Android Auto":id;
            if(catalogIds.contains(id)||!label.toLowerCase(Locale.ROOT).contains(query))continue;
            rows.add(new CatalogRow("local:"+id,null,label,row.getValue(),"Manage",!busy));
            shown++;
        }
        if(shown==0 && filter!=1 && catalogLoading)return;
        if(shown==0){String heading=!query.isEmpty()?"No matching apps":filter==1?"No installed apps":filter==2?(!catalogError.isEmpty()?"Update availability unknown":"No confirmed updates"):!catalogError.isEmpty()?"Catalog unavailable":!catalogNote.isEmpty()?"No compatible catalog entries":catalogLoaded?"No apps published yet":"Catalog unavailable";String help=filter==2?"Only known installed versions can be compared with the catalog.":filter==1?"Apps reported by your head unit will appear here.":!query.isEmpty()?"Try another name or choose a different filter.":"Published apps will appear here.";if(filter==0&&query.isEmpty()&&!catalogNote.isEmpty())help=catalogNote;empty(rows,heading,help,filter==0&&query.isEmpty()?"Refresh":null);}
    }
    private final android.util.LruCache<String,android.graphics.Bitmap> icons=new android.util.LruCache<>(12);
    private void applyCatalogIcon(ImageView image,CatalogRelease release){
        if(release.icon.isEmpty())return;
        android.graphics.Bitmap cached=icons.get(release.icon);
        if(cached!=null){image.setImageBitmap(cached);return;}
        try{
            byte[] data=android.util.Base64.decode(release.icon,android.util.Base64.DEFAULT);
            android.graphics.BitmapFactory.Options bounds=new android.graphics.BitmapFactory.Options();
            bounds.inJustDecodeBounds=true;
            android.graphics.BitmapFactory.decodeByteArray(data,0,data.length,bounds);
            if("image/png".equals(bounds.outMimeType) && bounds.outWidth>0 && bounds.outWidth<=256 &&
                    bounds.outHeight>0 && bounds.outHeight<=256){
                android.graphics.Bitmap icon=android.graphics.BitmapFactory.decodeByteArray(data,0,data.length);
                if(icon!=null){icons.put(release.icon,icon);image.setImageBitmap(icon);}
            }
        }catch(IllegalArgumentException ignored){ /* Keep the default icon. */ }
    }
    private void selectFilter(int at){
        filter=at;catalogRows.stopScroll();catalogRows.scrollToPosition(0);searchBox.setVisibility(View.VISIBLE);renderRows();
        if(needsInventory()&&huLinked()&&!snapshot&&!busy)listener.onRefreshInventory();
    }

    void finishRefresh(boolean manage,boolean success){
        (manage?installScroll:storeScroll).finish(success);
    }

    private View appIcon(CatalogRelease r,int size){
        if(!r.icon.isEmpty() || r.id.equals(CatalogRelease.AA_ID)){
            ImageView image=icon(r.id.equals(CatalogRelease.AA_ID)?StoreIcon.CAR:StoreIcon.STORE,ACCENT,24);
            applyCatalogIcon(image,r);
            int pad=dp(size/5);image.setPadding(pad,pad,pad,pad);image.setBackground(shape(0xff203d38,12));
            return image;
        }
        String initials="";
        for(String word:r.name.split("\\s+"))if(!word.isEmpty()&&initials.length()<2)initials+=word.substring(0,word.offsetByCodePoints(0,1));
        TextView badge=text(initials.toUpperCase(Locale.ROOT),size/3,INK);
        badge.setGravity(Gravity.CENTER);badge.setTypeface(null,Typeface.BOLD);
        int[] colors={0xff354362,0xff4a395c,0xff25505a,0xff5b4431};
        badge.setBackground(shape(colors[Math.floorMod(r.id.hashCode(),colors.length)],12));
        return badge;
    }

    private record CatalogRow(String key,CatalogRelease release,String name,String value,String action,boolean enabled){}
    private final class CatalogAdapter extends ListAdapter<CatalogRow,RecyclerView.ViewHolder>{
        CatalogAdapter(){
            super(new DiffUtil.ItemCallback<CatalogRow>(){
                public boolean areItemsTheSame(CatalogRow a,CatalogRow b){return a.key.equals(b.key);}
                public boolean areContentsTheSame(CatalogRow a,CatalogRow b){
                    if(a.equals(b))return true;
                    CatalogRelease x=a.release,y=b.release;
                    // A catalog refresh creates fresh release instances even for unchanged assets.
                    return x!=null && y!=null && a.enabled==b.enabled && a.name.equals(b.name)
                            && Objects.equals(a.value,b.value) && a.action.equals(b.action)
                            && x.key().equals(y.key()) && x.huId.equals(y.huId)
                            && x.prerelease==y.prerelease && x.icon.equals(y.icon)
                            && x.downloadUrl.equals(y.downloadUrl) && x.assetSize==y.assetSize
                            && x.tag.equals(y.tag) && x.sourceName.equals(y.sourceName);
                }
            });
            setStateRestorationPolicy(StateRestorationPolicy.PREVENT_WHEN_EMPTY);
        }
        @Override public int getItemViewType(int index){
            CatalogRow item=getItem(index);
            return item.release!=null || item.key.equals("system:store") || item.key.startsWith("local:")?1:0;
        }
        @Override public RecyclerView.ViewHolder onCreateViewHolder(ViewGroup parent,int type){
            LinearLayout container=column();
            container.setLayoutParams(new RecyclerView.LayoutParams(-1,-2));
            if(type==1)return new AppHolder(container);
            return new RecyclerView.ViewHolder(container){};
        }
        @Override public void onBindViewHolder(RecyclerView.ViewHolder holder,int index){
            CatalogRow item=getItem(index);
            if(holder instanceof AppHolder app){app.bind(item);return;}
            LinearLayout panel=(LinearLayout)holder.itemView;
            panel.removeAllViews();panel.setPadding(0,0,0,0);panel.setGravity(Gravity.START);
            switch(item.key){
                case "note" -> note(panel,item.value);
                case "error" -> space(panel,text(item.value,13,AMBER),8);
                default -> bindEmpty(panel,item);
            }
        }
    }

    private final class AppHolder extends RecyclerView.ViewHolder {
        final LinearLayout line=row();
        final FrameLayout badge=new FrameLayout(activity);
        final TextView name=text("",16,INK),version=text("",13,MUTED);
        final Button action=button("",false);
        CatalogRelease iconSource;
        AppHolder(LinearLayout container){
            super(container);
            line.setGravity(Gravity.CENTER_VERTICAL);line.setMinimumHeight(dp(76));
            line.setBackground(interactive(BG,8));
            line.addView(badge,new LinearLayout.LayoutParams(dp(46),dp(46)));
            LinearLayout labels=column();labels.setPadding(dp(12),dp(8),dp(6),dp(8));
            name.setTypeface(null,Typeface.BOLD);name.setMaxLines(2);
            name.setEllipsize(TextUtils.TruncateAt.END);labels.addView(name);
            space(labels,version,3);
            line.addView(labels,new LinearLayout.LayoutParams(0,-2,1));
            action.setTextSize(13);action.setBackground(interactive(0xff203d38,20));
            line.addView(action);container.addView(line);
            View divider=new View(activity);divider.setBackgroundColor(LINE);
            container.addView(divider,new LinearLayout.LayoutParams(-1,1));
        }
        void bind(CatalogRow item){
            CatalogRelease r=item.release;
            if(item.key.equals("system:store")){
                iconSource=null;badge.removeAllViews();badge.setVisibility(View.VISIBLE);
                badge.addView(icon(StoreIcon.STORE,ACCENT,32),new FrameLayout.LayoutParams(-1,-1));
                name.setText(item.name);version.setText(item.value+"  /  nbt-store-hmi");
                version.setTextColor(MUTED);action.setText(item.action);action.setEnabled(item.enabled);
                action.setTextColor(item.enabled?ACCENT:MUTED);
                action.setContentDescription(item.action+" iDrive Store");
                line.setOnClickListener(v->openComponent(false));
                action.setOnClickListener(v->{
                    if(busy)return;
                    if(item.action.equals("Manage") || !huLinked())openComponent(false);
                    else if(enetConnected)listener.onInstallStore();else listener.onUpdateStore();
                });
                return;
            }
            if(iconSource!=r){
                badge.removeAllViews();
                if(r!=null)badge.addView(appIcon(r,46),new FrameLayout.LayoutParams(-1,-1));
                iconSource=r;
            }
            badge.setVisibility(r==null?View.GONE:View.VISIBLE);
            name.setText(item.name);
            String current=item.value;
            boolean newer=r!=null&&updateAvailable(current,r.version);
            String label=current==null?r.version:newer?current+" \u2192 "+r.version:
                    "unknown".equals(current)?"Installed":current+" \u00b7 Installed";
            version.setText(label+(r!=null&&r.prerelease?" \u00b7 Beta":""));
            version.setTextColor(newer?ACCENT:MUTED);
            action.setText(item.action);action.setEnabled(item.enabled);
            action.setTextColor(item.enabled?ACCENT:MUTED);
            action.setContentDescription(item.action+" "+item.name);
            line.setOnClickListener(v->{
                if(r!=null)appDetails(r);
                else{detailId=item.key;renderDetails();select(0);detailScroll.scrollTo(0,0);}
            });
            action.setOnClickListener(v->{
                if(busy)return;
                if(r==null || item.action.equals("Info")){line.performClick();return;}
                if(item.action.equals("Manage")){
                    CompanionClient.Plugin plugin=listener.pluginState(r.huId);
                    if(plugin==null || plugin.kind()==2)appDetails(r);else listener.onPluginAction(plugin,null);
                }else if(!catalogLoading)requestInstall(r);
            });
        }
    }

    private void requestInstall(CatalogRelease r){
        if(busy||catalogLoading)return;
        AppSupport value=support.get(r.id);
        if(value!=null&&!value.install){showMessage(value.reason);return;}
        if(connected && storeOnly){
            showMessage("This phone has Store access. Import the owner key in Tools to install plugins.");
            return;
        }
        if(!connected){
            new StoreSheet(activity).setTitle("Install "+r.name+"?")
                .setMessage("Connect an owner phone over Bluetooth to install version "+r.version+".")
                .setNegativeButton("Cancel",null).setPositiveButton("Connect",(d,w)->{
                    if(connected)requestInstall(r);else showLab();
                }).show();
            return;
        }
        listener.onInstall(r.key());
    }

    private static String actionLabel(String current,String version){
        if(current==null)return "Install";
        if(current.equals("unknown"))return "Reinstall";
        int order=CatalogRelease.compareVersions(version,current);
        return order==0?"Reinstall":order<0?"Downgrade":"Update";
    }

    private void appDetails(CatalogRelease r){

        detailId=r.id;chosen.put(r.id,r.key());
        renderDetails();select(0);detailScroll.scrollTo(0,0);
    }
    private void closeDetails(){
        detailId=null;select(0);
    }
    private void chooseVersion(List<CatalogRelease> options,CatalogRelease selected){
        DownloadDialog dialog=new DownloadDialog(activity,"Select version",null,null);
        Set<String> seen=new HashSet<>();
        for(CatalogRelease r:options){
            boolean saved=downloads.containsKey(r.key());
            String detail=r.sourceName+(seen.add(r.repository)?" \u00b7 Latest":"")+
                    (r.prerelease?" \u00b7 Pre-release":"")+(snapshot&&r.version.equals(installed.get(r.huId))?" \u00b7 Installed":"")+
                    (saved?" \u00b7 Offline":"");
            dialog.row(r.version+(r.key().equals(selected.key())?" \u2713":""),detail,
                    ()->{chosen.put(selected.id,r.key());renderDetails();},saved?"Delete":"Download",
                    ()->{if(saved)listener.onDeleteDownload(r.key());else listener.onDownload(r.key());});
        }
    }

    private void renderDetails(){
        details.removeAllViews();
        List<CatalogRelease> options=new ArrayList<>();
        int index=0;
        for(CatalogRelease item:releases)if(item.id.equals(detailId)){
            if(item.key().equals(chosen.get(detailId)))index=options.size();
            options.add(item);
        }
        if(detailId.startsWith("local:")){
            String id=detailId.substring(6);
            space(details,text(id.equals("NbtAad")?"Android Auto":id,21,INK),6);
            CompanionClient.Plugin local=snapshot?listener.pluginState(id):null;
            if(local!=null){pluginControls(local);removePluginButton(local);}
            else note(details,"Plugin information unavailable. Refresh the installed list.");
            return;
        }
        if(options.isEmpty()){
            note(details,catalogLoading?"Refreshing apps...":"This app is no longer in the catalog.");return;
        }
        CatalogRelease r=options.get(index);
        String current=snapshot?installed.get(r.huId):null;
        LinearLayout heading=row();heading.setGravity(Gravity.CENTER_VERTICAL);
        heading.addView(appIcon(r,62),new LinearLayout.LayoutParams(dp(62),dp(62)));
        LinearLayout labels=column();labels.setPadding(dp(14),0,0,0);
        TextView name=text(r.name,21,INK);name.setTypeface(null,Typeface.BOLD);labels.addView(name);
        String publisher=r.sourceName.equalsIgnoreCase(r.name)?r.repository.split("/")[0]:r.sourceName;
        space(labels,text(publisher,14,ACCENT),3);
        if(current!=null)space(labels,text("unknown".equals(current)?"Installed":"Installed "+current,13,MUTED),4);
        heading.addView(labels,new LinearLayout.LayoutParams(0,-2,1));details.addView(heading);
        Button versions=button("Version   "+r.version+(r.prerelease?"  Beta":"")+"    \u25be",false);
        versions.setOnClickListener(v->chooseVersion(options,r));space(details,versions,20);
        Button install=button(actionLabel(current,r.version),true);
        install.setEnabled(!busy&&!catalogLoading);
        install.setOnClickListener(v->requestInstall(r));space(details,install,10);
        CompanionClient.Plugin plugin=snapshot?listener.pluginState(r.huId):null;
        if(plugin!=null)pluginControls(plugin);
        else if(huLinked()&&!snapshot){
            Button refresh=button("Check installed version",false);
            refresh.setEnabled(!busy);refresh.setOnClickListener(v->listener.onRefreshInventory());space(details,refresh,10);
        }
        if(!r.notes.isEmpty()){
            space(details,text("What's new",17,INK),22);
            String summary=r.notes.replaceAll("(?m)^#{1,6}\\s+","").replace("**","").replace("\u0060","")
                    .replaceAll("\\[([^]]+)\\]\\([^)]+\\)","$1").replaceAll("(?m)^- ","\u2022 ");
            TextView notes=text(summary,14,MUTED);notes.setTextIsSelectable(true);
            space(details,notes,8);
            if(summary.length()>220 || summary.split("\n").length>5){
                boolean expanded=r.key().equals(expandedNotes);
                if(!expanded){notes.setMaxLines(5);notes.setEllipsize(TextUtils.TruncateAt.END);}
                TextView more=text(expanded?"Show less":"Read more",14,ACCENT);more.setGravity(Gravity.CENTER_VERTICAL);
                more.setMinHeight(dp(44));more.setOnClickListener(v->{expandedNotes=expanded?null:r.key();renderDetails();});
                space(details,more,0);
            }
        }
        space(details,text("Information",17,INK),18);
        String size=android.text.format.Formatter.formatFileSize(activity,r.assetSize);
        space(details,text(size+(r.date.isEmpty()?"":"  \u00b7  "+r.date),14,MUTED),8);
        TextView source=text(r.repository+"  \u2197",14,ACCENT);
        source.setMinHeight(dp(44));source.setGravity(Gravity.CENTER_VERTICAL);
        source.setOnClickListener(v->{
            String url=r.downloadUrl.substring(0,r.downloadUrl.lastIndexOf('/')).replace("/releases/download/","/releases/tag/");
            try{activity.startActivity(new android.content.Intent(android.content.Intent.ACTION_VIEW,android.net.Uri.parse(url)));}
            catch(android.content.ActivityNotFoundException e){showMessage("No browser available.");}
        });
        space(details,source,0);
        boolean saved=downloads.containsKey(r.key());
        Button download=button(saved?"Delete download":"Download for offline use",false);
        download.setEnabled(!busy&&!catalogLoading);
        download.setOnClickListener(v->{if(saved)listener.onDeleteDownload(r.key());else listener.onDownload(r.key());});space(details,download,12);
        if(plugin!=null)removePluginButton(plugin);
    }

    private void pluginControls(CompanionClient.Plugin plugin){
            if(plugin.kind()==2){note(details,"Installed program. Running state is not reported by the head unit.");return;}
            LinearLayout manage=section(details,"HEAD UNIT","Manage");
            if(plugin.kind()!=3&&plugin.autostart()<2){
                Switch auto=autostartCheck("Autostart",enabled->listener.onPluginAction(plugin,enabled?"auto-on":"auto-off"));
                auto.setText("Autostart");bindSwitch(auto,plugin.autostart()==1);auto.setEnabled(!busy);
                space(manage,auto,4);
            }
            if(plugin.source()==0&&plugin.enabled()==1){
                LinearLayout actions=row();
                Button start=button("Start",false),stop=button("Stop",false);
                start.setEnabled(!busy);stop.setEnabled(!busy);
                start.setOnClickListener(v->listener.onPluginAction(plugin,"start"));
                stop.setOnClickListener(v->listener.onPluginAction(plugin,"stop"));
                twoButtons(actions,start,stop);space(manage,actions,6);
            }
            if(plugin.enabled()<2){
                Button enable=button(plugin.enabled()==1?"Disable":"Enable",false);
                enable.setEnabled(!busy);
                enable.setOnClickListener(v->listener.onPluginAction(plugin,plugin.enabled()==1?"disable":"enable"));
                space(manage,enable,8);
            }
    }

    private void removePluginButton(CompanionClient.Plugin plugin){
        if(plugin.kind()==2)return;
        if(plugin!=null&&plugin.enabled()<2){
            Button remove=button("Uninstall",false);danger(remove);remove.setEnabled(!busy);
            remove.setOnClickListener(v->listener.onPluginAction(plugin,"remove"));space(details,remove,12);
        }
    }
    private void empty(List<CatalogRow> rows,String heading,String detail,String action){
        rows.add(new CatalogRow("empty",null,heading,detail,action,!busy&&(!"Refresh".equals(action)||!catalogLoading)));
    }
    private void bindEmpty(LinearLayout panel,CatalogRow item){
        panel.setGravity(Gravity.CENTER);
        panel.setPadding(dp(12),dp(38),dp(12),dp(34));
        panel.addView(icon(StoreIcon.STORE,MUTED,38),new LinearLayout.LayoutParams(dp(40),dp(40)));
        TextView heading=text(item.name,20,INK);heading.setTypeface(null,Typeface.BOLD);
        heading.setGravity(Gravity.CENTER);space(panel,heading,18);
        TextView description=text(item.value,14,MUTED);description.setGravity(Gravity.CENTER);
        description.setLineSpacing(dp(3),1);space(panel,description,8);
        if(item.action!=null){
            Button button=button(item.action,false);button.setEnabled(item.enabled);
            button.setOnClickListener(v->{
                if(busy)return;
                switch(item.action){
                    case "Refresh" -> listener.onRefreshCatalog();
                    case "Refresh installed apps" -> listener.onRefreshInventory();
                    default -> showLab();
                }
            });
            space(panel,button,18);
        }
    }

    private boolean canInstallBluetooth(){return connected&&(!reviewRequired||reviewOverBluetooth);}
    private AlertDialog confirmUpdate(String name,Runnable action){
        return new StoreSheet(activity).setTitle("Update "+name+"?")
            .setNegativeButton("Cancel",null)
            .setPositiveButton("Update",(d,w)->{if(!busy)action.run();}).show();
    }
    AlertDialog requestStoreInstall(){
        if(busy)return null;
        if(upgradeStore){listener.onBluetoothUpgrade(false);return null;}
        if(!reviewRequired && storeNewer)return null;
        if(enetConnected){
            listener.onInstallStore();
        }else if(canInstallBluetooth())listener.onUpdateStore();
        return null;
    }
    private boolean connectingEnet,listening,ethernet;
    private int agentPid=-1;
    void setRouteAction(boolean connecting,boolean waiting,boolean cable,String previous){
        connectingEnet=connecting;listening=waiting;ethernet=cable;
        updateEnabled();updateConnectionCard();
    }
    private void updateEnabled(){
        if(exportKey!=null){exportKey.setEnabled(connected&&!busy&&!storeOnly);importKey.setEnabled(connected&&!busy&&storeOnly);}
        if(catalogRows==null)return;
        tetherSettings.setEnabled(!busy);
        agentState.setText(enetConnected?"Connected \u00b7 ENET":connected?
                (storeOnly?"Bluetooth \u00b7 Store access":"Connected \u00b7 Bluetooth"):
                connectingEnet||listening?"Connecting\u2026":"Disconnected");
        agentState.setTextColor(huLinked()?ACCENT:MUTED);
        bluetoothStage.setVisibility(huLinked()||connectingEnet||ethernet||bluetoothStage.length()==0?View.GONE:View.VISIBLE);
        connectHu.setEnabled(!busy||connectingEnet);
        connectHu.setText(connectingEnet?"Cancel":enetConnected?"Disconnect ENET":ethernet?"Connect ENET":
                connected?"Disconnect":listening?"Cancel":"Connect");
        boolean remote=connected&&!enetConnected&&!reviewRequired;
        boolean fetchStore=remote&&upgradeStore,fetchAgent=remote&&upgradeAgent&&!storeOnly&&enrolled;
        boolean installAvailable=enetConnected||canInstallBluetooth();
        boolean installed=installAvailable&&!reviewRequired&&!installedStoreVersion.isEmpty();
        installStore.setText(fetchStore?"Update":reviewRequired?(storePresent?"Update":"Install"):installed?"Installed":storeUnknown?"Install / update":
                storeNewer?"Newer version":storePresent?"Update":"Install");
        startAgent.setVisibility(!storeOnly && enetConnected && (agentCurrent || agentNewer) && enrolled?View.VISIBLE:View.GONE);
        startAgent.setText(enetConnected && agentPid>0 && enrolled?"Restart":"Start");
        startAgent.setEnabled(!busy && !storeOnly && enetConnected);
        installAgent.setText(fetchAgent?"Update":NativeRelease.current()==null?"Install":agentUnknown?"Refresh":agentNewer?"Newer version":agentCurrent && enrolled?"Installed":
                agentCurrent?"Connect":agentPresent?(enetConnected||supportsAgentUpdate?"Update":"Use ENET"):"Install");
        setup.setVisibility(View.VISIBLE);
        setup.setText(enetConnected?"Install NBT Core":"Connect via ENET");
        setup.setEnabled(!busy && !storeOnly);
        installStore.setEnabled(!busy && (fetchStore || installAvailable && !installed && (!storeNewer || reviewRequired)));
        String installNote=reviewRequired||!installAvailable?"":!enetConnected&&storePresent&&!storeRunning?"Connect via ENET to start.":"";
        if(connected&&!enetConnected&&storeOnly)installNote="Store access only. Import the owner key in Tools to update the agent.";
        else if(connected&&!enetConnected&&agentPresent&&!agentUnknown&&!agentCurrent&&!agentNewer&&
                NativeRelease.current()!=null && (!supportsAgentUpdate||!enrolled))
            installNote="This agent needs its first update over ENET.";
        installHint.setText(installNote);
        installHint.setVisibility(installNote.isEmpty()?View.GONE:View.VISIBLE);
        boolean absent=!storePresent && !storeUnknown && !installed;
        boolean restart=storeRunning && storePresent && !reviewRequired && storeRestartCapable &&
                (enetConnected?!installedStoreVersion.isEmpty():connected && agentRestartCapable && !storeOnly);
        startStore.setText(storeRunning?"Restart":"Start");
        startStore.setEnabled(!busy&&(restart || enetConnected&&manualStartAllowed&&!absent&&!storeUnknown&&!storeRunning&&!storeNewer));
        storeAutostart.setEnabled(!busy&&huLinked()&&storeAutostartKnown&&!absent);removeStoreFiles.setEnabled(!busy&&(enetConnected||connected&&storePresent));
        advancedToggle.setEnabled(!busy);
        addPackage.setEnabled(!busy);
        pluginsButton.setVisibility(huLinked()?View.VISIBLE:View.GONE);
        pluginsButton.setEnabled(!busy&&huLinked());
        checkBluetooth.setVisibility(connected || enetConnected || !listening && agentValid && ethernet?View.VISIBLE:View.GONE);
        checkBluetooth.setEnabled(!busy && !listening);
        chooseHeadUnit.setEnabled(!busy&&!connectingEnet);
        startSsh.setEnabled(!busy&&connected&&!storeOnly);
        installStore.setVisibility(fetchStore||installAvailable&&(!installed&&!storeNewer||reviewRequired)?View.VISIBLE:View.GONE);
        storeAutostart.setVisibility(huLinked()&&storePresent&&storeAutostartKnown?View.VISIBLE:View.GONE);
        boolean agentRoute=enetConnected || connected && enrolled && !reviewRequired &&
                (NativeRelease.current()==null || supportsAgentUpdate);
        installAgent.setEnabled(!busy && (fetchAgent || !storeOnly && (agentUnknown?huLinked():agentRoute) &&
                !agentNewer && !(agentCurrent&&enrolled)));
        agentAutostart.setVisibility(!storeOnly&&enetConnected&&agentPresent&&agentAutostartKnown?View.VISIBLE:View.GONE);
        agentAutostart.setEnabled(!busy&&!storeOnly&&enetConnected&&agentAutostartKnown);
        removeAgent.setEnabled(!busy && enetConnected);
        installAgent.setVisibility(fetchAgent||huLinked()&&!storeOnly&&!agentNewer&&!(agentCurrent&&enrolled)?View.VISIBLE:View.GONE);
        startStore.setVisibility(restart || enetConnected&&!absent&&!storeUnknown&&!storeRunning?View.VISIBLE:View.GONE);
        startSsh.setVisibility(connected&&!storeOnly&&!enetConnected?View.VISIBLE:View.GONE);
        getLatest.setEnabled(!busy);
        unstable.setEnabled(!busy);
        downloadRelease.setEnabled(!busy);
        kitMenu.setEnabled(!busy);
        logButton.setEnabled(!busy);
    }
    public void setEnetStatus(boolean active,String label){
        if(enetConnected==active && enetLabel.equals(label))return;
        enetConnected=active;enetLabel=label==null?"ENET not connected":label;
        enetLine.setText(enetLabel);enetLine.setTextColor(active?ACCENT:MUTED);
        updateConnectionCard();
        renderRows();updateEnabled();
    }
    private Button navButton(String label,int icon,int index){Button b=button(label,false);b.setGravity(Gravity.CENTER);b.setTextSize(12);b.setPadding(0,dp(4),0,dp(4));b.setOnClickListener(v->{
            boolean openingManage=index==1 && tab!=1;
            select(index);
            if(openingManage)listener.onManageOpened();
            if(openingManage && huLinked() && !busy)listener.onReadHuOverview();
        });b.setContentDescription(label+" tab");return b;}
    private void updateConnectionCard(){
        routeBadge.setText(enetConnected?"ENET":connected?"Bluetooth":connectingEnet||listening?"Connecting\u2026":"Connect");
        routeBadge.setTextColor(huLinked()?ACCENT:INK);
        routeBadge.setBackground(interactive(huLinked()?0xff203d38:FIELD,18));
        routeBadge.setContentDescription(routeBadge.getText()+". Open Connect");
        routeBadge.setVisibility(tab==2 || tab!=0&&compact?View.GONE:View.VISIBLE);
    }
    private void tabAppearance(Button b,boolean selected,int icon){if(b==null)return;b.setBackground(interactive(selected?0xff293b38:SURFACE,8));b.setTextColor(selected?ACCENT:MUTED);StoreIcon drawable=new StoreIcon(icon,selected?ACCENT:MUTED);drawable.setBounds(0,0,dp(22),dp(22));b.setCompoundDrawables(null,compact?null:drawable,null,null);b.setCompoundDrawablePadding(dp(4));b.setSelected(selected);}
    private LinearLayout card(LinearLayout parent){LinearLayout c=column();int padding=dp(compact?12:16);c.setPadding(padding,padding,padding,padding);GradientDrawable bg=shape(SURFACE,12);bg.setStroke(dp(1),LINE);c.setBackground(bg);LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(-1,-2);p.topMargin=dp(compact?8:12);parent.addView(c,p);return c;}
    private LinearLayout section(LinearLayout parent,String label,String heading){LinearLayout c=card(parent);if(!compact){TextView caption=text(label,11,MUTED);caption.setLetterSpacing(.1f);c.addView(caption);}TextView name=text(heading,compact?18:20,INK);name.setTypeface(null,Typeface.BOLD);space(c,name,compact?0:8);return c;}
    private void danger(Button b){b.setTextColor(new ColorStateList(new int[][]{new int[]{-android.R.attr.state_enabled},new int[]{}},new int[]{MUTED,DANGER}));b.setBackground(interactive(0xff382829,8));}
    private void note(LinearLayout p,String value){TextView t=text(value,13,MUTED);t.setLineSpacing(dp(2),1);space(p,t,7);}
    private EditText field(LinearLayout parent,String label,String hint){TextView caption=text(label,12,MUTED);space(parent,caption,8);EditText value=new EditText(activity);value.setHint(hint);value.setHintTextColor(MUTED);value.setTextColor(INK);value.setTextSize(14);value.setSingleLine(true);value.setPadding(dp(12),dp(8),dp(12),dp(8));value.setMinHeight(dp(48));value.setMinimumHeight(dp(48));value.setBackground(shape(FIELD,8));value.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);space(parent,value,8);return value;}
    private void space(LinearLayout p,View view,int top){LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);lp.topMargin=dp(top);p.addView(view,lp);}
    private void animateChanges(LinearLayout layout){
        android.animation.LayoutTransition motion=new android.animation.LayoutTransition();
        motion.setDuration(190);
        motion.setStartDelay(android.animation.LayoutTransition.APPEARING,0);
        motion.setStartDelay(android.animation.LayoutTransition.CHANGE_DISAPPEARING,0);
        motion.setAnimateParentHierarchy(false);
        layout.setLayoutTransition(motion);
    }
    private LinearLayout flatSection(LinearLayout parent,String name,int symbol){
        if(parent.getChildCount()>0 && symbol!=StoreIcon.STORE){
            View divider=new View(activity);divider.setBackgroundColor(LINE);
            LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,1);
            lp.topMargin=dp(16);parent.addView(divider,lp);
        }
        LinearLayout section=column();space(parent,section,16);
        LinearLayout heading=row();heading.setGravity(Gravity.CENTER_VERTICAL);
        heading.addView(icon(symbol,ACCENT,22),new LinearLayout.LayoutParams(dp(24),dp(24)));
        TextView label=text(name,18,INK);label.setTypeface(null,Typeface.BOLD);label.setPadding(dp(10),0,0,0);
        heading.addView(label,new LinearLayout.LayoutParams(0,-2,1));section.addView(heading);
        return section;
    }
    private TextView componentHeader(LinearLayout section,boolean agent){
        LinearLayout heading=(LinearLayout)section.getChildAt(0);
        TextView state=text("Connect to check status",14,MUTED);
        heading.addView(text("\u203a",24,MUTED));
        heading.setMinimumHeight(dp(44));
        heading.setOnClickListener(v->openComponent(agent));
        state.setPadding(dp(34),0,0,dp(6));
        state.setOnClickListener(v->openComponent(agent));
        section.addView(state);
        return state;
    }
    private void dismissComponent(){
        if(componentDialog!=null)componentDialog.dismiss();
    }
    private void sheetAction(LinearLayout panel,String label,Runnable action,boolean destructive){
        Button b=button(label,false);if(destructive)danger(b);
        b.setOnClickListener(v->{dismissComponent();if(!busy)action.run();});
        space(panel,b,8);
    }
    private void openComponent(Boolean agent){
        if(busy)return;
        dismissComponent();
        Dialog dialog=new Dialog(activity,android.R.style.Theme_Material_Dialog_NoActionBar);
        componentDialog=dialog;
        LinearLayout panel=column();panel.setPadding(dp(22),dp(12),dp(22),dp(24));
        LinearLayout top=row();top.setGravity(Gravity.CENTER_VERTICAL);
        TextView title=text(agent==null?"Store and agent releases":agent?"Bluetooth agent":"NBT Store",20,INK);
        title.setTypeface(null,Typeface.BOLD);top.addView(title,new LinearLayout.LayoutParams(0,-2,1));
        Button close=button("\u00d7",false);close.setContentDescription("Close");close.setTextSize(20);
        close.setOnClickListener(v->dialog.dismiss());top.addView(close,new LinearLayout.LayoutParams(dp(48),dp(48)));
        panel.addView(top);
        if(agent!=null){
            space(panel,agent?agentVersion:managerInstalled,10);
            if(agent)space(panel,installedAgentState,6);
            space(panel,agent?agentAutostart:storeAutostart,10);
            if(!agent && connected && !enetConnected && storePresent && storeRunning)
                sheetAction(panel,"Stop Store",listener::onStopStore,false);
            if(agent && agentCurrent && enetConnected && enrolled)
                sheetAction(panel,"Reinstall agent",listener::onInstallAgent,false);
            if(!agent && enetConnected && !installedStoreVersion.isEmpty()&&!reviewRequired)
                sheetAction(panel,"Reinstall Store",()->new StoreSheet(activity)
                        .setTitle("Reinstall NBT Store?").setMessage("Replace the installed files with the selected release.")
                        .setNegativeButton("Cancel",null).setPositiveButton("Reinstall",(d,w)->listener.onReinstallStore()).show(),false);
            Button remove=agent?removeAgent:removeStoreFiles;
            if(remove.isEnabled())sheetAction(panel,agent?"Remove agent":"Remove Store",()->{if(remove.isEnabled())remove.performClick();},true);
            if(!agent){
                sheetAction(panel,"Install selected Store",()->{if(enetConnected)listener.onInstallStore();else listener.onUpdateStore();},false);
                sheetAction(panel,"Store versions",listener::onStoreVersions,false);
                if(enetConnected && storePresent && !storeRunning)sheetAction(panel,"Start Store",listener::onStartInstalledStore,false);
            }else{
                sheetAction(panel,"Core versions",listener::onCoreVersions,false);
                if(startAgent.isEnabled() && enetConnected)sheetAction(panel,"Start Core",listener::onStartAgent,false);
            }
        }
        if(getLatest.getVisibility()==View.VISIBLE)
            sheetAction(panel,getLatest.getText().toString(),listener::onDownloadRelease,false);
        if(agent==null)space(panel,releaseSettings,8);
        ScrollView scroll=new ScrollView(activity);scroll.addView(panel);dialog.setContentView(scroll);
        Window window=dialog.getWindow();
        StoreSheet.style(window);
        dialog.setOnDismissListener(d->{
            panel.removeAllViews();
            if(componentDialog==dialog)componentDialog=null;
        });
        dialog.show();
    }
    private void componentActions(LinearLayout section,Button... actions){
        LinearLayout buttons=row();
        for(Button action:actions){
            LinearLayout.LayoutParams params=new LinearLayout.LayoutParams(0,-2,1);
            if(buttons.getChildCount()>0)params.leftMargin=dp(8);
            buttons.addView(action,params);
        }
        space(section,buttons,4);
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
