package dev.nbt.workbench;

import android.app.*;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.*;
import android.view.*;
import android.widget.*;
import java.util.*;

/** Three permanent tabs: Store, Install, Lab. Navigation never starts a vehicle operation. */
public final class CompanionScreen {
    private static final int INK=0xffeef2f8,MUTED=0xff99a7ba,ACCENT=0xff6ce2ca,BG=0xff0b1017,SURFACE=0xff151e2a,FIELD=0xff202b3a,LINE=0xff293647,AMBER=0xffffce88;
    public interface Listener {
        void onOpenEnetConnection();void onOpenEnetInstallation();void onOpenDiagnostics();void onReviewOperation();
        void onSelectHeadUnit();void onConnectBluetooth();void onDisconnectBluetooth();
        void onStartTemporaryAgent();void onStopAgent();void onUpdateStore();
        void onPickNbtpkg();void onInstallNbtpkg();
        void onOpenLog();void onCancelDownload();
        void onRefreshCatalog();void onRefreshInventory();void onDownload(String id);
        void onInstall(String id);void onUpdate(String id);void onRemove(String id);
        void onCustomPackage();
    }
    private final Activity activity;private final Listener listener;
    private final LinearLayout root,catalogRows,installPage,labPage;
    private final ScrollView storeScroll,installScroll,labScroll;
    private final TextView title,subtitle,connectionText,connectionDetail,headUnit,agentState,kitState,installKitState,messageText,busyText,countText;
    private final ProgressBar progress;
    private final EditText search;
    private final Button cancelDownload,bluetoothConnect,customPackage;
    private boolean reviewRequired;
    private String enetLabel="ENET not connected";
    private final Button storeTab,installTab,labTab,refreshButton,inventoryButton,connectButton,chooseButton,enetInstall,installPrimary,btInstall,pickNbtpkg,installNbtpkg,startButton,stopButton,logButton,diagnosticsButton;
    private TextView nbtpkgState;
    private final List<Button> filters=new ArrayList<>();
    private final Map<String,String> installed=new HashMap<>(),downloads=new HashMap<>();
    private final Map<String,AppSupport> support=new HashMap<>();
    private List<CatalogRelease> releases=Collections.emptyList();
    private boolean connected,enetConnected,stale=true,snapshot,busy,agentValid,catalogLoading,catalogLoaded,localKit;
    private String query="",catalogError="",fullMessage="",selectedName="",kit="Preparing bundled version...",catalogNote="";
    private int tab,filter;

    public CompanionScreen(Activity a,Listener listener){
        activity=a;this.listener=listener;boolean compact=a.getResources().getConfiguration().screenHeightDp<500||a.getResources().getConfiguration().fontScale>=1.5f;root=column();root.setBackgroundColor(BG);
        LinearLayout header=column();header.setPadding(dp(22),dp(compact?10:22),dp(22),dp(compact?8:14));
        TextView brand=text("NBT STORE",11,ACCENT);brand.setLetterSpacing(.16f);header.addView(brand);if(compact)brand.setVisibility(View.GONE);
        title=text("Store",compact?24:30,INK);title.setTypeface(null,Typeface.BOLD);space(header,title,6);
        subtitle=text("Apps for your iDrive",14,MUTED);space(header,subtitle,4);if(compact)subtitle.setVisibility(View.GONE);root.addView(header);
        LinearLayout operation=column();operation.setPadding(dp(22),0,dp(22),0);
        progress=new ProgressBar(a,null,android.R.attr.progressBarStyleHorizontal);progress.setIndeterminate(true);progress.setVisibility(View.GONE);operation.addView(progress,new LinearLayout.LayoutParams(-1,dp(3)));
        busyText=text("",13,ACCENT);busyText.setMaxLines(2);busyText.setPadding(0,dp(8),0,dp(8));busyText.setVisibility(View.GONE);operation.addView(busyText);busyText.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        cancelDownload=button("Cancel download",false);cancelDownload.setOnClickListener(v->listener.onCancelDownload());cancelDownload.setVisibility(View.GONE);operation.addView(cancelDownload);
        messageText=text("",13,MUTED);messageText.setMaxLines(compact?1:3);messageText.setEllipsize(TextUtils.TruncateAt.END);messageText.setPadding(dp(12),dp(10),dp(12),dp(10));messageText.setBackground(shape(FIELD,10));messageText.setVisibility(View.GONE);messageText.setOnClickListener(v->messageDetails());messageText.setFocusable(true);messageText.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);space(operation,messageText,4);root.addView(operation);

