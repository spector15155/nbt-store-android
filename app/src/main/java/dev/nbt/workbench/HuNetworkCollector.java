package dev.nbt.workbench;

import java.time.Instant;
import java.util.concurrent.TimeUnit;
import java.util.function.*;

/** Existing authenticated SSH only. Every request is an exact, finite read-only command. */
final class HuNetworkCollector {
    private HuNetworkCollector(){}
    static void collect(SshClient ssh,String version,BooleanSupplier current,Consumer<String> progress,BiConsumer<String,String> save)throws Exception{
        long generation=ssh.generation();
        SshClient.Result probe=ssh.execute(BootstrapPreflight.NODE_PROBE,null,10000);
        if(probe.exitCode()!=0)throw new java.io.IOException("Cannot identify authenticated SSH node");
        boolean viaJacinto=QnxReadCommands.throughOmap(BootstrapPreflight.omapCommand(probe.output()));
        long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(70);
        save.accept("hu.entry",node(ssh,version,"SSH entry node",false,true,generation,deadline,current,progress));
        if(viaJacinto && current.getAsBoolean() && ssh.generation()==generation && ssh.isConnected())
            save.accept("hu.omap",node(ssh,version,"hu-omap via hu-jacinto",true,false,generation,deadline,current,progress));
        else save.accept("hu.omap","Captured UTC: "+Instant.now()+"\nApp: "+version+"\n"+(viaJacinto?"Not collected: cancelled, disconnected or changed SSH session.\n":"Direct hu-omap SSH: see hu.entry. hu-jacinto was not queried through an assumed route.\n"));
    }
    private static String node(SshClient ssh,String version,String name,boolean remote,boolean entry,long generation,long deadline,BooleanSupplier current,Consumer<String> progress){
        StringBuilder text=new StringBuilder("Captured UTC: "+Instant.now()+"\nApp: "+version+"\nNode: "+name+
                "\nSSH endpoint: "+ssh.verifiedEndpoint()+"\nPublic SSH fingerprint: "+ssh.verifiedFingerprint()+
                "\nExisting network stack only. Unavailable commands and nonzero exits are evidence gaps, not proof of no service. No SFTP is required.\n");
        for(int i=0;i<QnxReadCommands.NETWORK_NAMES.length;i++){
            if(!current.getAsBoolean() || ssh.generation()!=generation || !ssh.isConnected()){text.append("\nCollection incomplete: cancelled or SSH session changed.\n");break;}
            long remaining=TimeUnit.NANOSECONDS.toMillis(deadline-System.nanoTime());
            if(remaining<=0){text.append("\nCollection incomplete: 70-second deadline reached.\n");break;}
            String label=QnxReadCommands.NETWORK_NAMES[i];progress.accept("HU network diagnostics: "+name+" / "+label);
            text.append("\n--- ").append(label).append(" ---\n");long started=System.nanoTime();
            try{
                String command=entry?QnxReadCommands.entryNetworkCommand(i):QnxReadCommands.command(remote,QnxReadCommands.Kind.NETWORK,i);
                SshClient.Result result=ssh.execute(command,null,(int)Math.min(4000,remaining));
                int cap=i==3?16384:(i==1 || i==5 || i==6)?8192:2048;
                text.append("Exit: ").append(result.exitCode()).append("\nSTDOUT:\n").append(WirelessEvidence.clip(result.output(),cap))
                    .append("\nSTDERR:\n").append(WirelessEvidence.clip(result.stderr(),512)).append('\n');
            }catch(Exception e){text.append("Unavailable/incomplete: ").append(WirelessEvidence.clip(e.getClass().getSimpleName()+": "+e.getMessage(),500)).append('\n');}
            text.append("Duration ms: ").append(TimeUnit.NANOSECONDS.toMillis(System.nanoTime()-started)).append('\n');
        }
        return text.toString();
    }
}
