package dev.nbt.workbench;

import java.io.IOException;

/** Read-only state observed on the connected head unit. */
record HuOverview(String storeKit,String storeAutostart,String agentVersion,String agentAutostart,boolean bootObserved,boolean storeAbsent,
                  int agentPid,String managerState,String omapSsh) {
    HuOverview(String kit,String storeAuto,String agent,String agentAuto,boolean boot,boolean absent){
        this(kit,storeAuto,agent,agentAuto,boot,absent,-1,"unknown","unknown");
    }
    HuOverview(String kit,String storeAuto,String agent,String agentAuto,boolean boot){
        this(kit,storeAuto,agent,agentAuto,boot,false);
    }
    HuOverview withoutStore(){
        return new HuOverview("","unknown",agentVersion,agentAutostart,bootObserved,true,agentPid,"unknown",omapSsh);
    }
    enum Version { UNKNOWN, ABSENT, OLDER, CURRENT, NEWER }

    static Version compare(String installed,String bundled){
        if("Absent".equals(installed))return Version.ABSENT;
        String format="[0-9]{1,9}\\.[0-9]{1,9}\\.[0-9]{1,9}(-dev)?";
        if(installed==null || bundled==null || !installed.matches(format) || !bundled.matches(format))return Version.UNKNOWN;
        String[] left=installed.split("[.-]"),right=bundled.split("[.-]");
        for(int i=0;i<3;i++){
            int cmp=Integer.compare(Integer.parseInt(left[i]),Integer.parseInt(right[i]));
            if(cmp!=0)return cmp>0?Version.NEWER:Version.OLDER;
        }
        if(left.length==right.length)return Version.CURRENT;
        return left.length<right.length?Version.NEWER:Version.OLDER;
    }

    static HuOverview empty(){return new HuOverview("","unknown","","unknown",false);}

    static HuOverview parse(String reply)throws IOException{
        if(reply==null || reply.length()>512)throw new IOException("HU details unavailable");
        String[] fields=reply.replace("\r\n","\n").split("\n");
        boolean extended=fields.length==10 && fields[0].equals("NBTPM-HU-OVERVIEW-2");
        if(extended && (!fields[6].matches("-1|0|[1-9][0-9]{0,8}") || !fields[7].matches("running|inactive|absent|unknown") ||
                !fields[8].matches("on|off|unknown")))throw new IOException("Invalid HU runtime status");
        if(!extended && (fields.length!=7 || !fields[0].equals("NBTPM-HU-OVERVIEW-1")) ||
           !(fields[1].isEmpty() || fields[1].matches("[0-9a-f]{64}")) ||
           !fields[2].matches("on|off|unknown") || !fields[3].matches("[0-9]+\\.[0-9]+\\.[0-9]+(?:-dev)?") ||
           !fields[4].matches("on|off") || !fields[5].matches("observed|unconfirmed") ||
           !fields[fields.length-1].equals("END-NBTPM-HU-OVERVIEW"))throw new IOException("Unrecognized HU details");
        return new HuOverview(fields[1],fields[2],fields[3],fields[4],fields[5].equals("observed"),extended && fields[1].isEmpty() && fields[7].equals("absent"),
                extended?Integer.parseInt(fields[6]):-1,extended?fields[7]:"unknown",extended?fields[8]:"unknown");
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
        if(digest.equals(StoreBaseline.RELEASE_0113.get("bootstrap.npm")))return "0.1.13-dev";
        if(digest.equals(StoreBaseline.RELEASE_0114.get("bootstrap.npm")))return "0.1.14-dev";
        if(digest.equals(StoreBaseline.RELEASE_0115.get("bootstrap.npm")))return "0.1.15-dev";
        if(digest.equals(StoreBaseline.RELEASE_0116.get("bootstrap.npm")))return "0.1.16-dev";
        if(digest.equals(StoreBaseline.RELEASE_0117.get("bootstrap.npm")))return "0.1.17-dev";
        if(digest.equals(StoreBaseline.RELEASE_0119.get("bootstrap.npm")))return "0.1.19-dev";
        if(digest.equals(StoreBaseline.RELEASE_0120.get("bootstrap.npm")))return "0.1.20-dev";
        if(digest.equals(StoreBaseline.RELEASE_0121.get("bootstrap.npm")))return "0.1.21-dev";
        if(digest.equals(StoreBaseline.RELEASE_0122.get("bootstrap.npm")))return "0.1.22-dev";
        if(digest.equals(StoreBaseline.RELEASE_0123.get("bootstrap.npm")))return "0.1.23-dev";
        if(digest.equals(StoreBaseline.RELEASE_0124.get("bootstrap.npm")))return "0.1.24-dev";
        if(digest.equals(StoreBaseline.RELEASE_0125.get("bootstrap.npm")))return "0.1.25-dev";
        if(digest.equals(StoreBaseline.RELEASE_0126.get("bootstrap.npm")))return "0.1.26-dev";
        if(digest.equals(StoreBaseline.RELEASE_0127.get("bootstrap.npm")))return "0.1.27-dev";
        if(digest.equals(StoreBaseline.RELEASE_0128.get("bootstrap.npm")))return "0.1.28-dev";
        if(digest.equals(StoreBaseline.RELEASE_0129.get("bootstrap.npm")))return "0.1.29-dev";
        return "Build "+digest.substring(0,12);
    }
}