        FrameLayout body=new FrameLayout(a);root.addView(body,new LinearLayout.LayoutParams(-1,0,1));

        storeScroll=new ScrollView(a);storeScroll.setFillViewport(true);body.addView(storeScroll,new FrameLayout.LayoutParams(-1,-1));
        LinearLayout store=column();store.setPadding(dp(20),dp(14),dp(20),dp(24));storeScroll.addView(store);
        LinearLayout carCard=card(store);LinearLayout carLine=row();carLine.setGravity(Gravity.CENTER_VERTICAL);
        carLine.addView(icon(StoreIcon.CAR,ACCENT,24),new LinearLayout.LayoutParams(dp(24),dp(24)));
        LinearLayout carText=column();carText.setPadding(dp(12),0,0,0);connectionText=text("Head unit not connected",15,INK);connectionText.setTypeface(null,Typeface.BOLD);carText.addView(connectionText);connectionDetail=text("Browse apps now. Set up a session in Lab to manage the HU.",12,MUTED);space(carText,connectionDetail,4);carLine.addView(carText,new LinearLayout.LayoutParams(0,-2,1));
        Button openLab=iconButton(StoreIcon.CHEVRON,"Open Lab");openLab.setOnClickListener(v->showLab());carLine.addView(openLab,new LinearLayout.LayoutParams(dp(48),dp(48)));carCard.addView(carLine);
        LinearLayout searchBox=row();searchBox.setGravity(Gravity.CENTER_VERTICAL);searchBox.setPadding(dp(12),0,dp(8),0);searchBox.setBackground(shape(SURFACE,12));searchBox.addView(icon(StoreIcon.SEARCH,MUTED,20),new LinearLayout.LayoutParams(dp(20),dp(20)));
        search=new EditText(a);search.setSingleLine();search.setTextSize(15);search.setTextColor(INK);search.setHintTextColor(MUTED);search.setHint("Search apps");search.setBackgroundColor(android.graphics.Color.TRANSPARENT);search.setPadding(dp(12),dp(12),0,dp(12));search.setSaveEnabled(false);search.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);search.setMinimumHeight(dp(52));searchBox.addView(search,new LinearLayout.LayoutParams(0,-2,1));space(store,searchBox,18);
        search.addTextChangedListener(new TextWatcher(){public void beforeTextChanged(CharSequence s,int start,int count,int after){}public void onTextChanged(CharSequence s,int start,int before,int count){query=s.toString().trim().toLowerCase(Locale.ROOT);renderRows();}public void afterTextChanged(Editable s){}});
        LinearLayout filterRow=row();String[] names={"All apps","Installed","Updates"};for(int i=0;i<names.length;i++){final int at=i;Button button=button(names[i],false);button.setTextSize(12);button.setPadding(dp(8),0,dp(8),0);button.setOnClickListener(v->{filter=at;renderRows();});LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(0,-2,1);if(i>0)p.leftMargin=dp(6);filterRow.addView(button,p);filters.add(button);}space(store,filterRow,14);
        LinearLayout tools=row();tools.setGravity(Gravity.CENTER_VERTICAL);countText=text("Available apps",17,INK);countText.setTypeface(null,Typeface.BOLD);tools.addView(countText,new LinearLayout.LayoutParams(0,-2,1));
        customPackage=iconButton(StoreIcon.PLUS,"Install custom package");customPackage.setOnClickListener(v->listener.onCustomPackage());tools.addView(customPackage,new LinearLayout.LayoutParams(dp(48),dp(48)));
        inventoryButton=iconButton(StoreIcon.CAR,"Refresh installed apps");inventoryButton.setOnClickListener(v->listener.onRefreshInventory());tools.addView(inventoryButton,new LinearLayout.LayoutParams(dp(48),dp(48)));
        refreshButton=iconButton(StoreIcon.REFRESH,"Refresh catalog");refreshButton.setOnClickListener(v->listener.onRefreshCatalog());tools.addView(refreshButton,new LinearLayout.LayoutParams(dp(48),dp(48)));space(store,tools,12);catalogRows=column();store.addView(catalogRows);

        installScroll=new ScrollView(a);installScroll.setFillViewport(false);body.addView(installScroll,new FrameLayout.LayoutParams(-1,-1));installPage=column();installPage.setPadding(dp(20),dp(10),dp(20),dp(26));installScroll.addView(installPage);
        section(installPage,"STORE ON HU");
        LinearLayout install=card(installPage);
        LinearLayout installHeading=row();installHeading.setGravity(Gravity.CENTER_VERTICAL);
        installHeading.addView(icon(StoreIcon.STORE,ACCENT,28),new LinearLayout.LayoutParams(dp(28),dp(28)));
        LinearLayout installText=column();installText.setPadding(dp(14),0,0,0);TextView installTitle=text("NBT Plugin Manager",20,INK);installTitle.setTypeface(null,Typeface.BOLD);installText.addView(installTitle);note(installText,"ENET installation and updates only");installHeading.addView(installText,new LinearLayout.LayoutParams(0,-2,1));install.addView(installHeading);
        installKitState=text("Bundled version included",14,MUTED);space(install,installKitState,14);
        note(install,"Connect over ENET, confirm the kit, then install or update. Bluetooth packages and debug tools are in Lab.");
        installPrimary=button("Manage store",true);installPrimary.setOnClickListener(v->{if(reviewRequired)listener.onReviewOperation();else listener.onOpenEnetInstallation();});space(install,installPrimary,16);
        enetInstall=installPrimary;

        labScroll=new ScrollView(a);labScroll.setFillViewport(false);body.addView(labScroll,new FrameLayout.LayoutParams(-1,-1));labPage=column();labPage.setPadding(dp(20),dp(10),dp(20),dp(26));labScroll.addView(labPage);

        section(labPage,"CONNECTION");
        LinearLayout connection=card(labPage);
        headUnit=text("Your head unit",18,INK);headUnit.setTypeface(null,Typeface.BOLD);connection.addView(headUnit);
        note(connection,"ENET enrolls the temporary agent. Bluetooth uses that session.");
        connectButton=settingRow(connection,StoreIcon.CABLE,"ENET connection",enetLabel,listener::onOpenEnetConnection);
        chooseButton=button("Choose paired HU",false);chooseButton.setOnClickListener(v->listener.onSelectHeadUnit());space(connection,chooseButton,8);
        bluetoothConnect=button("Connect Bluetooth",false);bluetoothConnect.setOnClickListener(v->{if(connected)listener.onDisconnectBluetooth();else listener.onConnectBluetooth();});space(connection,bluetoothConnect,8);
        agentState=text("Bluetooth not configured",13,MUTED);space(connection,agentState,10);
        startButton=button("Set up temporary session",false);startButton.setOnClickListener(v->listener.onStartTemporaryAgent());space(connection,startButton,8);
        stopButton=button("Stop temporary session",false);stopButton.setOnClickListener(v->listener.onStopAgent());space(connection,stopButton,8);

        section(labPage,"PACKAGES");
        LinearLayout packages=card(labPage);
        kitState=text("Bundled store kit ready",13,MUTED);packages.addView(kitState);
        btInstall=button("Update store over Bluetooth",false);btInstall.setOnClickListener(v->listener.onUpdateStore());space(packages,btInstall,10);
        note(packages,"Local .nbtpkg · signature checks off in this build");
        nbtpkgState=text("No .nbtpkg selected",13,MUTED);space(packages,nbtpkgState,8);
        pickNbtpkg=button("Choose .nbtpkg",false);pickNbtpkg.setOnClickListener(v->listener.onPickNbtpkg());space(packages,pickNbtpkg,8);
        installNbtpkg=button("Install .nbtpkg over Bluetooth",false);installNbtpkg.setOnClickListener(v->listener.onInstallNbtpkg());space(packages,installNbtpkg,8);

        section(labPage,"DIAGNOSTICS");
        LinearLayout diagnostics=card(labPage);
        diagnosticsButton=settingRow(diagnostics,StoreIcon.CABLE,"Diagnostics","Checks, exports, cleanup, live unload",listener::onOpenDiagnostics);divider(diagnostics);
        logButton=settingRow(diagnostics,StoreIcon.LOG,"Session log","View activity or save a file",listener::onOpenLog);

        String version="";try{version=a.getPackageManager().getPackageInfo(a.getPackageName(),0).versionName;}catch(Exception ignored){}
        TextView about=text("NBT Store  "+version,12,MUTED);about.setGravity(Gravity.CENTER);space(labPage,about,24);

        LinearLayout nav=row();nav.setGravity(Gravity.CENTER);nav.setPadding(dp(12),dp(8),dp(12),dp(8));nav.setBackgroundColor(SURFACE);
        storeTab=navButton("Store",StoreIcon.STORE,0);installTab=navButton("Install",StoreIcon.DOWNLOAD,1);labTab=navButton("Lab",StoreIcon.SETTINGS,2);
        LinearLayout.LayoutParams navCell=new LinearLayout.LayoutParams(0,-2,1);
        nav.addView(storeTab,navCell);nav.addView(installTab,new LinearLayout.LayoutParams(0,-2,1));nav.addView(labTab,new LinearLayout.LayoutParams(0,-2,1));
        storeTab.setMinimumHeight(dp(60));installTab.setMinimumHeight(dp(60));labTab.setMinimumHeight(dp(60));
        root.addView(nav,new LinearLayout.LayoutParams(-1,-2));
        root.setOnApplyWindowInsetsListener((v,insets)->{v.setPadding(insets.getSystemWindowInsetLeft(),insets.getSystemWindowInsetTop(),insets.getSystemWindowInsetRight(),insets.getSystemWindowInsetBottom());return insets;});
        showCatalogScreen();renderRows();updateEnabled();
    }

    public View getView(){return root;}
    public int selectedTab(){return tab;}
    public void setDownloadCancelable(boolean cancelable){cancelDownload.setVisibility(cancelable?View.VISIBLE:View.GONE);}
    public void setOperationReviewRequired(boolean required){
        reviewRequired=required;
        String label=required?"Review previous operation":"Manage store";
        enetInstall.setText(label);installPrimary.setText(label);
        enetInstall.setContentDescription(required?"Review the previous store operation without repeating it":"Open store installation and updates");
        enetInstall.setEnabled(!busy);installPrimary.setEnabled(!busy);
    }
    public android.os.Bundle saveNavigation(){
        android.os.Bundle b=new android.os.Bundle();
        b.putInt("tab",tab);b.putInt("filter",filter);b.putString("search",search.getText().toString());
        b.putInt("storeScroll",storeScroll.getScrollY());b.putInt("installScroll",installScroll.getScrollY());b.putInt("labScroll",labScroll.getScrollY());
        return b;
    }
    public void restoreNavigation(android.os.Bundle b){
        if(b==null)return;
        filter=Math.max(0,Math.min(2,b.getInt("filter")));
        search.setText(b.getString("search",""));
        int restored=b.getInt("tab");
        if(restored==1 && b.containsKey("advanced") && !b.containsKey("installScroll")) restored=2; // old Settings → Lab
        select(Math.max(0,Math.min(2,restored)));
        renderRows();
        storeScroll.post(()->storeScroll.scrollTo(0,b.getInt("storeScroll")));
        installScroll.post(()->installScroll.scrollTo(0,b.getInt("installScroll",b.getInt("settingsScroll"))));
        labScroll.post(()->labScroll.scrollTo(0,b.getInt("labScroll",b.getInt("settingsScroll"))));
    }
    public void showSettings(){showLab();}
    public void showLab(){select(2);}
    public void showInstall(){select(1);}
    public void showCatalogScreen(){select(0);}
    private void select(int at){
        tab=at;
        storeScroll.setVisibility(at==0?View.VISIBLE:View.GONE);
        installScroll.setVisibility(at==1?View.VISIBLE:View.GONE);
        labScroll.setVisibility(at==2?View.VISIBLE:View.GONE);
        title.setText(at==0?"Store":at==1?"Install":"Lab");
        subtitle.setText(at==0?"Apps for your iDrive":at==1?"ENET store installation":"Connection, packages and diagnostics");
        tabAppearance(storeTab,at==0,StoreIcon.STORE);
        tabAppearance(installTab,at==1,StoreIcon.DOWNLOAD);
        tabAppearance(labTab,at==2,StoreIcon.SETTINGS);
        android.view.inputmethod.InputMethodManager keyboard=(android.view.inputmethod.InputMethodManager)activity.getSystemService(Activity.INPUT_METHOD_SERVICE);
        keyboard.hideSoftInputFromWindow(root.getWindowToken(),0);
    }
    public boolean handleBack(){if(tab!=0){showCatalogScreen();return true;}return false;}
    public void setHeadUnit(String name){selectedName=name==null?"":name;headUnit.setText(selectedName.isEmpty()?"Your head unit":selectedName);}
    public void setStoreKit(String summary,boolean local){kit=summary;localKit=local;kitState.setText(summary);installKitState.setText(summary);updateEnabled();}
    public void setNbtpkg(String summary){if(nbtpkgState!=null)nbtpkgState.setText(summary==null||summary.isEmpty()?"No .nbtpkg selected":summary);updateEnabled();}
    public void setCatalogNote(String note){catalogNote=note==null?"":note;}
    public void setCatalogLoading(){catalogLoading=true;catalogError="";renderRows();updateEnabled();}
    public void showCatalogError(){catalogLoading=false;catalogError="Could not refresh apps. Check the phone's Internet connection and try again.";renderRows();updateEnabled();}
    public void showCatalog(List<CatalogRelease> available,Map<String,String> versions){showCatalog(available,versions,false);}
    public void showCatalog(List<CatalogRelease> available,Map<String,String> versions,boolean live){releases=available==null?Collections.emptyList():new ArrayList<>(available);installed.clear();if(versions!=null)installed.putAll(versions);snapshot=versions!=null && live && connected && !stale;catalogLoading=false;catalogLoaded=true;catalogError="";renderRows();updateEnabled();}
    public void showInventory(Map<String,String> versions,boolean live){installed.clear();if(versions!=null)installed.putAll(versions);snapshot=versions!=null&&live&&connected&&!stale;connectionDetail.setText(connected?(snapshot?"Installed apps refreshed from the head unit.":"Refresh the installed app list."):"Browse apps now. Set up a session in Lab to manage the HU.");renderRows();updateEnabled();}
    public void setConnection(String status,boolean connected,boolean stale){this.connected=connected;this.stale=stale;if(!connected || stale)snapshot=false;connectionText.setText(huLinked()?"Head unit connected":"Head unit not connected");connectionDetail.setText(connected?(snapshot?"Installed apps are up to date.":"Refresh the installed app list."):(enetConnected?"ENET ready. Bluetooth inventory needs Lab.":"Browse apps now. Set up a session in Lab."));connectionText.setTextColor(huLinked()?ACCENT:INK);if(status!=null)connectionText.setContentDescription(status);updateEnabled();renderRows();}
    public void setAgentState(boolean valid,String expiry){agentValid=valid;agentState.setText(valid?"Temporary session until "+expiry+(connected?"":" · not connected"):"No temporary session · set up below");agentState.setTextColor(valid?ACCENT:MUTED);updateEnabled();}
    public void setBusy(String message){setBusy(message!=null&&!message.isEmpty(),message);}
    public void setBusy(boolean value,String message){boolean changed=busy!=value;busy=value;progress.setVisibility(value?View.VISIBLE:View.GONE);busyText.setText(message);busyText.setVisibility(value?View.VISIBLE:View.GONE);if(changed)renderRows();updateEnabled();}
    public void showMessage(String message){fullMessage=message==null?"":message;messageText.setText(fullMessage);messageText.setVisibility(fullMessage.isEmpty()?View.GONE:View.VISIBLE);messageText.setContentDescription(fullMessage+". Tap for details.");}
    private void messageDetails(){if(fullMessage.isEmpty())return;new AlertDialog.Builder(activity).setTitle("Activity details").setMessage(fullMessage).setPositiveButton("OK",null).setNeutralButton("Session log",(d,w)->listener.onOpenLog()).show();}
    public void setDownloaded(String id,String version){downloads.put(id,version);renderRows();}
    public void setProgramSupport(String id,boolean supported,String reason){setAppSupport(id,supported,false,reason);}
    public void setAppSupport(String id,boolean install,boolean remove,String reason){if(id!=null)support.put(id,new AppSupport(install,remove,reason));renderRows();}
    private boolean huLinked(){return connected||enetConnected;}
    private boolean matches(CatalogRelease r){if(!query.isEmpty()&&!r.name.toLowerCase(Locale.ROOT).contains(query)&&!r.id.contains(query))return false;String id=packageId(r.id);return filter==0 || snapshot && installed.containsKey(id) && (filter==1 || updateAvailable(installed.get(id),r.version));}
    private static boolean updateAvailable(String current,String latest){try{return current!=null && current.matches("[0-9]{1,3}\\.[0-9]{1,3}\\.[0-9]{1,3}") && CatalogRelease.compareVersions(latest,current)>0;}catch(RuntimeException error){return false;}}
    private void renderRows(){
        if(catalogRows==null)return;catalogRows.removeAllViews();for(int i=0;i<filters.size();i++){filters.get(i).setBackground(interactive(i==filter?0xff25433e:SURFACE,12));filters.get(i).setTextColor(i==filter?ACCENT:MUTED);filters.get(i).setSelected(i==filter);}
        countText.setText(filter==0?"Available apps":filter==1?"Installed apps":"Available updates");
        if(filter!=0&&!snapshot){if(connected)empty("Installed list unavailable","A complete fresh response is required. No missing or partial list is treated as empty.","Refresh installed apps",listener::onRefreshInventory);else empty("Connect to check your apps","Installed versions need a Bluetooth session from Lab.","Open Lab",this::showLab);return;}
        if(!catalogError.isEmpty()){TextView warning=text(catalogError,13,AMBER);space(catalogRows,warning,8);}
        if(filter==0&&catalogLoading&&releases.isEmpty()){empty("Checking for apps","The catalog downloads over your phone's Internet connection.",null,null);return;}
        int shown=0;Set<String> catalogIds=new HashSet<>();for(CatalogRelease release:releases){catalogIds.add(packageId(release.id));if(matches(release)){appRow(release);shown++;}}
        if(filter==1&&snapshot)for(Map.Entry<String,String> row:installed.entrySet())if(!catalogIds.contains(row.getKey())&&(query.isEmpty()||(row.getKey().equals("NbtAad")?"android auto":row.getKey().toLowerCase(Locale.ROOT)).contains(query))){LinearLayout card=card(catalogRows);TextView name=text(row.getKey().equals("NbtAad")?"Android Auto":row.getKey(),18,INK);card.addView(name);note(card,"Installed on HU · "+(row.getValue().equals("unknown")?"version unavailable":row.getValue()));shown++;}
        if(shown==0){String heading=!query.isEmpty()?"No matching apps":filter==1?"No installed apps":filter==2?(catalogLoading?"Checking update availability":!catalogError.isEmpty()?"Update availability unknown":"No confirmed updates"):!catalogError.isEmpty()?"Catalog unavailable":!catalogNote.isEmpty()?"No compatible catalog entries":catalogLoaded?"No apps published yet":"Catalog unavailable";String help=filter==2?"Only known installed versions can be compared with the catalog.":filter==1?"Apps reported by your head unit will appear here.":!query.isEmpty()?"Try another name or choose a different filter.":"Published apps will appear here. Use + for a local .nbtpkg, or open Lab to connect.";if(filter==0&&query.isEmpty()&&!catalogNote.isEmpty())help=catalogNote;empty(heading,help,filter==0&&query.isEmpty()?"Refresh":null,listener::onRefreshCatalog);}
    }
    private void appRow(CatalogRelease release){
        LinearLayout card=card(catalogRows);LinearLayout heading=row();heading.setGravity(Gravity.CENTER_VERTICAL);ImageView image=icon(release.id.equals("aa")?StoreIcon.CAR:StoreIcon.STORE,ACCENT,28);image.setPadding(dp(10),dp(10),dp(10),dp(10));image.setBackground(shape(0xff203d38,14));heading.addView(image,new LinearLayout.LayoutParams(dp(52),dp(52)));LinearLayout texts=column();texts.setPadding(dp(12),0,0,0);TextView name=text(release.name,18,INK);name.setTypeface(null,Typeface.BOLD);texts.addView(name);TextView version=text("Version "+release.version,13,MUTED);space(texts,version,4);heading.addView(texts,new LinearLayout.LayoutParams(0,-2,1));card.addView(heading);
        String id=packageId(release.id),current=snapshot?installed.get(id):null;String state=current==null?(snapshot?"Not installed on HU":"Installed status unavailable"):current.equals("unknown")?"Installed · version unavailable":"Installed "+current+(updateAvailable(current,release.version)?" · update available":"");if(release.id.equals("aa-tile"))state="Program status is not reported by this HU";
        TextView status=text(state,13,current!=null?ACCENT:MUTED);space(card,status,12);if(release.version.equals(downloads.get(release.id)))note(card,"Verified download saved on this phone");
        boolean update=current!=null&&updateAvailable(current,release.version);
        String downloadLabel=release.version.equals(downloads.get(release.id))?"Download again":"Download";
        LinearLayout actions=row();
        Button details=button("Details",false);details.setOnClickListener(v->appDetails(release));
        if(huLinked()){
            String action=current==null?"Install":update?"Update":"Installed";
            Button primary=button(action,true);primary.setEnabled(!busy&&(current==null||update));primary.setOnClickListener(v->{if(busy)return;if(current==null)listener.onInstall(release.id);else if(update)listener.onUpdate(release.id);});
            Button download=button(downloadLabel,false);download.setEnabled(!busy);download.setOnClickListener(v->{if(!busy)listener.onDownload(release.id);});
            actions.addView(details,new LinearLayout.LayoutParams(0,-2,1));
            LinearLayout.LayoutParams mid=new LinearLayout.LayoutParams(0,-2,1);mid.leftMargin=dp(8);actions.addView(download,mid);
            LinearLayout.LayoutParams end=new LinearLayout.LayoutParams(0,-2,1);end.leftMargin=dp(8);actions.addView(primary,end);
        }else{
            Button primary=button(downloadLabel,true);primary.setEnabled(!busy);primary.setOnClickListener(v->{if(!busy)listener.onDownload(release.id);});
            twoButtons(actions,details,primary);
        }
        space(card,actions,14);
    }
    private void appDetails(CatalogRelease r){AppSupport value=support.get(r.id);String current=snapshot?installed.get(packageId(r.id)):null;String info="Catalog version: "+r.version+"\nInstalled: "+(snapshot?(current==null?"not reported":current):"connect in Lab to check")+"\n\n"+(value==null||value.reason==null?"Downloads are verified on this phone. Installing this app on the head unit is not available yet.":value.reason);AlertDialog.Builder dialog=new AlertDialog.Builder(activity).setTitle(r.name).setMessage(info).setPositiveButton("Close",null);if(!busy&&snapshot&&connected&&!stale&&current!=null&&value!=null&&value.remove)dialog.setNeutralButton("Remove app",(d,w)->listener.onRemove(r.id));dialog.show();}
    private void empty(String heading,String detail,String action,Runnable callback){LinearLayout empty=column();empty.setGravity(Gravity.CENTER);empty.setPadding(dp(12),dp(38),dp(12),dp(34));ImageView icon=icon(StoreIcon.STORE,MUTED,38);empty.addView(icon,new LinearLayout.LayoutParams(dp(40),dp(40)));TextView h=text(heading,20,INK);h.setTypeface(null,Typeface.BOLD);h.setGravity(Gravity.CENTER);space(empty,h,18);TextView description=text(detail,14,MUTED);description.setGravity(Gravity.CENTER);description.setLineSpacing(dp(3),1);space(empty,description,8);if(action!=null){Button button=button(action,false);button.setEnabled(action.equals("Open Lab")||!busy&&(!action.equals("Refresh")||!catalogLoading));button.setOnClickListener(v->{if(callback!=null)callback.run();});space(empty,button,18);}catalogRows.addView(empty);}
    private void updateEnabled(){
        if(refreshButton==null)return;refreshButton.setEnabled(!catalogLoading);inventoryButton.setVisibility(connected?View.VISIBLE:View.GONE);inventoryButton.setEnabled(!busy&&connected);
        customPackage.setEnabled(!busy);
        chooseButton.setEnabled(!busy);connectButton.setEnabled(!busy);enetInstall.setEnabled(!busy);installPrimary.setEnabled(!busy);
        bluetoothConnect.setEnabled(!busy&&(connected||agentValid));bluetoothConnect.setText(connected?"Disconnect Bluetooth":"Connect Bluetooth");
        btInstall.setEnabled(!busy&&connected&&!reviewRequired);pickNbtpkg.setEnabled(!busy);installNbtpkg.setEnabled(!busy&&connected&&agentValid);startButton.setEnabled(!busy&&!connected);stopButton.setEnabled(!busy&&connected);logButton.setEnabled(!busy);diagnosticsButton.setEnabled(!busy);
        for(int i=0;i<catalogRows.getChildCount();i++)setAppButtonsEnabled(catalogRows.getChildAt(i));
    }
    public void setEnetStatus(boolean active,String label){
        enetConnected=active;enetLabel=label==null?"ENET not connected":label;
        connectButton.setText("ENET connection\n"+enetLabel);
        if(!connected){
            connectionText.setText(active?"Head unit linked · ENET":"Head unit not connected");
            connectionText.setTextColor(active?ACCENT:INK);
            connectionDetail.setText(active?"ENET tools are ready. Bluetooth inventory needs Lab.":"Browse apps now. Set up a session in Lab.");
        }
        renderRows();updateEnabled();
    }
    private void setAppButtonsEnabled(View view){if(view instanceof Button){if(busy)view.setEnabled(false);}else if(view instanceof ViewGroup){ViewGroup group=(ViewGroup)view;for(int i=0;i<group.getChildCount();i++)setAppButtonsEnabled(group.getChildAt(i));}}
    private Button navButton(String label,int icon,int index){Button b=button(label,false);b.setGravity(Gravity.CENTER);b.setTextSize(12);b.setPadding(0,dp(4),0,dp(4));b.setOnClickListener(v->select(index));b.setContentDescription(label+" tab");return b;}
    private void tabAppearance(Button b,boolean selected,int icon){if(b==null)return;b.setBackground(interactive(selected?0xff203c39:SURFACE,16));b.setTextColor(selected?ACCENT:MUTED);StoreIcon drawable=new StoreIcon(icon,selected?ACCENT:MUTED);drawable.setBounds(0,0,dp(22),dp(22));b.setCompoundDrawables(null,drawable,null,null);b.setCompoundDrawablePadding(dp(4));b.setSelected(selected);}
    private LinearLayout card(LinearLayout parent){LinearLayout c=column();c.setPadding(dp(16),dp(16),dp(16),dp(16));c.setBackground(shape(SURFACE,16));LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(-1,-2);p.topMargin=dp(10);parent.addView(c,p);return c;}
    private void section(LinearLayout p,String title){TextView t=text(title,11,MUTED);t.setLetterSpacing(.1f);space(p,t,20);}
    private void note(LinearLayout p,String value){TextView t=text(value,13,MUTED);t.setLineSpacing(dp(2),1);space(p,t,7);}
    private void space(LinearLayout p,View view,int top){LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);lp.topMargin=dp(top);p.addView(view,lp);}
    private void twoButtons(LinearLayout row,Button a,Button b){row.addView(a,new LinearLayout.LayoutParams(0,-2,1));LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(0,-2,1);p.leftMargin=dp(8);row.addView(b,p);}
    private void divider(LinearLayout p){View line=new View(activity);line.setBackgroundColor(LINE);LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,dp(1));lp.topMargin=dp(8);lp.bottomMargin=dp(8);p.addView(line,lp);}
    private Button settingRow(LinearLayout parent,int icon,String title,String detail,Runnable action){Button b=button(title+"\n"+detail,false);b.setGravity(Gravity.CENTER_VERTICAL|Gravity.START);b.setTextSize(14);StoreIcon d=new StoreIcon(icon,ACCENT);d.setBounds(0,0,dp(22),dp(22));b.setCompoundDrawables(d,null,null,null);b.setCompoundDrawablePadding(dp(12));b.setBackgroundColor(android.graphics.Color.TRANSPARENT);b.setOnClickListener(v->action.run());b.setMinimumHeight(dp(64));parent.addView(b,new LinearLayout.LayoutParams(-1,-2));return b;}
    private Button iconButton(int icon,String label){Button b=button("",false);StoreIcon d=new StoreIcon(icon,MUTED);d.setBounds(0,0,dp(21),dp(21));b.setCompoundDrawables(d,null,null,null);b.setPadding(dp(13),0,0,0);b.setBackgroundColor(android.graphics.Color.TRANSPARENT);b.setContentDescription(label);return b;}
    private ImageView icon(int icon,int color,int size){ImageView image=new ImageView(activity);image.setImageDrawable(new StoreIcon(icon,color));image.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);image.setMinimumWidth(dp(size));image.setMinimumHeight(dp(size));return image;}
    private Button button(String label,boolean primary){Button b=new Button(activity);b.setText(label);b.setAllCaps(false);b.setTextSize(14);b.setMinWidth(0);b.setMinimumWidth(0);b.setMinHeight(dp(48));b.setMinimumHeight(dp(48));b.setPadding(dp(12),dp(8),dp(12),dp(8));b.setStateListAnimator(null);b.setElevation(0);b.setTextColor(new ColorStateList(new int[][]{new int[]{-android.R.attr.state_enabled},new int[]{}},new int[]{MUTED,primary?BG:ACCENT}));b.setBackground(interactive(primary?ACCENT:FIELD,12));b.setBackgroundTintList(null);return b;}
    private TextView text(String value,int size,int color){TextView t=new TextView(activity);t.setText(value);t.setTextColor(color);t.setTextSize(size);return t;}
    private LinearLayout column(){LinearLayout v=new LinearLayout(activity);v.setOrientation(LinearLayout.VERTICAL);return v;}
    private LinearLayout row(){return new LinearLayout(activity);}
    private android.graphics.drawable.Drawable interactive(int color,int radius){android.graphics.drawable.StateListDrawable states=new android.graphics.drawable.StateListDrawable();GradientDrawable focus=shape(color,radius);focus.setStroke(dp(2),INK);states.addState(new int[]{android.R.attr.state_focused},focus);states.addState(new int[]{},shape(color,radius));return new android.graphics.drawable.RippleDrawable(ColorStateList.valueOf(0x336ce2ca),states,null);}
    private GradientDrawable shape(int color,int radius){GradientDrawable d=new GradientDrawable();d.setColor(color);d.setCornerRadius(dp(radius));return d;}
    private int dp(int value){return Math.round(value*activity.getResources().getDisplayMetrics().density);}
    private String packageId(String id){return id.equals("aa")?"NbtAad":id;}
    private static final class AppSupport{final boolean install,remove;final String reason;AppSupport(boolean i,boolean r,String text){install=i;remove=r;reason=text;}}
}
