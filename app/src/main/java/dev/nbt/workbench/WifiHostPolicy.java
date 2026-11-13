package dev.nbt.workbench;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** Local-only Wi-Fi targets. No DNS, subnet sweep or vehicle identity assumptions. */
final class WifiHostPolicy {
    record Link(String address,int prefix) {}
    static final String CARPLAY_ADDRESS="172.16.224.1";
    private WifiHostPolicy(){}

    static List<String> candidates(List<Link> links,List<String> gateways){
        Set<String> result=new LinkedHashSet<>();
        if(allowed(CARPLAY_ADDRESS,links))result.add(CARPLAY_ADDRESS);
        for(String gateway:gateways){
            if(allowed(gateway,links))result.add(gateway);
            if(result.size()>=4)break;
        }
        return new ArrayList<>(result);
    }
    /** Explicit diagnostics only: local /24 slices, at most 256 private on-link hosts. */
    static List<String> surveyCandidates(List<Link> links,List<String> gateways){
        Set<String> result=new LinkedHashSet<>(candidates(links,gateways));
        for(Link link:links){
            long local=ipv4(link.address());int prefix=link.prefix();
            if(local<0 || prefix<1 || prefix>32 || !privateAddress(local))continue;
            int scanPrefix=Math.max(24,prefix);long mask=(0xffffffffL<<(32-scanPrefix))&0xffffffffL;
            long start=local&mask,end=start|(~mask&0xffffffffL);
            for(long value=start;value<=end && result.size()<256;value++){
                String host=((value>>>24)&255)+"."+((value>>>16)&255)+"."+((value>>>8)&255)+"."+(value&255);
                if(allowed(host,links))result.add(host);
            }
            if(result.size()>=256)break;
        }
        return new ArrayList<>(result);
    }
    static boolean allowed(String host,List<Link> links){
        long target=ipv4(host);
        if(target<0 || !privateAddress(target))return false;
        for(Link link:links)if(target==ipv4(link.address()))return false;
        for(Link link:links){
            long local=ipv4(link.address());int prefix=link.prefix();
            if(local<0 || !privateAddress(local) || prefix<1 || prefix>32)continue;
            long mask=(0xffffffffL << (32-prefix))&0xffffffffL;
            long network=local&mask,broadcast=network|(~mask&0xffffffffL);
            if((target&mask)==network && (prefix>=31 || (target!=network && target!=broadcast)))return true;
        }
        return false;
    }
    private static boolean privateAddress(long ip){
        return (ip>>>24)==10 || (ip>>>20)==0xac1 || (ip>>>16)==0xc0a8 || (ip>>>16)==0xa9fe;
    }
    private static long ipv4(String value){
        if(value==null)return -1;
        String[] parts=value.split("\\.",-1);if(parts.length!=4)return -1;
        long out=0;
        for(String part:parts){
            if(!part.matches("0|[1-9][0-9]{0,2}"))return -1;
            int octet=Integer.parseInt(part);if(octet>255)return -1;
            out=(out<<8)|octet;
        }
        return out;
    }
}
