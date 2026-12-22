package dev.nbt.workbench;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.ContentValues;
import android.content.Intent;
import android.content.IntentFilter;
import android.net.Uri;
import android.os.Bundle;
import android.provider.MediaStore;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import org.json.JSONObject;

/** Android-only export check using synthetic data and a document owned by this test. No SSH. */
public final class ReportExportInstrumentation extends Instrumentation {
    private boolean uiCheck,catalogCheck;
    @Override public void onCreate(Bundle args){super.onCreate(args);catalogCheck=args!=null&&"true".equals(args.getString("catalog"));uiCheck=args!=null&&args.getBoolean("ui",false);if(args!=null&&"true".equals(args.getString("ui")))uiCheck=true;start();}
    private static void require(boolean value,String reason){if(!value)throw new AssertionError(reason);}
    private static Object field(Object instance,String name)throws Exception{try{Field field=instance.getClass().getDeclaredField(name);field.setAccessible(true);return field.get(instance);}catch(NoSuchFieldException moved){Object session=field(instance,"session");return field(session,name);}}
    private static void field(Object instance,String name,Object value)throws Exception{try{Field field=instance.getClass().getDeclaredField(name);field.setAccessible(true);field.set(instance,value);}catch(NoSuchFieldException moved){field(field(instance,"session"),name,value);}}
    @Override public void onStart(){
        if(catalogCheck){CompanionUiCheck.catalog(this);return;}
        if(uiCheck){CompanionUiCheck.run(this);return;}
        Bundle result=new Bundle();int resultCode=Activity.RESULT_CANCELED;MainActivity activity=null;Uri document=null;ActivityMonitor monitor=null;
        try{
            if(android.os.Build.VERSION.SDK_INT<29)throw new IllegalStateException("This test requires API 29+ MediaStore Downloads; production export uses SAF on API 26+");
            Intent launch=new Intent(getTargetContext(),MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            activity=(MainActivity)startActivitySync(launch);MainActivity screen=activity;
            boolean[] ready={false};
            for(int i=0;i<100 && !ready[0];i++){
                runOnMainSync(()->{try{ready[0]=!((Boolean)field(screen,"busy"));}catch(Exception e){throw new RuntimeException(e);}});
                if(!ready[0])Thread.sleep(50);
            }
            require(ready[0],"Bundled startup did not finish");
            HuDiagnosticReport synthetic=new HuDiagnosticReport("export-test","2026-01-01T00:00:00Z","QNX","6.5.0","armle",new ArrayList<>(),new LinkedHashMap<>(),java.util.Collections.singletonList("synthetic_export_fixture"),false);
            ContentValues values=new ContentValues();values.put(MediaStore.MediaColumns.DISPLAY_NAME,"nbt-export-test-"+System.nanoTime()+".json");values.put(MediaStore.MediaColumns.MIME_TYPE,"application/json");values.put(MediaStore.MediaColumns.RELATIVE_PATH,"Download");
            document=getTargetContext().getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI,values);
            require(document!=null,"Could not create owned fixture document");
            IntentFilter filter=new IntentFilter(Intent.ACTION_CREATE_DOCUMENT);filter.addCategory(Intent.CATEGORY_OPENABLE);filter.addDataType("application/json");
            monitor=addMonitor(filter,new ActivityResult(Activity.RESULT_OK,new Intent().setData(document)),true);
            runOnMainSync(()->{
                try{
                    field(screen,"lastHuReport",synthetic);
                    WorkbenchUi ui=(WorkbenchUi)field(screen,"ui");ui.report(true,synthetic.summary());ui.select(WorkbenchUi.ACTIVITY);
                    require(ui.exportReport.isEnabled(),"Export must be available without SSH when a report exists");
                    ui.exportReport.performClick();
                }catch(Exception e){throw new RuntimeException(e);}
            });
            byte[] saved=new byte[0];
            for(int i=0;i<100;i++){
                try(InputStream input=getTargetContext().getContentResolver().openInputStream(document)){
                    ByteArrayOutputStream output=new ByteArrayOutputStream();byte[] buffer=new byte[1024];int n;
                    while((n=input.read(buffer))!=-1){require(output.size()+n<=128*1024,"Oversized exported report");output.write(buffer,0,n);}saved=output.toByteArray();
                }
                if(java.util.Arrays.equals(saved,synthetic.jsonBytes()))break;
                Thread.sleep(50);
            }
            require(java.util.Arrays.equals(saved,synthetic.jsonBytes()),"Saved document does not match the selected report");
            JSONObject json=new JSONObject(new String(saved,StandardCharsets.UTF_8));
            require("NBTPM-HU-REPORT-1".equals(json.getString("schema")),"Wrong report schema");
            require(!json.getBoolean("native_compatibility_verified"),"Export must not approve firmware");
            require(!json.has("password")&&!json.has("vin")&&!json.has("endpoint"),"Sensitive fields exported");
            result.putString("result","PASS: synthetic report saved through ACTION_CREATE_DOCUMENT result and Android ContentResolver; no SSH, no HU");
            resultCode=Activity.RESULT_OK;
        }catch(Throwable e){result.putString("result","FAIL: "+e.toString());}
        finally{
            try{
                if(monitor!=null)removeMonitor(monitor);
                if(document!=null)getTargetContext().getContentResolver().delete(document,null,null);
                MainActivity closing=activity;if(closing!=null)runOnMainSync(closing::finish);
            }catch(Throwable e){result.putString("result","FAIL during fixture cleanup: "+e.toString());resultCode=Activity.RESULT_CANCELED;}
        }
        finish(resultCode,result);
    }
}
