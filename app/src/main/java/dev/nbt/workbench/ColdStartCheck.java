package dev.nbt.workbench;

import android.content.Context;
import android.content.SharedPreferences;
import java.io.IOException;

/** Persists a before/after check for one enrolled head unit across phone restarts. */
final class ColdStartCheck {
    record Observation(String hu, String boot, String manager, boolean agentRegistered) {
        static Observation parse(String raw)throws IOException {
            if(raw==null||raw.length()>512)throw new IOException("Missing startup report from the HU.");
            String[] lines=raw.replace("\r\n","\n").split("\n");
            if(lines.length!=6||!lines[0].equals("NBTPM-HU-STARTUP-1")||!lines[1].matches("[0-9a-f]{64}")||
                    !lines[2].matches("[0-9a-f]{32}")||!lines[3].matches("loaded|attempted|unconfirmed|unknown")||
                    !lines[4].matches("registered|unconfirmed")||!lines[5].equals("END-NBTPM-HU-STARTUP"))
                throw new IOException("Invalid startup report from the HU.");
            return new Observation(lines[1],lines[2],lines[3],lines[4].equals("registered"));
        }
    }
    record Baseline(String hu,String boot) {
        String evaluate(Observation now,boolean bluetooth)throws IOException {
            if(!hu.equals(now.hu()))throw new IOException("This report is from another HU enrollment. Check the original HU or start a new check.");
            if(boot.equals(now.boot()))return "The same HU boot is still running. Let the car fully shut down, then check again.";
            String manager=switch(now.manager()){
                case "loaded"->"Autostart attempt recorded and library observed";
                case "attempted"->"Autostart attempted, library not confirmed";
                default->"Autostart unconfirmed";
            };
            return "New HU boot confirmed\nManager: "+manager+
                    "\nAgent: "+(now.agentRegistered()?"Bluetooth service registered at startup":"Startup registration unconfirmed")+
                    "\nBluetooth: "+(bluetooth?"Authenticated reply received":"Unchecked · report read over ENET");
        }
    }
    private final SharedPreferences prefs;
    ColdStartCheck(Context context){prefs=context.getSharedPreferences("cold-start-check",Context.MODE_PRIVATE);}
    Baseline baseline(){
        String hu=prefs.getString("hu",""),boot=prefs.getString("boot","");
        return hu.matches("[0-9a-f]{64}")&&boot.matches("[0-9a-f]{32}")?new Baseline(hu,boot):null;
    }
    String result(){return prefs.getString("result","");}
    void remember(Observation observation)throws IOException{
        if(!prefs.edit().putString("hu",observation.hu()).putString("boot",observation.boot()).remove("result").commit())
            throw new IOException("Could not save the current HU boot.");
    }
    String record(Baseline original,Observation observation,boolean bluetooth)throws IOException{
        if(!original.equals(baseline()))throw new IOException("The cold-start check changed. Check the HU again.");
        String result=original.evaluate(observation,bluetooth);
        if(!prefs.edit().putString("result",result).commit())throw new IOException("Could not save the startup result.");
        return result;
    }
}
