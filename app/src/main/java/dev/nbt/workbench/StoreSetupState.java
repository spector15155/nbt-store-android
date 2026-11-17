package dev.nbt.workbench;

/** Presentation only. Choosing a screen or a suggested action never authorizes a mutation. */
final class StoreSetupState {
    enum Action { WAIT, CONNECT, PACKAGE, REVIEW, INSTALL, CHECK, DONE }
    record Primary(Action action,String label,String detail,boolean enabled) {}
    static Primary primary(boolean busy,boolean connected,boolean ethernet,boolean kit,
                           boolean blocked,boolean done,String installed){
        if(busy)return new Primary(Action.WAIT,"Working…","Keep ENET connected. You can read progress in Activity.",false);
        if(done)return new Primary(Action.DONE,"Done","The result is saved in Activity. A launch reply does not verify the screen on your HU.",true);
        if(!connected)return new Primary(Action.CONNECT,"Connect to continue",ethernet?"Your adapter is ready. The car and HU address will be found automatically.":"Connect USB-C Ethernet and ENET. Waiting for an Ethernet network with IPv4.",ethernet);
        if(!kit)return new Primary(Action.PACKAGE,"Choose a package","Select the bundled version or a supported ZIP using Change package.",false);
        if(blocked)return new Primary(Action.REVIEW,"Check previous operation","A previous result needs a read-only check on the same HU and package. Nothing will be installed or retried.",true);
        if(installed.equals("CURRENT")||installed.equals("OTHER"))return new Primary(Action.CHECK,"Check installation","The kit reference was read from the HU. Check all files before deciding what to do next.",true);
        return new Primary(Action.INSTALL,installed.equals("BASELINE")?"Update store":"Install / update store","Checks, backup, installation and one trial launch. Autostart stays off.",true);
    }
}
