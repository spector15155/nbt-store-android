package dev.nbt.workbench;

import java.io.IOException;

/** Read-only state observed on the connected head unit. */
record HuOverview(String storeKit,String storeAutostart,String agentVersion,String agentAutostart,boolean bootObserved) {
    static HuOverview empty(){return new HuOverview("","unknown","","unknown",false);}

    static HuOverview parse(String reply)throws IOException{
        if(reply==null || reply.length()>512)throw new IOException("HU details unavailable");
        String[] fields=reply.replace("\r\n","\n").split("\n");
        if(fields.length!=7 || !fields[0].equals("NBTPM-HU-OVERVIEW-1") ||
           !(fields[1].isEmpty() || fields[1].matches("[0-9a-f]{64}")) ||
           !fields[2].matches("on|off|unknown") || !fields[3].matches("[0-9]+\\.[0-9]+\\.[0-9]+(?:-dev)?") ||
           !fields[4].matches("on|off") || !fields[5].matches("observed|unconfirmed") ||
           !fields[6].equals("END-NBTPM-HU-OVERVIEW"))throw new IOException("Unrecognized HU details");
        return new HuOverview(fields[1],fields[2],fields[3],fields[4],fields[5].equals("observed"));
    }

    static String storeVersion(String digest,String bundledDigest,String bundledVersion){
        if(digest.isEmpty())return "Unverified";
        if(digest.equals(bundledDigest))return bundledVersion;
        if(digest.equals(StoreBaseline.HASHES.get("bootstrap.npm")))return "0.1.4";
        if(digest.equals(StoreBaseline.RECENT.get("bootstrap.npm")))return "0.1.7-dev";
        if(digest.equals(StoreBaseline.RELEASE_018.get("bootstrap.npm")))return "0.1.8-dev";
        if(digest.equals(StoreBaseline.RELEASE_019.get("bootstrap.npm")))return "0.1.9-dev";
        if(digest.equals(StoreBaseline.RELEASE_0110.get("bootstrap.npm")))return "0.1.10-dev";
        if(digest.equals(StoreBaseline.RELEASE_0111.get("bootstrap.npm")))return "0.1.11-dev";
        if(digest.equals(StoreBaseline.RELEASE_0112.get("bootstrap.npm")))return "0.1.12-dev";
        return "Build "+digest.substring(0,12);
    }
}
