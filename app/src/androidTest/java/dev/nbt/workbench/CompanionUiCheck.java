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
    static void run(Instrumentation test){
        Bundle result=new Bundle();Activity host=null;int code=Activity.RESULT_CANCELED;
        try{
            host=test.startActivitySync(new Intent(test.getTargetContext(),MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            Activity activity=host;Map<String,Integer> calls=new HashMap<>();CompanionScreen[] screens=new CompanionScreen[1];
            File directory=new File(test.getTargetContext().getExternalFilesDir(null),"ui-preview");require(directory.isDirectory()||directory.mkdirs(),"Cannot create preview directory");
            test.runOnMainSync(()->{
                CompanionScreen.Listener listener=(CompanionScreen.Listener)Proxy.newProxyInstance(CompanionScreen.Listener.class.getClassLoader(),new Class<?>[]{CompanionScreen.Listener.class},(p,m,a)->{calls.put(m.getName(),calls.getOrDefault(m.getName(),0)+1);return null;});
                screens[0]=new CompanionScreen(activity,listener);activity.setContentView(screens[0].getView());screens[0].showCatalog(Collections.emptyList(),null,false);
            });
            CompanionScreen screen=screens[0];save(test,screen,directory,"store-empty");
            CatalogRelease app=new CatalogRelease("fixture/catalog","aa","Android Auto","1.2.0","aa/v1.2.0","aa.nbtpkg",10,String.join("",Collections.nCopies(64,"a")),"https://example.invalid/fixture");
            test.runOnMainSync(()->{
                screen.setStoreKit("Bundled store 0.1.8-dev",true);screen.setEnetStatus(true,"ENET connected · fixture");
                screen.setAppSupport("aa",false,false,"Installing this app on the head unit is not available yet.");screen.showCatalog(Collections.singletonList(app),null,false);
                require(button(field(screen,"catalogRows"),"Install")==null,"ENET alone must not offer app installation");
                screen.setConnection("Fixture Bluetooth",true,false);screen.showInventory(Collections.singletonMap("NbtAad","1.1.0"),true);
                require(button(field(screen,"catalogRows"),"Update")==null,"Unsupported apps must not offer Update");
                require(button(field(screen,"catalogRows"),"Download").isEnabled(),"Downloads must remain available");
            });
            save(test,screen,directory,"store");
            test.runOnMainSync(()->{
                screen.setAppSupport("aa",true,false,"Fixture supports installation.");
                require(button(field(screen,"catalogRows"),"Update").isEnabled(),"Supported current inventory must allow update");
                screen.setConnection("Fixture stale",true,true);
                require(button(field(screen,"catalogRows"),"Update")==null,"Stale inventory must not allow update");
                screen.setConnection("Disconnected",false,true);screen.setEnetStatus(false,"ENET not connected");screen.showInstall();
                require(!button(screen.getView(),"Install / update store").isEnabled(),"Installation needs ENET");
            });
            save(test,screen,directory,"install-disconnected");
            test.runOnMainSync(()->{screen.setEnetStatus(true,"ENET connected · fixture");require(button(screen.getView(),"Install / update store").isEnabled(),"Install must stay accessible with ENET");require(button(screen.getView(),"Enable store autostart")!=null&&button(screen.getView(),"Delete store files")!=null,"Lifecycle controls missing");});
            save(test,screen,directory,"install");
            test.runOnMainSync(()->{ScrollView scroll=(ScrollView)field(screen,"installScroll");scroll.scrollTo(0,scroll.getChildAt(0).getHeight());});save(test,screen,directory,"install-remove");
            test.runOnMainSync(()->{screen.showLab();Button check=button(screen.getView(),"Check Bluetooth connection");require(check.isEnabled(),"Bluetooth check is unavailable");check.performClick();require(calls.getOrDefault("onCheckBluetooth",0)==1,"Bluetooth check is not wired");
                Button ssh=button(screen.getView(),"Start stock SSH");require(!ssh.isEnabled(),"SSH start requires Bluetooth");screen.setConnection("Fixture Bluetooth",true,false);require(ssh.isEnabled(),"SSH start unavailable over Bluetooth");ssh.performClick();require(calls.getOrDefault("onStartSsh",0)==1,"SSH callback is not wired");
                Button choose=button(screen.getView(),"Choose paired HU");require(choose.isShown(),"Paired HU selection is hidden");choose.performClick();
                Button overview=button(screen.getView(),"Refresh HU details");
                screen.showInstall();
                require(overview.isShown()&&overview.isEnabled(),"HU overview action is unavailable");overview.performClick();
                screen.setHuOverview("0.1.9-dev","0.1.9-dev",new HuOverview("","on","0.2.4-dev","on",true));
                for(String label:new String[]{"Install / connect agent","Agent autostart","Remove Bluetooth agent"}){Button action=button(screen.getView(),label);require(action!=null&&action.isShown()&&action.isEnabled(),"Agent action missing: "+label);action.performClick();}
                screen.setAgentState(true,"");screen.setInstalledAgent(true,new CompanionClient.AgentState(true,true,"Agent autostart enabled with the store. Store autostart must stay enabled."));
            });
            test.runOnMainSync(screen::showLab);save(test,screen,directory,"bluetooth");
            test.runOnMainSync(()->{screen.showInstall();View action=button(screen.getView(),"Install / connect agent");action.requestRectangleOnScreen(new android.graphics.Rect(0,0,action.getWidth(),action.getHeight()),true);});save(test,screen,directory,"bluetooth-agent");
            test.runOnMainSync(screen::showDebug);save(test,screen,directory,"tools");
            test.runOnMainSync(()->{screen.showCatalogScreen();screen.setBusy(true,"Downloading Android Auto · 42%");require(!button(field(screen,"catalogRows"),"Download").isEnabled(),"Busy downloads must not run twice");});
            save(test,screen,directory,"store-busy");
            require(calls.size()==7,"Unexpected fixture callback");
            result.putString("result","PASS: native layouts, ENET/unsupported/stale app gating, install/autostart/removal controls, Bluetooth/stock-SSH/agent-lifecycle callbacks, busy state; previews: "+directory);
            code=Activity.RESULT_OK;
        }catch(Throwable e){result.putString("result","FAIL: "+e.toString());}
        finally{Activity closing=host;if(closing!=null)test.runOnMainSync(closing::finish);}
        test.finish(code,result);
    }
}
