package dev.nbt.workbench;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/** Pure routing/protocol checks. Does not instantiate SSH or access a vehicle. */
public final class ManagerSetupTest {
    private static void check(boolean ok){if(!ok)throw new AssertionError();}
    private static void refuses(Checked operation)throws Exception{try{operation.run();throw new AssertionError("Accepted invalid input");}catch(IOException expected){}}
    interface Checked{void run()throws Exception;}
    public static void main(String[] args)throws Exception{
        check(BootstrapPreflight.omapCommand("QNX\nhu-omap\n").equals("/bin/sh -s"));
        check(BootstrapPreflight.omapCommand("QNX\nhu-jacinto.car\n").startsWith("on -f /net/hu-omap/"));
        refuses(()->BootstrapPreflight.omapCommand("Linux\nhu-omap"));
        refuses(()->BootstrapPreflight.omapCommand("QNX\nhu-unknown"));
        refuses(()->BootstrapPreflight.omapCommand("QNX\nhu-omap;reboot"));
        String valid="NBTPM-PREFLIGHT-2\nNODE=hu-omap\nROOT=verified\nLAYOUT=ID5\nPENDING=0\nUNCERTAIN=0\nMANAGER=0\nANDROID_AUTO=1\nCORE=0\nPROFILE=0\nSETUP_LOCK=0\nGUARD_STATE=0\nEND-PREFLIGHT\n";
        BootstrapPreflight.Report report=BootstrapPreflight.parse(valid);
        check(!report.blocked()&&report.androidAuto());
        for(String field:new String[]{"PENDING","UNCERTAIN","MANAGER","CORE","PROFILE","SETUP_LOCK","GUARD_STATE"}) check(BootstrapPreflight.parse(valid.replace(field+"=0",field+"=1")).blocked());
        check(BootstrapPreflight.parse(valid.replace("PENDING=0","PENDING=1")).pending());
        refuses(()->BootstrapPreflight.parse(valid.replace("ROOT=verified","ROOT=unverified")));
        refuses(()->BootstrapPreflight.parse(valid.replace("UNCERTAIN=0","UNCERTAIN=unknown")));
        refuses(()->BootstrapPreflight.parse(valid.replace("MANAGER=0","PENDING=0")));
        refuses(()->BootstrapPreflight.parse(valid.replace("END-PREFLIGHT","")));
        refuses(()->ManagerSetup.publishScript("../escape","a".repeat(64)));
        refuses(()->ManagerSetup.installScript("../escape","a".repeat(64),"__OPERATION__ __DIGEST__"));
        refuses(()->ManagerSetup.installScript("a".repeat(32),"b".repeat(64),"missing template"));
        refuses(()->ManagerSetup.publishScript("a".repeat(32),"bad; reboot"));
        if(args.length==1)Files.writeString(Path.of(args[0]),ManagerSetup.publishScript("a".repeat(32),"b".repeat(64)));
        System.out.println("PASS: setup node routing, strict preflight states, and script argument validation");
    }
}
