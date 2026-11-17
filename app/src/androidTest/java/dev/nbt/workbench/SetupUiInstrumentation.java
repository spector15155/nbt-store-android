package dev.nbt.workbench;

import android.app.*;
import android.content.Intent;
import android.graphics.*;
import android.os.Bundle;
import android.view.*;
import java.io.*;
import java.lang.reflect.Field;

/** Offline navigation/view-state checks. Never clicks Connect, activation or a native operation. */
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
    private MainActivity open(CompanionActivity parent,int page)throws Exception{
        ActivityMonitor monitor=addMonitor(MainActivity.class.getName(),null,false);
        runOnMainSync(()->{if(page==WorkbenchUi.CONNECT)parent.onOpenEnetConnection();else if(page==WorkbenchUi.INSTALL)parent.onOpenEnetInstallation();else parent.onOpenDiagnostics();});
        Activity activity=waitForMonitorWithTimeout(monitor,10000);removeMonitor(monitor);require(activity instanceof MainActivity,"Task did not open");settled(activity);return (MainActivity)activity;
    }
    @Override public void onStart(){
        Bundle result=new Bundle();int code=Activity.RESULT_CANCELED;CompanionActivity parent=null;MainActivity child=null;
        try{
            parent=(CompanionActivity)startActivitySync(new Intent(getTargetContext(),CompanionActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));settled(parent);
            CompanionActivity catalog=parent;runOnMainSync(()->{try{((CompanionScreen)field(catalog,"screen")).showSettings();}catch(Exception e){throw new RuntimeException(e);}});capture(parent,"settings");
            WorkbenchSession workspace=EnetWorkspace.peek();
            child=open(parent,WorkbenchUi.CONNECT);WorkbenchUi connection=(WorkbenchUi)field(child,"ui");require(connection.selectedPage()==WorkbenchUi.CONNECT,"Connection opened installation");capture(child,"connection");
            MainActivity first=child;runOnMainSync(first::finish);waitForIdleSync();require(EnetWorkspace.peek()==workspace,"Returning to Settings disposed the shared workspace");child=null;
            child=open(parent,WorkbenchUi.ACTIVITY);require(((WorkbenchUi)field(child,"ui")).selectedPage()==WorkbenchUi.ACTIVITY,"Diagnostics opened installation");MainActivity diagnostics=child;runOnMainSync(diagnostics::finish);waitForIdleSync();child=null;
            child=open(parent,WorkbenchUi.INSTALL);WorkbenchUi ui=(WorkbenchUi)field(child,"ui");require(ui.selectedPage()==WorkbenchUi.INSTALL,"Store setup lost its destination");require(ui.primaryAction()==StoreSetupState.Action.CONNECT,"Disconnected setup has the wrong action");capture(child,"store-setup");
            runOnMainSync(()->{ui.update(false,true,false);ui.managerKit(true,"Bundled store 0.1.5-dev · verified locally");ui.operationState(new StoreOperationState(StoreOperationState.Phase.MAY_HAVE_RUN,"a".repeat(32),"b".repeat(64),"synthetic"));});
            require(ui.primaryAction()==StoreSetupState.Action.REVIEW,"Unknown outcome exposed installation");require(ui.startCompanion.isEnabled(),"Unresolved store receipt blocked temporary Bluetooth diagnostics");require(ui.installSelected.isEnabled()&&ui.installSelected.getText().toString().equals("Check before installation"),"Store actions have no safe review entry");capture(child,"review-synthetic");
            runOnMainSync(()->{ui.update(true,true,false);});require(ui.primaryAction()==StoreSetupState.Action.WAIT,"Busy state exposed another action");
            runOnMainSync(()->{ui.update(false,false,false);ui.operationState(StoreOperationState.none());});
            result.putString("result","PASS: separate task destinations, one primary action, retained workspace, offline and synthetic recovery/busy views. No Connect or vehicle mutation clicked.");code=Activity.RESULT_OK;
        }catch(Throwable error){result.putString("error",error.toString());}
        finally{MainActivity c=child;CompanionActivity p=parent;if(c!=null)runOnMainSync(c::finish);if(p!=null)runOnMainSync(p::finish);}
        finish(code,result);
    }
}
