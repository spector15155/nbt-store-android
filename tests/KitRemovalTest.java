package dev.nbt.workbench;

import java.io.IOException;

public final class KitRemovalTest {
    static final class Fake implements KitRemoval.Target {
        boolean present=true,blocked,stillPresent,agentTimeout;
        String calls="";
        public boolean storePresent(){calls+="?";return present;}
        public void removeStore()throws IOException{
            calls+="S";
            if(blocked)throw new IOException("mapped");
            present=stillPresent;
        }
        public void removeAgent()throws IOException{
            calls+="A";
            if(agentTimeout)throw new IOException("timeout");
        }
    }
    static void run(Fake hu,boolean full,String expected,boolean fails)throws Exception{
        hu.calls="";
        try{
            KitRemoval.run(hu,full);
            if(fails)throw new AssertionError("Unexpected success");
        }catch(IOException e){if(!fails)throw e;}
        if(!expected.equals(hu.calls))throw new AssertionError(hu.calls);
    }
    public static void main(String[] args)throws Exception{
        Fake hu=new Fake();
        run(hu,true,"?S?A",false);
        run(hu,true,"?A",false);
        hu.present=true;hu.blocked=true;
        run(hu,true,"?S",true);
        hu.blocked=false;hu.stillPresent=true;
        run(hu,true,"?S?",true);
        hu.stillPresent=false;hu.agentTimeout=true;
        run(hu,true,"?S?A",true);
        hu.agentTimeout=false;
        run(hu,true,"?A",false);
        hu.present=true;
        run(hu,false,"?S?",false);
        System.out.println("7 kit removal cases passed");
    }
}
