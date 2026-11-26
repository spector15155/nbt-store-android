package dev.nbt.workbench;

import java.io.IOException;

/** Installed-agent lifecycle over the existing authenticated ENET connection. */
final class InstalledAgentControl {
    static CompanionClient.AgentState execute(SshClient ssh,String action)throws Exception{
        if(!action.matches("status|enable|disable|remove"))throw new IllegalArgumentException("Agent action");
        ssh.requireWiredInstall();long generation=ssh.generation();
        SshClient.Result node=ssh.execute(BootstrapPreflight.NODE_PROBE,null,15000);
        if(node.exitCode()!=0)throw new IOException("Cannot identify SSH node");
        boolean remote=QnxReadCommands.throughOmap(BootstrapPreflight.omapCommand(node.output()));
        SshClient.Result result=ssh.execute(CompanionRamTarget.installedControl(remote,action),null,30000);
        if(generation!=ssh.generation()||!ssh.isEthernetConnection())throw new IOException("ENET changed; agent action was not repeated");
        if(result.exitCode()!=0)throw new IOException("Agent action failed: "+result.stderr()+"\n"+result.output());
        return parse(result.output(),action);
    }
    static CompanionClient.AgentState parse(String output,String action)throws IOException{
        String[] fields=output.replace("\r\n","\n").split("\n");
        if(fields.length!=4||!fields[0].equals("NBTPM-BT-MANAGE-1")||!fields[1].matches("installed=[01]")||!fields[2].matches("autostart=[01]")||!fields[3].equals("END-NBTPM-BT-MANAGE"))throw new IOException("Unrecognized agent result");
        boolean installed=fields[1].endsWith("1"),autostart=fields[2].endsWith("1");
        if(autostart&&!installed || action.equals("remove")&&installed || action.equals("enable")&&!autostart || action.equals("disable")&&autostart)throw new IOException("Agent result differs from the requested action");
        String message=!installed?"Bluetooth agent and its phone enrollment removed. The store remains installed.":autostart?"Agent autostart enabled with the store. Store autostart must stay enabled.":"Agent autostart disabled. The current agent keeps running until stopped or the HU shuts down.";
        return new CompanionClient.AgentState(installed,autostart,message);
    }
}
