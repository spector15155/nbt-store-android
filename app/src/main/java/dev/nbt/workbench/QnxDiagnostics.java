package dev.nbt.workbench;

import java.io.IOException;

final class QnxDiagnostics {
    private QnxDiagnostics(){}
    static String run(SshClient ssh,String action)throws Exception{
        long generation=ssh.generation();SshClient.Result node=ssh.execute(BootstrapPreflight.NODE_PROBE,null,15000);
        if(node.exitCode()!=0)throw new IOException("Node identification failed: exit "+node.exitCode());
        boolean remote=QnxReadCommands.throughOmap(BootstrapPreflight.omapCommand(node.output()));
        QnxReadCommands.Kind kind;
        if(Commands.INVENTORY.equals(action))kind=QnxReadCommands.Kind.INVENTORY;
        else if(Commands.LOGS.equals(action))kind=QnxReadCommands.Kind.LOGS;
        else if(Commands.STATUS.equals(action))kind=QnxReadCommands.Kind.STATUS;
        else throw new IOException("Unknown diagnostic action");
        SshClient.Result result=ssh.execute(QnxReadCommands.command(remote,kind,0),null,15000);
        if(generation!=ssh.generation())throw new IOException("SSH session changed; diagnostic result discarded");
        return "Target: hu-omap"+(remote?" via hu-jacinto":"")+"\nExit: "+result.exitCode()+"\n"+result.output()+(result.stderr().isEmpty()?"":"\nSTDERR:\n"+result.stderr());
    }
}
