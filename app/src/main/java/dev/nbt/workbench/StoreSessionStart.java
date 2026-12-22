package dev.nbt.workbench;
import java.io.IOException;
import java.util.Map;
import java.util.function.Consumer;

/** Explicit trial on a new HMI process. Never reinstall files or reset a trial automatically. */
final class StoreSessionStart {
    static String start(SshClient ssh,TransportProbeBinary.Verified binary,String kit,String operation,Consumer<String> progress,Consumer<String> record)throws Exception{
        return start(ssh,binary,kit,operation,progress,record,false);
    }
    static String start(SshClient ssh,TransportProbeBinary.Verified binary,String kit,String operation,Consumer<String> progress,Consumer<String> record,boolean restart)throws Exception{
        ssh.requireWiredInstall();long generation=ssh.generation();
        SshClient.Result node=ssh.execute(BootstrapPreflight.NODE_PROBE,null,15000);if(node.exitCode()!=0)throw new IOException("Cannot identify QNX node");
        boolean remote=QnxReadCommands.throughOmap(BootstrapPreflight.omapCommand(node.output()));
        SshClient.Result process=ssh.execute(QnxReadCommands.command(remote,QnxReadCommands.Kind.HMI_PROCESS,0),null,15000);
        if(process.exitCode()!=0)throw new IOException("Cannot identify HMI");int pid=StoreInstaller.pid(process.output());
        StoreInstaller.memory(ssh,remote,"before manual start",record);
        TransportRamTarget ram=new TransportRamTarget(operation,remote,binary.sha256(),binary.bytes().length);boolean claimed=false,sent=false;SshClient.Result result=null;
        try{
            claimed=true;SshClient.Result claim=ssh.execute(ram.create(),null,15000);if(claim.exitCode()!=0 || !claim.output().trim().equals("NBTPM-RAM-CLAIMED-1"))throw new IOException("Manual start RAM claim failed");
            ssh.uploadTransportProbe(binary.bytes(),ram);check(ssh,generation);progress.accept(restart?"Restarting Store. Keep ENET connected.":"Checking the exact installed kit and a new inactive HMI session, then requesting one manual trial...");
            sent=true;result=ssh.execute(restart?ram.runStoreRestart(pid):ram.runStoreStart(pid),null,120000);record.accept("Manual store start\nExit: "+result.exitCode()+"\n"+result.output()+"\n"+result.stderr());check(ssh,generation);
            if(result.exitCode()!=0)throw new IOException("Manual start completion unknown; no retry");Map<String,String> fields=parse(result.output(),kit);
            if(!fields.get("status").equals("complete"))throw new IOException("Manual start stopped: "+StoreInstaller.nativeFailure(result.stderr(),fields.get("stage")+" / "+fields.get("status")));
            if(restart)return "Store restart acknowledged.";
            return "Manual trial acknowledged. Open the store in iDrive. Autostart is off. No files were installed. This HMI session cannot be retried; save the session log if the UI fails.";
        }finally{
            if(claimed && generation==ssh.generation() && ssh.isEthernetConnection() && (!sent || result!=null && result.exitCode()>=0 && result.exitCode()<=255))
                try{SshClient.Result cleanup=ssh.execute(ram.cleanup(),null,15000);record.accept("Manual start RAM cleanup exit: "+cleanup.exitCode());}catch(Exception error){record.accept("Manual start RAM cleanup unconfirmed: "+error.getMessage());}
            if(result!=null && ssh.generation()==generation && ssh.isEthernetConnection())StoreInstaller.memory(ssh,remote,"after manual start",record);
        }
    }
    static Map<String,String> parse(String raw,String kit)throws IOException{
        if(raw==null || raw.length()>10000 || !kit.matches("[0-9a-f]{64}"))throw new IOException("Invalid manual-start result");
        String text=raw.replace("\r\n","\n");String extra="kit_digest="+kit+"\nfresh_install=0\nfiles_installed=0\n";
        if(!text.startsWith("NBTPM-STORE-START-1\n") || !text.trim().endsWith("END-NBTPM-STORE-START") || text.indexOf(extra)<0 || text.indexOf(extra)!=text.lastIndexOf(extra))throw new IOException("Wrong manual-start kit or action declaration");
        text=text.replace("NBTPM-STORE-START-1\n","NBTPM-MANUAL-REGISTERED-1\n").replace("END-NBTPM-STORE-START","END-NBTPM-MANUAL-REGISTERED").replace(extra,"");return RegisteredStoreStart.parse(text);
    }
    private static void check(SshClient ssh,long generation)throws IOException{if(Thread.currentThread().isInterrupted() || ssh.generation()!=generation || !ssh.isEthernetConnection())throw new IOException("ENET changed; manual start was not repeated");}
}
