package dev.nbt.workbench;

/** How long a phone keeps dialing the temporary agent's serial service. No Bluetooth APIs. */
final class RfcommDial {
    static final long WINDOW_MS=40_000L;
    /** Dial-or-listen window. The car needs time to see the service and open its own node. */
    static final long LISTEN_WINDOW_MS=90_000L;
    static final long TRY_MS=15_000L;
    static final long FIRST_PAUSE_MS=700L;
    static final long MAX_PAUSE_MS=5_000L;
    private RfcommDial(){}
    /** Milliseconds for the next dial, or 0 when the window has less than a second left. */
    static long tryMillis(long elapsedMs){return tryMillis(elapsedMs,WINDOW_MS);}
    static long tryMillis(long elapsedMs,long windowMs){
        if(elapsedMs<0 || windowMs<1000)throw new IllegalArgumentException("dial clock");
        if(elapsedMs>=windowMs)return 0;
        long remaining=windowMs-elapsedMs;
        if(remaining<1000)return 0;
        return Math.min(TRY_MS,remaining);
    }
    static long pauseMillis(int failedTries){
        if(failedTries<1)throw new IllegalArgumentException("failed tries");
        long pause=FIRST_PAUSE_MS;
        for(int i=1;i<failedTries;i++)pause=Math.min(MAX_PAUSE_MS,pause*2);
        return pause;
    }
    /** Whether another dial fits after [failedTries] failures at [elapsedMs]. */
    static boolean roomForPause(long elapsedMs,int failedTries){return roomForPause(elapsedMs,failedTries,WINDOW_MS);}
    static boolean roomForPause(long elapsedMs,int failedTries,long windowMs){
        if(elapsedMs<0)throw new IllegalArgumentException("dial clock");
        return tryMillis(elapsedMs+pauseMillis(failedTries),windowMs)>0;
    }
    static String describe(int attempt,Integer errorCode,Integer channel,String message){
        if(attempt<1)throw new IllegalArgumentException("attempt");
        String text=message==null?"":message.replace('\n',' ').replace('\r',' ');
        if(text.length()>180)text=text.substring(0,180);
        return "attempt "+attempt+" errorCode="+(errorCode==null?"none":errorCode)+" channel="+(channel==null?"none":channel)+(text.isEmpty()?"":" "+text);
    }
}
