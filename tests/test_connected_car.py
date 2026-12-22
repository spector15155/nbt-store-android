"""Run the foreground Bluetooth check against synchronous Android profile fakes."""
from pathlib import Path
import subprocess
import tempfile

ROOT = Path(__file__).resolve().parents[1]
SOURCE = ROOT / "app/src/main/java/dev/nbt/workbench/ConnectedCar.java"
STUBS = {
    "android.annotation.SuppressLint": "public @interface SuppressLint { String value(); }",
    "android.os.Looper": "public class Looper { public static Looper getMainLooper(){return null;} }",
    "android.os.Handler": """
        public class Handler {
            public Handler(Looper l){}
            public void postDelayed(Runnable r,long ms){}
        }""",
    "android.content.Context": """
        public class Context {
            public Context getApplicationContext(){return this;}
            public <T> T getSystemService(Class<T> c){return c.cast(new android.bluetooth.BluetoothManager());}
        }""",
    "android.bluetooth.BluetoothManager": """
        public class BluetoothManager { public BluetoothAdapter getAdapter(){return new BluetoothAdapter();} }""",
    "android.bluetooth.BluetoothDevice": """
        public record BluetoothDevice(String getAddress,int getBondState) {
            public static final int BOND_BONDED=12;
        }""",
    "android.bluetooth.BluetoothProfile": """
        public interface BluetoothProfile {
            int HEADSET=1,A2DP=2;
            java.util.List<BluetoothDevice> getConnectedDevices();
            interface ServiceListener {
                void onServiceConnected(int p,BluetoothProfile proxy);
                void onServiceDisconnected(int p);
            }
        }""",
    "android.bluetooth.BluetoothAdapter": """
        public class BluetoothAdapter {
            public static final int STATE_CONNECTED=2;
            public static int active,opened,closed;
            public static BluetoothDevice peer;
            public static boolean checkBluetoothAddress(String s){return s!=null;}
            public boolean isEnabled(){return true;}
            public int getProfileConnectionState(int p){return (active&p)==0?0:STATE_CONNECTED;}
            public boolean getProfileProxy(android.content.Context c,BluetoothProfile.ServiceListener l,int p){
                opened++;
                l.onServiceConnected(p,()->java.util.List.of(peer));
                return true;
            }
            public void closeProfileProxy(int p,BluetoothProfile proxy){closed++;}
        }""",
    "dev.nbt.workbench.BluetoothCompanion": """
        import android.bluetooth.*;
        import static android.bluetooth.BluetoothAdapter.*;
        public class BluetoothCompanion {
            static boolean allowed=true;
            static int calls;
            static final String car="00:11:22:33:44:55";
            static boolean permitted(android.content.Context c){return allowed;}
            static void check(int profiles,String address,int bond,int expected){
                active=profiles;
                peer=new BluetoothDevice(address,bond);
                calls=opened=closed=0;
                ConnectedCar.check(new android.content.Context(),car,()->calls++);
                assert calls==expected;
                assert opened==closed;
                if(!allowed || active==0)assert opened==0;
            }
            public static void main(String[] args){
                check(0,car,12,0);
                check(3,"00:11:22:33:44:66",12,0);
                check(3,car,10,0);
                check(1,car,12,1);
                check(2,car,12,1);
                check(3,car,12,1);
                allowed=false;
                check(3,car,12,0);
            }
        }""",
}


def test_connected_car():
    with tempfile.TemporaryDirectory() as tmp:
        sources = [str(SOURCE)]
        for name, body in STUBS.items():
            package, cls = name.rsplit(".", 1)
            path = Path(tmp) / (cls + ".java")
            path.write_text(f"package {package}; {body}", encoding="utf-8")
            sources.append(str(path))
        subprocess.run(["javac", "-d", tmp, *sources], check=True)
        subprocess.run(["java", "-ea", "-cp", tmp, "dev.nbt.workbench.BluetoothCompanion"], check=True)


if __name__ == "__main__":
    test_connected_car()
