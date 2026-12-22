package dev.nbt.workbench;

import android.annotation.SuppressLint;
import android.bluetooth.*;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;

/** One foreground check. A paired device or another connected headset is insufficient. */
final class ConnectedCar {
    private final String address;
    private final BluetoothAdapter radio;
    private final Handler main=new Handler(Looper.getMainLooper());
    private Runnable ready;
    private ConnectedCar(BluetoothAdapter radio,String address,Runnable ready){
        this.radio=radio;this.address=address;this.ready=ready;
    }

    @SuppressLint("MissingPermission")
    static void check(Context context,String address,Runnable ready){
        if(!BluetoothAdapter.checkBluetoothAddress(address)||!BluetoothCompanion.permitted(context))return;
        try{
            BluetoothManager manager=context.getSystemService(BluetoothManager.class);
            BluetoothAdapter radio=manager==null?null:manager.getAdapter();
            if(radio==null||!radio.isEnabled())return;
            ConnectedCar check=new ConnectedCar(radio,address,ready);
            check.main.postDelayed(()->check.ready=null,3000);
            for(int profile:new int[]{BluetoothProfile.HEADSET,BluetoothProfile.A2DP}){
                if(radio.getProfileConnectionState(profile)!=BluetoothAdapter.STATE_CONNECTED)continue;
                radio.getProfileProxy(context.getApplicationContext(),check.listener,profile);
            }
        }catch(RuntimeException unavailable){/* No reliable connection evidence. */}
    }

    private final BluetoothProfile.ServiceListener listener=new BluetoothProfile.ServiceListener(){
        @Override public void onServiceDisconnected(int profile){}
        @Override @SuppressLint("MissingPermission")
        public void onServiceConnected(int profile,BluetoothProfile proxy){
            boolean matched=false;
            try{
                if(ready==null)return;
                for(BluetoothDevice peer:proxy.getConnectedDevices()){
                    if(peer.getBondState()!=BluetoothDevice.BOND_BONDED || !address.equalsIgnoreCase(peer.getAddress()))continue;
                    matched=true;break;
                }
            }catch(RuntimeException unavailable){/* Permission or adapter state changed. */}
            finally{try{radio.closeProfileProxy(profile,proxy);}catch(RuntimeException ignored){}}
            if(matched&&ready!=null){Runnable action=ready;ready=null;action.run();}
        }
    };
}
