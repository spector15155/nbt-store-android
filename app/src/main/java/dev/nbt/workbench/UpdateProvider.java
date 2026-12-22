package dev.nbt.workbench;

import android.content.*;
import android.content.pm.*;
import android.database.*;
import android.net.Uri;
import android.os.*;
import android.provider.OpenableColumns;
import java.io.*;
import java.util.Arrays;

/** The installer gets a temporary read grant for one verified APK only. */
public final class UpdateProvider extends ContentProvider {
    static final String MIME="application/vnd.android.package-archive";
    static File apk(Context context){return new File(context.getCacheDir(),"android-update.apk");}
    @SuppressWarnings("deprecation")
    static void cleanupInstalled(Context context){
        File file=apk(context);
        if(!file.isFile())return;
        try{
            PackageManager pm=context.getPackageManager();
            PackageInfo cached=pm.getPackageArchiveInfo(file.getPath(),0);
            PackageInfo installed=pm.getPackageInfo(context.getPackageName(),0);
            if(cached==null||!installed.packageName.equals(cached.packageName))return;
            if(Build.VERSION.SDK_INT>=28?cached.getLongVersionCode()<=installed.getLongVersionCode():
                    cached.versionCode<=installed.versionCode)java.nio.file.Files.deleteIfExists(file.toPath());
        }catch(Exception ignored){/* Storage also offers manual removal. */}
    }
    static Uri uri(Context context){return Uri.parse("content://"+context.getPackageName()+".update/android-update.apk");}

    @SuppressWarnings("deprecation")
    static void verify(Context context,File file,AndroidRelease release)throws Exception{
        PackageManager pm=context.getPackageManager();
        PackageInfo installed=pm.getPackageInfo(context.getPackageName(),PackageManager.GET_SIGNATURES);
        PackageInfo next=pm.getPackageArchiveInfo(file.getAbsolutePath(),PackageManager.GET_SIGNATURES);
        if(next==null || !installed.packageName.equals(next.packageName) || !release.version.equals(next.versionName))
            throw new IOException("Wrong Android package or version.");
        if(installed.signatures==null || installed.signatures.length==0 || !Arrays.equals(installed.signatures,next.signatures))
            throw new IOException("APK signing certificate differs from this installation.");
        long current=Build.VERSION.SDK_INT>=28?installed.getLongVersionCode():installed.versionCode;
        long proposed=Build.VERSION.SDK_INT>=28?next.getLongVersionCode():next.versionCode;
        if(proposed<=current)throw new IOException("This APK is not a newer build.");
    }

    @Override public boolean onCreate(){return true;}
    @Override public String getType(Uri u){return uri(getContext()).equals(u)?MIME:null;}
    @Override public ParcelFileDescriptor openFile(Uri u,String mode)throws FileNotFoundException{
        if(!"r".equals(mode)||getType(u)==null)throw new FileNotFoundException();
        return ParcelFileDescriptor.open(apk(getContext()),ParcelFileDescriptor.MODE_READ_ONLY);
    }
    @Override public Cursor query(Uri u,String[] projection,String selection,String[] args,String sort){
        if(getType(u)==null)return null;
        String[] columns=projection==null?new String[]{OpenableColumns.DISPLAY_NAME,OpenableColumns.SIZE}:projection;
        MatrixCursor cursor=new MatrixCursor(columns);
        MatrixCursor.RowBuilder row=cursor.newRow();
        File file=apk(getContext());
        for(String col:columns){
            if(OpenableColumns.DISPLAY_NAME.equals(col))row.add(file.getName());
            else if(OpenableColumns.SIZE.equals(col))row.add(file.length());
            else row.add(null);
        }
        return cursor;
    }
    @Override public int delete(Uri u,String s,String[] args){throw new UnsupportedOperationException();}
    @Override public int update(Uri u,ContentValues v,String s,String[] args){throw new UnsupportedOperationException();}
    @Override public Uri insert(Uri u,ContentValues v){throw new UnsupportedOperationException();}
}
