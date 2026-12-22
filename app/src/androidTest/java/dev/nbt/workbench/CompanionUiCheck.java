package dev.nbt.workbench;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.ScrollView;
import java.io.File;
import java.io.FileOutputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

/** Renders the real native screen with synthetic data and inert callbacks. No HU or SSH. */
final class CompanionUiCheck {
    private static void require(boolean value,String reason){if(!value)throw new AssertionError(reason);}
    private static Button button(View root,String label){
        if(root instanceof Button&&label.contentEquals(((Button)root).getText()))return (Button)root;
        if(root instanceof ViewGroup){ViewGroup group=(ViewGroup)root;for(int i=0;i<group.getChildCount();i++){Button found=button(group.getChildAt(i),label);if(found!=null)return found;}}
        return null;
    }
    private static View field(CompanionScreen screen,String name){try{Field f=CompanionScreen.class.getDeclaredField(name);f.setAccessible(true);return (View)f.get(screen);}catch(Exception e){throw new RuntimeException(e);}}
    private static void save(Instrumentation test,CompanionScreen screen,File directory,String name){
        test.waitForIdleSync();
        test.runOnMainSync(()->{
            View root=screen.getView();require(root.getWidth()>0&&root.getHeight()>0,"Screen has no layout");
            Bitmap bitmap=Bitmap.createBitmap(root.getWidth(),root.getHeight(),Bitmap.Config.ARGB_8888);
            root.draw(new Canvas(bitmap));
            try(FileOutputStream out=new FileOutputStream(new File(directory,name+".png"))){require(bitmap.compress(Bitmap.CompressFormat.PNG,100,out),"PNG export failed");}catch(Exception e){throw new RuntimeException(e);}finally{bitmap.recycle();}
            require(button(root,"Tools").isShown(),"Bottom navigation is hidden");
        });
    }
    static void catalog(Instrumentation test){
        Bundle result=new Bundle();
        int code=Activity.RESULT_CANCELED;
        Activity host=test.startActivitySync(new Intent(test.getTargetContext(),MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        try{
            CompanionScreen[] screens=new CompanionScreen[1];
            java.util.List<String> events=new java.util.ArrayList<>();
            java.util.List<CatalogRelease> apps=new java.util.ArrayList<>();
            CatalogSource source=new CatalogSource("Fixture","fixture/catalog",true,false);
            for(int i=0;i<200;i++)apps.add(new CatalogRelease(source,"app"+i,"App "+i,"1.2.0","v1.2.0",10,
                    String.join("",Collections.nCopies(64,"a")),"https://example.invalid/fixture","",false,"hu"+i));
            test.runOnMainSync(()->{
                CompanionScreen.Listener listener=(CompanionScreen.Listener)Proxy.newProxyInstance(CompanionScreen.Listener.class.getClassLoader(),
                        new Class<?>[]{CompanionScreen.Listener.class},(p,m,a)->{
                            events.add(m.getName()+(m.getName().equals("onBluetoothUpgrade")?a[0]:""));return null;
                        });
                CompanionScreen screen=screens[0]=new CompanionScreen(host,listener);
                host.setContentView(screen.getView());
                screen.setConnection("Fixture",true,false);
                screen.showCatalog(apps,Collections.emptyMap(),true);
            });
            CompanionScreen screen=screens[0];
            androidx.recyclerview.widget.RecyclerView list=(androidx.recyclerview.widget.RecyclerView)field(screen,"catalogRows");
            await(test,()->list.getAdapter().getItemCount()==200 && button(list,"Install")!=null);
            test.runOnMainSync(()->{
                screen.setConnection("Bluetooth",true,true);
                screen.showInventory(null,false);
                button(list,"Install").performClick();
                require(events.contains("onInstall") && screen.selectedTab()==0,"Missing inventory redirected an owner to Connect");
                screen.setConnection("Bluetooth",true,false);
            });
            java.util.concurrent.atomic.AtomicInteger changes=new java.util.concurrent.atomic.AtomicInteger();
            test.runOnMainSync(()->{
                require(list.getChildCount()<30,"Off-screen rows inflated");
                list.getAdapter().registerAdapterDataObserver(new androidx.recyclerview.widget.RecyclerView.AdapterDataObserver(){
                    @Override public void onChanged(){changes.addAndGet(200);}
                    @Override public void onItemRangeChanged(int start,int count){changes.addAndGet(count);}
                });
                screen.showInventory(Collections.singletonMap("hu0","1.0.0"),true);
            });
            await(test,()->button(list,"Update")!=null);
            require(changes.get()==1,"Expected one changed row, got "+changes);
            test.runOnMainSync(()->list.scrollToPosition(199));
            await(test,()->list.findViewHolderForAdapterPosition(199)!=null && button(list,"Update")==null);
            test.runOnMainSync(()->list.scrollToPosition(0));
            await(test,()->button(list,"Update")!=null);
            test.runOnMainSync(()->screen.setConnection("",false,true));
            await(test,()->button(list,"Update")==null && button(list,"Install")!=null);
            File kit=new File(host.getExternalFilesDir(null),"upgrade-test.nbtkit");
            if(kit.exists()){
                NativeRelease target;
                try(java.io.DataInputStream input=new java.io.DataInputStream(new java.io.FileInputStream(kit))){
                    byte[] manifest=new byte[input.readUnsignedShort()],signature=new byte[256];
                    input.readFully(manifest);input.readFully(signature);
                    var constructor=NativeRelease.class.getDeclaredConstructor(byte[].class,byte[].class);
                    constructor.setAccessible(true);
                    target=constructor.newInstance(manifest,signature);
                }
                target.preview=true;
                test.runOnMainSync(()->{
                    screen.showInstall();
                    screen.setConnection("Bluetooth",true,false);
                    screen.setInstalledAgent(true,null);
                    screen.setUnstable(true);
                    screen.setHuOverview("0.1.19-dev","","",new HuOverview("a".repeat(64),"on","0.2.32-dev","on",true),true,false,true);
                    screen.setLatest(target,true);
                    for(String id:new String[]{"installStore","installAgent"}){
                        Button action=(Button)field(screen,id);
                        require(action.isEnabled() && action.getVisibility()==View.VISIBLE && "Update".contentEquals(action.getText()),id+" unavailable");
                        action.performClick();
                    }
                    require(events.contains("onBluetoothUpgradetrue") && events.contains("onBluetoothUpgradefalse"),"Wrong upgrade route");
                    screen.setStoreOnly(true);
                    screen.setLatest(target,true);
                    require(field(screen,"installAgent").getVisibility()==View.GONE,"Limited phone offered agent update");
                });
            }
            result.putString("result","PASS: 200 apps, recycling, owner install without inventory, offline state, signed update fixture="+kit.exists());
            code=Activity.RESULT_OK;
        }catch(Throwable failure){result.putString("result","FAIL: "+failure);}
        finally{test.runOnMainSync(host::finish);}
        test.finish(code,result);
    }
    private static void await(Instrumentation test,java.util.function.BooleanSupplier ready){
        boolean[] done={false};
        for(int i=0;i<100;i++){
            test.runOnMainSync(()->done[0]=ready.getAsBoolean());
            if(done[0])return;
            android.os.SystemClock.sleep(40);
        }
        throw new AssertionError("Catalog update timed out");
    }

    static void run(Instrumentation test){
        Bundle result=new Bundle();Activity host=null;int code=Activity.RESULT_CANCELED;
        try{
            summaryChecks();
            host=test.startActivitySync(new Intent(test.getTargetContext(),MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            Activity activity=host;Map<String,Integer> calls=new HashMap<>();Map<String,Boolean> choices=new HashMap<>();CompanionScreen[] screens=new CompanionScreen[1];
            File directory=new File(test.getTargetContext().getExternalFilesDir(null),"ui-preview");require(directory.isDirectory()||directory.mkdirs(),"Cannot create preview directory");
            test.runOnMainSync(()->{
                require(button(activity.findViewById(android.R.id.content),"Start Bluetooth agent")==null,"Legacy ENET screen still offers a temporary agent");
                CompanionScreen.Listener listener=(CompanionScreen.Listener)Proxy.newProxyInstance(CompanionScreen.Listener.class.getClassLoader(),new Class<?>[]{CompanionScreen.Listener.class},(p,m,a)->{calls.put(m.getName(),calls.getOrDefault(m.getName(),0)+1);if(a!=null&&a.length==1&&a[0] instanceof Boolean)choices.put(m.getName(),(Boolean)a[0]);return null;});
                screens[0]=new CompanionScreen(activity,listener);activity.setContentView(screens[0].getView());screens[0].showCatalog(Collections.emptyList(),null,false);
            });
            CompanionScreen screen=screens[0];save(test,screen,directory,"store-empty");
            CatalogRelease app=new CatalogRelease(new CatalogSource("Fixture","fixture/catalog",true,false),"aa","Android Auto","1.2.0","v1.2.0",10,String.join("",Collections.nCopies(64,"a")),"https://example.invalid/fixture","",false,"NbtAad");
            test.runOnMainSync(()->{
                require(field(screen,"addPackage").isShown(),"Search is missing the package import action");
                android.app.AlertDialog add=screen.openLocalPackage();
                require(add!=null&&add.getButton(android.app.AlertDialog.BUTTON_POSITIVE).getText().toString().contains(".nbtpkg"),"Package chooser missing");
                add.getButton(android.app.AlertDialog.BUTTON_POSITIVE).performClick();
                screen.setStoreKit("Bundled store 0.1.9-dev");screen.setEnetStatus(true,"ENET connected \u00b7 fixture");
                screen.setAppSupport("aa",false,false,"Installing this app on the head unit is not available yet.");screen.showCatalog(Collections.singletonList(app),null,false);
            });
            await(test,()->button(field(screen,"catalogRows"),"Info")!=null);
            test.runOnMainSync(()->{
                require(button(field(screen,"catalogRows"),"Install")==null,"ENET alone must not offer app installation");
                screen.setConnection("Fixture Bluetooth",true,false);screen.showInventory(Collections.singletonMap("NbtAad","1.1.0"),true);
                require(button(field(screen,"catalogRows"),"Update")==null,"Unsupported apps must not offer Update");
                require(button(field(screen,"catalogRows"),"Info")!=null,"Unavailable apps must show Info");
            });
            save(test,screen,directory,"store");
            test.runOnMainSync(()->{
                screen.setAppSupport("aa",true,false,"Fixture supports installation.");
            });
            await(test,()->button(field(screen,"catalogRows"),"Update")!=null);
            test.runOnMainSync(()->{
                require(button(field(screen,"catalogRows"),"Update").isEnabled(),"Supported current inventory must allow update");
                screen.setConnection("Fixture stale",true,true);
            });
            await(test,()->button(field(screen,"catalogRows"),"Update")==null);
            test.runOnMainSync(()->{
                require(button(field(screen,"catalogRows"),"Update")==null,"Stale inventory must not allow update");
                screen.setConnection("Disconnected",false,true);screen.setEnetStatus(false,"ENET not connected");screen.showInstall();
                require(!button(screen.getView(),"Install / update store").isEnabled(),"Installation needs ENET");
                require(!field(screen,"addPackage").isShown()&&screen.openLocalPackage()==null,"Local package entry must stay on Store");
                require(button(screen.getView(),"Choose .nbtpkg")==null,"Local package action remains in Manage HU");
            });
            save(test,screen,directory,"install-disconnected");
            test.runOnMainSync(()->{
                screen.setEnetStatus(true,"ENET connected \u00b7 fixture");
                Button install=button(screen.getView(),"Install / update store");
                require(install.isEnabled(),"Install must stay accessible with ENET");
                android.widget.Switch store=(android.widget.Switch)field(screen,"storeAutostart");
                require(!store.isEnabled()&&store.getText().toString().contains("Unverified"),"Unknown store state must be explicit");
                screen.setAutostartState(new HuOverview("","off","","unknown",false),HuOverview.empty());
                require(store.isEnabled()&&!store.isChecked(),"Store checkbox must reflect the HU state");
                for(String label:new String[]{"Start installed store once","Store autostart","Check and delete store files"}){
                    Button action=button(screen.getView(),label);
                    require(action!=null&&action.getParent()==install.getParent(),"Store action must be in the same card: "+label);
                }
                require(button(screen.getView(),"Start temporary Bluetooth agent")==null,"Temporary agent button remains in Manage HU");
                store.performClick();
                require(Boolean.TRUE.equals(choices.get("onStoreAutostart"))&&!store.isChecked(),"Show switch change only after confirmation");
                screen.setAutostartState(new HuOverview("","on","","unknown",false),HuOverview.empty());
                require(store.isChecked(),"Readback must check the store box");
                install.performClick();
                require(calls.getOrDefault("onInstallStore",0)==1,"ENET-only install did not dispatch");
                screen.setEnetStatus(false,"ENET disconnected");screen.setConnection("Fixture Bluetooth",true,false);
                screen.showInventory(null,false);
                require(install.isEnabled(),"Manager installation must not depend on plugin inventory");
                screen.setInstalledStoreVersion("0.1.13-dev");
                require(!install.isEnabled()&&install.getText().toString().contains("0.1.13-dev"),"Installed kit should show its version");
                screen.setOperationReviewRequired(true,true);
                require(install.isEnabled(),"Unresolved installation must still allow review");
                screen.setInstalledStoreVersion("");
                screen.setOperationReviewRequired(false,false);
                require(install.isEnabled(),"Bluetooth-only link must offer install");
                require(store.isEnabled()&&store.isChecked(),"Store autostart should be available over Bluetooth");
                install.performClick();
                require(calls.getOrDefault("onUpdateStore",0)==1,"Bluetooth-only install did not dispatch");
                screen.setEnetStatus(true,"ENET connected \u00b7 fixture");
                android.app.AlertDialog route=screen.requestStoreInstall();
                require(route!=null&&route.getListView().getCount()==2,"Both connections should be offered");
                route.dismiss();
                screen.setOperationReviewRequired(true,true);install.performClick();
                require(calls.getOrDefault("onUpdateStore",0)==2,"Bluetooth receipt must use the same transport");
                screen.setConnection("Disconnected",false,true);install.performClick();
                require(calls.getOrDefault("onInstallStore",0)==2,"ENET report must remain available for a Bluetooth receipt");
                screen.setOperationReviewRequired(true,false);install.performClick();
                require(calls.getOrDefault("onInstallStore",0)==3,"ENET receipt must use the same transport");
                screen.setOperationReviewRequired(false,false);
                screen.setConnection("Disconnected",false,true);
                screen.showFailure("Fixture disconnected");screen.showMessage("");screen.setEnetStatus(false,"");});
            save(test,screen,directory,"install");
            test.runOnMainSync(()->{ScrollView scroll=(ScrollView)field(screen,"installScroll");scroll.scrollTo(0,scroll.getChildAt(0).getHeight());});save(test,screen,directory,"install-remove");
            test.runOnMainSync(()->{screen.showLab();Button check=button(screen.getView(),"Check Bluetooth connection");require(check.isEnabled(),"Bluetooth check is unavailable");check.performClick();require(calls.getOrDefault("onCheckBluetooth",0)==1,"Bluetooth check is not wired");
                Button ssh=button(screen.getView(),"Start stock SSH");require(!ssh.isEnabled(),"SSH start requires Bluetooth");screen.setConnection("Fixture Bluetooth",true,false);require(ssh.isEnabled(),"SSH start unavailable over Bluetooth");ssh.performClick();require(calls.getOrDefault("onStartSsh",0)==1,"SSH callback is not wired");
                Button choose=(Button)field(screen,"chooseHeadUnit");require(choose.isShown(),"Paired HU selection is hidden");choose.performClick();
                screen.showInstall();
                require(field(screen,"installScroll") instanceof RefreshScroll,"Manage HU must support pull to refresh");
                HuOverview active=new HuOverview("a".repeat(64),"on","0.2.21-dev","on",true);
                screen.setHuOverview("0.1.14-dev","0.1.14-dev","0.2.21-dev",active,true,false,true);
                screen.setAutostartState(active,active);
                require(((View)field(screen,"agentAutostart")).getVisibility()==View.GONE,"Bluetooth must hide agent autostart");
                require(((View)field(screen,"startAgent")).getVisibility()==View.GONE,"Bluetooth must hide agent stop");
                require(((View)((View)field(screen,"removeAgent")).getTag()).getVisibility()==View.GONE,"Bluetooth must hide agent removal");
                Button stop=(Button)field(screen,"startStore");
                require(stop.isEnabled()&&stop.getText().toString().equals("Stop"),"Running store must offer stop");stop.performClick();
                require(calls.getOrDefault("onStopStore",0)==1,"Stop must target the store");
                ((Button)field(screen,"pluginsButton")).performClick();
                require(calls.getOrDefault("onManagePlugins",0)==1,"Missing plugin management");
                screen.setAgentState(true,"");screen.setInstalledAgent(true,new CompanionClient.AgentState(true,true,"Agent autostart enabled with the store. Store autostart must stay enabled."));
            });
            test.runOnMainSync(screen::showLab);save(test,screen,directory,"bluetooth");
            test.runOnMainSync(()->{screen.showInstall();View action=(View)field(screen,"installAgent");action.requestRectangleOnScreen(new android.graphics.Rect(0,0,action.getWidth(),action.getHeight()),true);});save(test,screen,directory,"bluetooth-agent");
            test.runOnMainSync(screen::showDebug);save(test,screen,directory,"tools");
            test.runOnMainSync(()->{screen.showCatalogScreen();screen.setBusy(true,"Downloading Android Auto \u00b7 42%");require(button(field(screen,"catalogRows"),"Download")==null,"Offline downloads belong in details");});
            save(test,screen,directory,"store-busy");
            require(calls.getOrDefault("onSaveDiagnostics",0)==1,"Diagnostics export callback is not wired");
            require(calls.getOrDefault("onPickNbtpkg",0)==1,"Package callback missing");
            require(calls.size()==14,"Unexpected fixture callback");
            result.putString("result","PASS: Store package chooser, grouped store actions, ENET/Bluetooth install routing, diagnostics, busy state; previews: "+directory);
            code=Activity.RESULT_OK;
        }catch(Throwable e){result.putString("result","FAIL: "+e.toString());}
        finally{Activity closing=host;if(closing!=null)test.runOnMainSync(closing::finish);}
        test.finish(code,result);
    }

    private static void summaryChecks(){
        String hu="a".repeat(64);
        var install=new StoreActionSummary("Install","BT:"+hu,"Complete","a".repeat(32),2);
        var lifecycle=new StoreActionSummary("Remove","address|key","Confirmed","b".repeat(32),1);
        require(StoreActionSummary.latest(install,lifecycle).startsWith("Install"),"The newer store action was not selected");
    }
}
