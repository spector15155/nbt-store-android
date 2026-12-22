package dev.nbt.workbench;

import java.io.IOException;
import java.text.DateFormat;
import java.util.*;
import okhttp3.Response;

/** Shared by the catalog, Android updater and HU release downloader. */
final class GitHubLimit {
    static final long REFRESH_MS=120_000L;
    private static final Map<String,Long> deadlines=new HashMap<>();
    private static final Map<String,Integer> failures=new HashMap<>();

    private static java.util.function.LongConsumer saveApiDeadline=until->{};

    static synchronized void restore(long saved,java.util.function.LongConsumer persist){
        saveApiDeadline=persist;
        if(saved>System.currentTimeMillis())
            deadlines.put("api.github.com",Math.max(saved,deadlines.getOrDefault("api.github.com",0L)));
    }

    static synchronized String notice(String host){
        long until=deadlines.getOrDefault(host,0L);
        if(until<=System.currentTimeMillis())return "";
        String time=DateFormat.getTimeInstance(DateFormat.MEDIUM).format(new Date(until));
        return "GitHub request limit reached. Try again after "+time+".";
    }

    static void check(String host)throws IOException{
        String message=notice(host);
        if(!message.isEmpty())throw new IOException(message);
    }

    private static long seconds(String value){
        try{return Math.max(0,Long.parseLong(value));}catch(NumberFormatException ignored){return 0;}
    }

    static synchronized void observe(Response response)throws IOException{
        int code=response.code();
        String host=response.request().url().host();
        boolean exhausted="0".equals(response.header("X-RateLimit-Remaining"));
        if(code!=429&&code!=403){
            if(response.isSuccessful()||code==304)failures.remove(host);
            if(!exhausted)return;
        }
        long wait=seconds(response.header("Retry-After"));
        if(code==403&&!exhausted&&wait==0){
            String reason=response.peekBody(4096).string().toLowerCase(Locale.ROOT);
            if(!reason.contains("rate limit")&&!reason.contains("abuse detection"))return;
        }
        long now=System.currentTimeMillis();
        long reset=exhausted?seconds(response.header("X-RateLimit-Reset"))*1000L:0;
        long until=Math.max(reset,now+wait*1000L);
        if(until<=now){
            if(code!=403&&code!=429)return;
            int attempts=failures.getOrDefault(host,0);
            until=now+(60_000L<<attempts);
            failures.put(host,Math.min(5,attempts+1));
        }
        deadlines.put(host,Math.max(until,deadlines.getOrDefault(host,0L)));
        if(host.equals("api.github.com"))saveApiDeadline.accept(deadlines.get(host));
        if(code==403||code==429)throw new IOException(notice(host));
    }
}
