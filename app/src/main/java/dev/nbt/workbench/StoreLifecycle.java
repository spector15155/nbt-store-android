package dev.nbt.workbench;
import java.io.IOException;
import java.util.Map;
import java.util.LinkedHashMap;
import java.util.function.Consumer;

/** Explicit ENET-only lifecycle commands, correlated with one private RAM operation. */
final class StoreLifecycle {
    record Result(String kit,String status,String summary){}
    static SshClient.Result reviewArtifacts(SshClient ssh,TransportProbeBinary.Verified binary,StoreOperationState receipt,Consumer<String> record)throws Exception{
        ssh.requireWiredInstall();long generation=ssh.generation();
        SshClient.Result node=ssh.execute(BootstrapPreflight.NODE_PROBE,null,15000);if(node.exitCode()!=0)throw new IOException("Cannot identify QNX node");
        boolean remote=QnxReadCommands.throughOmap(BootstrapPreflight.omapCommand(node.output()));
        SshClient.Result process=ssh.execute(QnxReadCommands.command(remote,QnxReadCommands.Kind.HMI_PROCESS,0),null,15000);
        if(process.exitCode()!=0)throw new IOException("Cannot identify HMI");int pid=StoreInstaller.pid(process.output());
        TransportRamTarget ram=new TransportRamTarget(ManagerSetup.newOperation(),remote,binary.sha256(),binary.bytes().length);
        boolean claimed=false,sent=false;SshClient.Result reply=null;
        try{
            claimed=true;SshClient.Result claim=ssh.execute(ram.create(),null,15000);
            if(claim.exitCode()!=0||!claim.output().trim().equals("NBTPM-RAM-CLAIMED-1"))throw new IOException("Receipt review RAM claim failed");
            ssh.uploadTransportProbe(binary.bytes(),ram);check(ssh,generation);sent=true;
            reply=ssh.execute(ram.runStoreReceiptReview(receipt.operation,pid,receipt.kit),null,30000);
            record.accept("Original operation artifacts\nExit: "+reply.exitCode()+"\n"+reply.output()+"\n"+reply.stderr());check(ssh,generation);
            if(reply.exitCode()!=0)throw new IOException("Receipt artifacts could not be verified: "+StoreInstaller.nativeFailure(reply.stderr(),"unavailable"));
            return reply;
        }finally{
            if(claimed&&generation==ssh.generation()&&ssh.isEthernetConnection()&&(!sent||reply!=null))try{ssh.execute(ram.cleanup(),null,15000);}catch(Exception ignored){}
        }
    }
    static Result execute(SshClient ssh,TransportProbeBinary.Verified binary,String action,String operation,
                          String currentKit,Consumer<String> progress,Consumer<String> record)throws Exception{
        command(action);ssh.requireWiredInstall();long generation=ssh.generation();
        SshClient.Result node=ssh.execute(BootstrapPreflight.NODE_PROBE,null,15000);
        if(node.exitCode()!=0)throw new IOException("Cannot identify QNX node");
        boolean remote=QnxReadCommands.throughOmap(BootstrapPreflight.omapCommand(node.output()));
        SshClient.Result process=ssh.execute(QnxReadCommands.command(remote,QnxReadCommands.Kind.HMI_PROCESS,0),null,15000);
        if(process.exitCode()!=0)throw new IOException("Cannot identify HMI");
        int pid=StoreInstaller.pid(process.output());
        TransportRamTarget ram=new TransportRamTarget(operation,remote,binary.sha256(),binary.bytes().length);
        boolean claimed=false,sent=false;SshClient.Result reply=null;
        try{
            claimed=true;SshClient.Result claim=ssh.execute(ram.create(),null,15000);
            if(claim.exitCode()!=0||!claim.output().trim().equals("NBTPM-RAM-CLAIMED-1"))throw new IOException("Lifecycle RAM claim failed");
            ssh.uploadTransportProbe(binary.bytes(),ram);check(ssh,generation);
            progress.accept(action.equals("remove")?"Verifying the store files and inactive HMI, then removing the store...":"Verifying installed store files and saving autostart...");
            sent=true;reply=ssh.execute(ram.runStoreLifecycle(command(action),pid),null,120000);
            record.accept("Store lifecycle: "+action+"\nExit: "+reply.exitCode()+"\n"+reply.output()+"\n"+reply.stderr());check(ssh,generation);
            if(reply.exitCode()!=0)throw new IOException("Store action stopped: "+StoreInstaller.nativeFailure(reply.stderr(),"completion unknown"));
            return parse(reply.output(),action,operation,currentKit);
        }finally{
            if(claimed&&generation==ssh.generation()&&ssh.isEthernetConnection()&&(!sent||reply!=null)){
                try{SshClient.Result cleanup=ssh.execute(ram.cleanup(),null,15000);record.accept("Lifecycle RAM cleanup\n"+cleanup.output()+"\n"+cleanup.stderr());}catch(Exception ignored){}
            }
        }
    }
    static String command(String action){return switch(action){case "enable"->"enable-store-autostart";case "disable"->"disable-store-autostart";case "remove"->"remove-store";default->throw new IllegalArgumentException("Unknown store action");};}
    static Result parse(String raw,String action,String operation,String currentKit)throws IOException{
        if(raw==null||raw.length()>4096)throw new IOException("Invalid lifecycle response length");
        String[] lines=raw.replace("\r\n","\n").trim().split("\n");String[] keys={"operation","action","kit","status","files_removed","autostart"};
        if(lines.length!=8||!lines[0].equals("NBTPM-STORE-LIFECYCLE-1")||!lines[7].equals("END-NBTPM-STORE-LIFECYCLE"))throw new IOException("Incomplete lifecycle response");
        Map<String,String> fields=new LinkedHashMap<>();
        for(int i=0;i<keys.length;i++){String prefix=keys[i]+"=";if(!lines[i+1].startsWith(prefix))throw new IOException("Invalid lifecycle field");fields.put(keys[i],lines[i+1].substring(prefix.length()));}
        String kit=fields.get("kit"),status=fields.get("status");
        if(!fields.get("operation").equals(operation)||!fields.get("action").equals(command(action))||
           !(kit.equals(currentKit)||!action.equals("enable")&&StoreBaseline.containsKit(kit))||
           !fields.get("files_removed").equals(action.equals("remove")?"9":"0")||!fields.get("autostart").equals(action.equals("enable")?"on":"off")||
           !(status.equals("complete")||action.equals("enable")&&status.equals("already_enabled")||action.equals("disable")&&status.equals("already_disabled")))throw new IOException("Uncorrelated lifecycle result");
        String summary=action.equals("remove")?"Store UI and its four helper files were removed. Operation history and other metadata were retained in the removal archive.":action.equals("enable")?"Store autostart enabled for the next HU boot. Automatic startup is attempted once per HU boot.":"Store autostart disabled. The setting applies after the next HU restart.";
        return new Result(kit,status,summary);
    }
    private static void check(SshClient ssh,long generation)throws IOException{if(Thread.currentThread().isInterrupted()||generation!=ssh.generation()||!ssh.isEthernetConnection())throw new IOException("ENET changed; the store action was not repeated");}
}
