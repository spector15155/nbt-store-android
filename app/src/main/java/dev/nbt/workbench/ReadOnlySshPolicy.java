package dev.nbt.workbench;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/** Exact built-in diagnostic requests only. Wi-Fi sessions cannot run installer scripts. */
final class ReadOnlySshPolicy {
    private static final byte[] RUNTIME="uname -s\nuname -r\nuname -m\n".getBytes(StandardCharsets.US_ASCII);
    private ReadOnlySshPolicy(){}
    static void check(String command,byte[] input)throws IOException{
        byte[] data=input==null?new byte[0]:input;
        if(data.length==0 && QnxReadCommands.allowed(command,false))return;
        if(data.length==0 && (BootstrapPreflight.NODE_PROBE.equals(command) || Commands.INVENTORY.equals(command)
                || Commands.LOGS.equals(command) || Commands.STATUS.equals(command)))return;
        if(("/bin/sh -s".equals(command) || "on -f /net/hu-omap/ /bin/sh -s".equals(command))
                && (Arrays.equals(data,RUNTIME) || Arrays.equals(data,BootstrapPreflight.scriptBytes())))return;
        throw new IOException("CarPlay Wi-Fi is read-only in this version. Initial installation requires an ENET session.");
    }
}
