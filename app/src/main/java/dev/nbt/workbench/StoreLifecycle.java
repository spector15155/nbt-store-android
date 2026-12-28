package dev.nbt.workbench;
import java.io.IOException;
import java.util.Map;
import java.util.LinkedHashMap;
import java.util.function.Consumer;

/** Explicit ENET-only lifecycle commands, correlated with one private RAM operation. */
final class StoreLifecycle {
    record Result(String kit,String status,String summary){}
    record RemovalCheck(String kit,String detail){boolean ready(){return !kit.isEmpty();}}
    record AutostartCheck(String kit,String status){}
    private enum Query { REMOVAL, RECEIPT, AUTOSTART }
    static RemovalCheck checkRemoval(SshClient ssh,TransportProbeBinary.Verified binary,String nonce,Consumer<String> record)throws Exception{
        SshClient.Result reply=query(ssh,binary,nonce,Query.REMOVAL,"","",record);
        if(reply.exitCode()!=0)return new RemovalCheck("",failure(reply.stderr(),"Could not verify removal readiness."));
        String[] fields=reply.output().trim().split("\\r?\\n");
        if(fields.length!=2||!fields[0].equals("NBTPM-STORE-REMOVAL-READY-1")||!fields[1].matches("[0-9a-f]{64}"))throw new IOException("Invalid removal check response");
        return new RemovalCheck(fields[1],"Store is ready to remove. The library is unloaded.");
    }
    static Result checkReceipt(SshClient ssh,TransportProbeBinary.Verified binary,String nonce,String action,String operation,String kit,Consumer<String> record)throws Exception{
        SshClient.Result reply=query(ssh,binary,nonce,Query.RECEIPT,operation,action,record);
        if(reply.exitCode()!=0)throw new IOException(failure(reply.stderr(),"The HU could not confirm the lifecycle operation."));
        return parse(reply.output(),action,operation,kit);
    }
    static AutostartCheck readAutostart(SshClient ssh,TransportProbeBinary.Verified binary,String nonce,Consumer<String> record)throws Exception{
        SshClient.Result reply=query(ssh,binary,nonce,Query.AUTOSTART,"","",record);
        if(reply.exitCode()!=0)throw new IOException(failure(reply.stderr(),"Could not read store autostart."));
        return parseAutostart(reply.output());
    }
    static AutostartCheck parseAutostart(String raw)throws IOException{
        if(raw==null||raw.length()>512)throw new IOException("Invalid store autostart report.");
        String[] fields=raw.replace("\r\n","\n").split("\n");
        if(fields.length!=4||!fields[0].equals("NBTPM-STORE-AUTOSTART-STATUS-1")||
                !fields[1].matches("[0-9a-f]{64}|")||!fields[2].matches("on|off|unknown")||
                (fields[1].isEmpty()&&!fields[2].equals("unknown"))||
                !fields[3].equals("END-NBTPM-STORE-AUTOSTART-STATUS"))
            throw new IOException("Invalid store autostart report.");
        return new AutostartCheck(fields[1],fields[2]);
    }
    private static SshClient.Result query(SshClient ssh,TransportProbeBinary.Verified binary,String nonce,Query query,String original,String action,Consumer<String> record)throws Exception{
        ssh.requireWiredInstall();long generation=ssh.generation();
        SshClient.Result node=ssh.execute(BootstrapPreflight.NODE_PROBE,null,15000);
        if(node.exitCode()!=0)throw new IOException("Cannot identify QNX node");
        boolean remote=QnxReadCommands.throughOmap(BootstrapPreflight.omapCommand(node.output()));
        TransportRamTarget ram=new TransportRamTarget(nonce,remote,binary.sha256(),binary.bytes().length);
        String command;
        if(query==Query.REMOVAL){
            SshClient.Result process=ssh.execute(QnxReadCommands.command(remote,QnxReadCommands.Kind.HMI_PROCESS,0),null,15000);
            if(process.exitCode()!=0)throw new IOException("Could not identify the HMI. Check again after the HU finishes starting.");
            command=ram.runStoreRemovalCheck(StoreInstaller.pid(process.output()));
        }else if(query==Query.RECEIPT) command=ram.runStoreLifecycleCheck(original,action);
        else command=ram.runStoreAutostartCheck();
        check(ssh,generation);
        try{
            SshClient.Result claim=ssh.execute(ram.create(),null,15000);
            if(claim.exitCode()!=0||!claim.output().trim().equals("NBTPM-RAM-CLAIMED-1"))throw new IOException("Store check RAM claim failed");
            ssh.uploadTransportProbe(binary.bytes(),ram);check(ssh,generation);
            SshClient.Result reply=ssh.execute(command,null,30000);
            record.accept("Read-only store check\nExit: "+reply.exitCode()+"\n"+reply.output()+"\n"+reply.stderr());
            check(ssh,generation);return reply;
        }finally{
            if(generation==ssh.generation()&&ssh.isEthernetConnection())try{ssh.execute(ram.cleanup(),null,15000);}catch(Exception ignored){}
        }
    }
    private static String failure(String stderr,String fallback){
        for(String line:stderr.split("\\r?\\n"))
            if(line.matches("PM[0-9]{3}: .{1,550}"))return line;
        return StoreInstaller.nativeFailure(stderr,fallback);
    }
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
        return execute(ssh,binary,action,operation,currentKit,"",progress,record);
    }
    static Result execute(SshClient ssh,TransportProbeBinary.Verified binary,String action,String operation,
                          String currentKit,String confirmedRemovalKit,Consumer<String> progress,Consumer<String> record)throws Exception{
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
            String command=confirmedRemovalKit.isEmpty()?ram.runStoreLifecycle(command(action),pid):ram.runStoreRemoval(pid,confirmedRemovalKit);
            sent=true;reply=ssh.execute(command,null,120000);
            record.accept("Store lifecycle: "+action+"\nExit: "+reply.exitCode()+"\n"+reply.output()+"\n"+reply.stderr());check(ssh,generation);
            if(reply.exitCode()!=0)throw new IOException("Store action stopped: "+failure(reply.stderr(),"completion unknown"));
            Result result=parse(reply.output(),action,operation,currentKit);
            if(!confirmedRemovalKit.isEmpty() && !confirmedRemovalKit.equals(result.kit()))
                throw new IOException("Removal result differs from the verified HU installation.");
            return result;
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
        boolean partial=action.equals("remove") && status.equals("removed_partial_kit") && fields.get("files_removed").matches("[1-8]");
        if(!fields.get("operation").equals(operation)||!fields.get("action").equals(command(action))||
           !(kit.equals(currentKit)||!action.equals("enable")&&StoreBaseline.containsKit(kit))||
           (!partial&&!fields.get("files_removed").equals(action.equals("remove")?"9":"0"))||!fields.get("autostart").equals(action.equals("enable")?"on":"off")||
           !(partial||status.equals("complete")||action.equals("enable")&&status.equals("already_enabled")||action.equals("disable")&&status.equals("already_disabled")))throw new IOException("Uncorrelated lifecycle result");
        if(partial)return new Result(kit,status,"Removed the remaining "+fields.get("files_removed")+" verified Store files.");
        String summary=action.equals("remove")?"Store UI and its four helper files were removed. Operation history and other metadata were retained in the removal archive.":action.equals("enable")?"Store autostart enabled for the next HU boot. Automatic startup is attempted once per HU boot.":"Store autostart disabled. The setting applies after the next HU restart.";
        return new Result(kit,status,summary);
    }
    private static void check(SshClient ssh,long generation)throws IOException{if(Thread.currentThread().isInterrupted()||generation!=ssh.generation()||!ssh.isEthernetConnection())throw new IOException("ENET changed; the store action was not repeated");}
}
