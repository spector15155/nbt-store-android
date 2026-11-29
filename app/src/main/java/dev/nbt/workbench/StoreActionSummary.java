package dev.nbt.workbench;

import java.text.DateFormat;
import java.util.Date;

/** Display data derived from the install and lifecycle receipts. */
record StoreActionSummary(String title,String target,String result,String operation,long startedAt) {
    String display(){
        String unit;
        if(target.startsWith("BT:")&&target.length()>=11)unit="Bluetooth HU "+target.substring(3,11);
        else if(target.contains("|"))unit="ENET HU "+target.substring(0,target.indexOf('|'));
        else unit=target.isEmpty()?"HU identity unavailable":target;
        String time=startedAt>0?" · "+DateFormat.getDateTimeInstance(DateFormat.SHORT,DateFormat.SHORT).format(new Date(startedAt)):"";
        return title+"\n"+unit+time+"\n"+result+(operation.matches("[0-9a-f]{32}")?"\nOperation "+operation.substring(0,8):"");
    }
    static String latest(StoreActionSummary install,StoreActionSummary lifecycle){
        if(install==null&&lifecycle==null)return "";
        if(install==null)return lifecycle.display();
        if(lifecycle==null)return install.display();
        if(install.opEquals(lifecycle))return lifecycle.display();
        return (lifecycle.startedAt()>=install.startedAt()?lifecycle:install).display();
    }
    private boolean opEquals(StoreActionSummary other){return !operation.isEmpty()&&operation.equals(other.operation);}
}
