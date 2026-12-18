package dev.nbt.workbench;

import java.io.IOException;

/** Installed-agent lifecycle over the existing authenticated ENET connection. */
final class InstalledAgentControl {
    static void start(SshClient ssh,String expectedSession)throws Exception{
        start(ssh,expectedSession,false);
    }
    static void start(SshClient ssh,String expectedSession,boolean restart)throws Exception{
        if(expectedSession==null || !expectedSession.matches("[0-9a-f]{32}"))throw new IOException("Missing phone enrollment");
        long generation=ssh.generation();
        boolean remote=route(ssh);
        if(generation!=ssh.generation())throw new IOException("ENET changed before agent startup");
        SshClient.Result start=ssh.execute(CompanionRamTarget.installedControl(remote,"start-installed",restart?expectedSession:""),null,30000);
        String[] ack=start.output().replace("\r\n","\n").split("\n");
        if(start.exitCode()!=0)throw new IOException("Agent start failed: "+start.stderr());
        if(ack.length!=5 || !ack[0].equals("NBTPM-BT-START-1") || !expectedSession.equals(ack[1]) ||
                !ack[2].matches("[1-9][0-9]*") || !ack[3].equals("0") || !ack[4].equals("END-NBTPM-BT-START"))
            throw new IOException("Start reply does not match this phone. Refresh HU details.");
        CompanionRamTarget reader=new CompanionRamTarget(expectedSession,remote,"agent","0".repeat(64),1);
        long deadline=System.nanoTime()+java.util.concurrent.TimeUnit.SECONDS.toNanos(20);
        while(System.nanoTime()<deadline){
            if(generation!=ssh.generation() || !ssh.isEthernetConnection())throw new IOException("ENET changed during startup");
            SshClient.Result reply=ssh.execute(reader.readLease(),null,5000);
            if(generation!=ssh.generation() || reply.exitCode()!=0)throw new IOException("Could not verify agent startup");
            String[] fields=reply.output().replace("\r\n","\n").split("\n");
            if(fields.length==6 && fields[0].equals("NBTPM-BT-LEASE-1") && fields[1].equals(expectedSession) &&
                    fields[2].equals(ack[2]) && fields[3].equals("0")){
                if(fields[4].equals("waiting") || fields[4].equals("connected"))return;
                if(fields[4].equals("failed") || fields[4].equals("stopped"))throw new IOException("Agent: "+fields[5]);
            }
            Thread.sleep(250);
        }
        throw new IOException("Agent did not confirm startup. Refresh HU details.");
    }

    private static boolean route(SshClient ssh)throws Exception{
        ssh.requireWiredInstall();
        SshClient.Result node=ssh.execute(BootstrapPreflight.NODE_PROBE,null,15000);
        if(node.exitCode()!=0)throw new IOException("Cannot identify SSH node");
        return QnxReadCommands.throughOmap(BootstrapPreflight.omapCommand(node.output()));
    }

    static CompanionClient.AgentState execute(SshClient ssh,String action)throws Exception{
        if(!action.matches("status|enable|disable|remove"))throw new IllegalArgumentException("Agent action");
        long generation=ssh.generation();
        boolean remote=route(ssh);
        if(generation!=ssh.generation())throw new IOException("ENET changed before agent action");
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
