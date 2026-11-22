package dev.nbt.workbench;

import android.app.*;
import android.content.Intent;
import android.graphics.*;
import android.os.Bundle;
import android.view.*;
import android.widget.Button;
import java.io.*;
import java.lang.reflect.Field;

/** Offline tab checks. Tabs stay on the store activity and never open the old workbench screen. */
public final class SetupUiInstrumentation extends Instrumentation {
    private static void require(boolean value,String message){if(!value)throw new AssertionError(message);}
    private static Object field(Object owner,String name)throws Exception{Field f=owner.getClass().getDeclaredField(name);f.setAccessible(true);return f.get(owner);}
    @Override public void onCreate(Bundle args){super.onCreate(args);start();}
    private void settled(Activity activity)throws Exception{
        for(int i=0;i<200;i++){
            boolean[] busy={true};runOnMainSync(()->{try{Object session=field(activity,"session");busy[0]=((RetainedTask)field(session,"task")).snapshot().busy();}catch(Exception e){throw new RuntimeException(e);}});
            if(!busy[0]){waitForIdleSync();return;}Thread.sleep(50);
        }throw new AssertionError("View setup did not settle");
    }
    private void capture(Activity activity,String name){
        waitForIdleSync();runOnMainSync(()->{
            View view=activity.getWindow().getDecorView();Bitmap bitmap=Bitmap.createBitmap(view.getWidth(),view.getHeight(),Bitmap.Config.ARGB_8888);view.draw(new Canvas(bitmap));
            File folder=new File(getTargetContext().getFilesDir(),"ui-preview");folder.mkdirs();
            try(OutputStream out=new FileOutputStream(new File(folder,name+".png"))){bitmap.compress(Bitmap.CompressFormat.PNG,100,out);}catch(IOException e){throw new RuntimeException(e);}finally{bitmap.recycle();}
        });
    }
    private void show(CompanionActivity parent,String method){
        runOnMainSync(()->{try{CompanionScreen screen=(CompanionScreen)field(parent,"screen");screen.getClass().getMethod(method).invoke(screen);}catch(Exception e){throw new RuntimeException(e);}});
    }
    @Override public void onStart(){
        Bundle result=new Bundle();int code=Activity.RESULT_CANCELED;CompanionActivity parent=null;
        ActivityMonitor workbench=addMonitor(MainActivity.class.getName(),null,true);
        try{
            parent=(CompanionActivity)startActivitySync(new Intent(getTargetContext(),CompanionActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));settled(parent);
            CompanionActivity catalog=parent;CompanionScreen screen=(CompanionScreen)field(catalog,"screen");
            capture(parent,"store");
            show(parent,"showInstall");capture(parent,"install");
            require(((Button)field(screen,"connectHu")).getText().toString().equals("Connect to HU"),"Install is missing Connect to HU");
            require(((Button)field(screen,"installStore")).getText().toString().equals("Install / update store"),"Install is missing the store action");
            show(parent,"showLab");capture(parent,"lab");
            require(((Button)field(screen,"startButton")).getText().toString().equals("Start Bluetooth agent"),"Lab is missing the Bluetooth agent");
            show(parent,"showDebug");capture(parent,"debug");
            require(((Button)field(screen,"logButton")).getText().toString().equals("Session log"),"Debug is missing the session log");
            require(((Button)field(screen,"checkStore")).getText().toString().equals("Check installed store"),"Debug is missing the store check");
            require(screen.selectedTab()==3,"Debug tab did not stay selected");
            require(waitForMonitorWithTimeout(workbench,300)==null,"A tab opened the old workbench screen");
            runOnMainSync(()->screen.setOperationReviewRequired(true));
            require(((Button)field(screen,"reviewOperation")).getVisibility()==View.VISIBLE,"A blocking operation hid Review previous operation");
            runOnMainSync(()->screen.setOperationReviewRequired(false));
            require(((Button)field(screen,"reviewOperation")).getVisibility()==View.GONE,"Review previous operation stayed visible with nothing to review");
            result.putString("result","PASS: Store, Install, Lab and Debug stay on one activity. No second screen opened and no Connect or vehicle mutation was clicked.");code=Activity.RESULT_OK;
        }catch(Throwable error){result.putString("error",error.toString());}
        finally{removeMonitor(workbench);CompanionActivity p=parent;if(p!=null)runOnMainSync(p::finish);}
        finish(code,result);
    }
}
