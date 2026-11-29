package dev.nbt.workbench;

import android.content.Context;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.util.function.Consumer;

/** Explicit enrollment over remembered-key ENET SSH. Only public certificates leave the phone. */
final class CompanionBootstrap {
    static final int LEASE_SECONDS=1200;
    private CompanionBootstrap(){}
    static BluetoothCompanion.Lease start(Context context,SshClient ssh,Consumer<String> progress)throws Exception{
        return start(context,ssh,progress,false);
    }
    static BluetoothCompanion.Lease install(Context context,SshClient ssh,Consumer<String> progress)throws Exception{
        long generation=ssh.generation();
        try{return start(context,ssh,progress,true);}
        catch(AgentUpdateRequired old){
            check(ssh,generation);
            CompanionClient.AgentState previous=InstalledAgentControl.execute(ssh,"status");
            if(!previous.installed())throw new IOException("The installed agent changed. Check its status before trying again.");
            progress.accept("Updating the older Bluetooth agent enrolled to this phone...");
            check(ssh,generation);
            InstalledAgentControl.execute(ssh,"remove");
            check(ssh,generation);
            BluetoothCompanion.Lease lease=start(context,ssh,progress,true);
            if(previous.autostart()){
                try{check(ssh,generation);InstalledAgentControl.execute(ssh,"enable");}
                catch(Exception failure){progress.accept("Agent updated. Enable Agent autostart again: "+failure.getMessage());}
            }
            return lease;
        }
    }
    private static final class AgentUpdateRequired extends IOException{}
    private static BluetoothCompanion.Lease start(Context context,SshClient ssh,Consumer<String> progress,boolean installed)throws Exception{
        BluetoothCompanion.prepareListening(context);
        boolean ready=false;
        try{
            BluetoothCompanion.Lease lease=enroll(context,ssh,progress,installed);ready=true;return lease;
        }finally{if(!ready)BluetoothCompanion.stopListening();}
    }
    private static BluetoothCompanion.Lease enroll(Context context,SshClient ssh,Consumer<String> progress,boolean installed)throws Exception{
        ssh.requireWiredInstall();long generation=ssh.generation();
        CompanionCredentials.Identity identity=installed?CompanionCredentials.createPersistent(context):CompanionCredentials.create(context);
        CompanionAgentAsset.Verified agent=CompanionAgentAsset.load(context.getAssets().open("companion/agent.bin"),context.getAssets().open("companion/metadata.properties"));
        SshClient.Result node=ssh.execute(BootstrapPreflight.NODE_PROBE,null,15000);
        if(node.exitCode()!=0)throw new IOException("Cannot identify SSH node");
        boolean remote=QnxReadCommands.throughOmap(BootstrapPreflight.omapCommand(node.output()));
        String session=ManagerSetup.newOperation();byte[] certificate=identity.certificatePem.getBytes(StandardCharsets.US_ASCII);
        CompanionRamTarget binary=new CompanionRamTarget(session,remote,"agent",agent.sha256(),agent.bytes().length);
        CompanionRamTarget enrollment=new CompanionRamTarget(session,remote,"client.pem",CompanionAgentAsset.hex(MessageDigest.getInstance("SHA-256").digest(certificate)),certificate.length);
        if(!installed){SshClient.Result available=ssh.execute(binary.preflight(),null,15000);
        if(available.exitCode()!=0 || !available.output().trim().equals("NBTPM-BT-RAM-AVAILABLE"))throw new IOException("A previous Bluetooth agent RAM payload is retained or RAM could not be checked. Restart the HU normally before another debug session; no new payload was uploaded.");}
        progress.accept("Transferring the Bluetooth agent to HU RAM...");
        for(CompanionRamTarget target:new CompanionRamTarget[]{binary,enrollment}){
            check(ssh,generation);SshClient.Result claim=ssh.execute(target.create(),null,15000);
            if(claim.exitCode()!=0 || !claim.output().trim().equals("NBTPM-BT-FILE-READY"))throw new IOException("Private RAM claim failed; agent not started");
            ssh.uploadCompanionPayload(target==binary?agent.bytes():certificate,target);
        }
        check(ssh,generation);long started=System.currentTimeMillis();
        progress.accept(installed?"Installing the Bluetooth agent and remembering this phone. Autostart is a separate setting.":"Starting the 20-minute agent. Android Auto may stay connected. Pair the phone with the HU in Android Bluetooth settings.");
        boolean installedUploadCanBeCleaned=false;
        try{
        int seconds=installed?0:LEASE_SECONDS;
        SshClient.Result start=ssh.execute(installed?binary.install(identity.certificateSha256):binary.start(identity.certificateSha256,LEASE_SECONDS),null,30000);
        String sessionPattern=installed?"[0-9a-f]{32}":session;
        if(installed && start.exitCode()==1 && start.stderr().trim().equals("Temporary companion failed: BT012: The enrolled phone matches and the installed agent needs an update")){
            installedUploadCanBeCleaned=true;
            throw new AgentUpdateRequired();
        }
        if(start.exitCode()!=0 && start.stderr().contains("BT011: An agent enrolled to a different phone")){
            installedUploadCanBeCleaned=true;
            throw new IOException("The agent is enrolled to a different phone. Use Remove Bluetooth agent to replace that enrollment.");
        }
        if(start.exitCode()!=0 || !start.output().matches("NBTPM-BT-START-1\\r?\\n"+sessionPattern+"\\r?\\n[1-9][0-9]*\\r?\\n"+seconds+"\\r?\\nEND-NBTPM-BT-START\\r?\\n?"))
            throw new IOException("Agent start was not confirmed. It was not retried; inspect the ENET session log.");
        installedUploadCanBeCleaned=installed;
        String actualSession=start.output().replace("\r\n","\n").split("\n")[1];
        CompanionRamTarget reader=actualSession.equals(session)?binary:new CompanionRamTarget(actualSession,remote,"agent",agent.sha256(),agent.bytes().length);
        long deadline=System.nanoTime()+java.util.concurrent.TimeUnit.SECONDS.toNanos(installed?45:20);
        while(System.nanoTime()<deadline){
            check(ssh,generation);SshClient.Result state=ssh.execute(reader.readLease(),null,5000);
            if(state.exitCode()!=0)throw new IOException("Cannot read Bluetooth agent state");
            if(!state.output().trim().equals("NBTPM-BT-PENDING")){
                String[] fields=state.output().replace("\r\n","\n").split("\n");
                if(fields.length!=6 || !fields[0].equals("NBTPM-BT-LEASE-1") || !fields[1].equals(actualSession) || !fields[2].matches("[1-9][0-9]*") || !fields[3].matches("[0-9]{1,4}"))throw new IOException("Unrecognized agent state");
                if(fields[4].equals("failed") || fields[4].equals("stopped"))throw new IOException("Bluetooth agent: "+fields[5]);
                if(installed&&fields[4].equals("starting")){Thread.sleep(200);continue;}
                if(!fields[4].equals("waiting")&&!(installed&&fields[4].equals("connected")))throw new IOException("Unexpected agent state: "+fields[4]);
                if(Integer.parseInt(fields[3])!=seconds)throw new IOException("Unexpected lease duration");
                SshClient.Result publicCertificate=ssh.execute(reader.readCertificate(),null,5000);
                if(publicCertificate.exitCode()!=0)throw new IOException("Cannot read HU public certificate");
                X509Certificate server=(X509Certificate)CertificateFactory.getInstance("X.509").generateCertificate(new ByteArrayInputStream(publicCertificate.output().getBytes(StandardCharsets.US_ASCII)));
                server.checkValidity();server.verify(server.getPublicKey());
                String pin=CompanionAgentAsset.hex(MessageDigest.getInstance("SHA-256").digest(server.getEncoded()));
                check(ssh,generation);
                try{ssh.execute(reader.readLog(),null,5000);}catch(Exception ignored){}
                return new BluetoothCompanion.Lease(actualSession,pin,installed?0:started+LEASE_SECONDS*1000L);
            }
            Thread.sleep(200);
        }
        throw new IOException("Agent readiness timed out. No restart was sent; reconnect over ENET to inspect its log.");
        }catch(Exception failure){
            // The normal SSH observer records this bounded diagnostic in the
            // phone session log. Never launch or retry while collecting it.
            if(!Thread.currentThread().isInterrupted() && ssh.generation()==generation && ssh.isEthernetConnection())
                try{ssh.execute(binary.readLog(),null,5000);}catch(Exception diagnostic){failure.addSuppressed(diagnostic);}
            throw failure;
        }finally{
            if(installedUploadCanBeCleaned && !Thread.currentThread().isInterrupted()
                    && ssh.generation()==generation && ssh.isEthernetConnection()){
                boolean incomplete=false;
                for(CompanionRamTarget upload:new CompanionRamTarget[]{enrollment,binary}){
                    try{check(ssh,generation);incomplete|=ssh.execute(upload.cleanup(),null,5000).exitCode()!=0;}
                    catch(Exception ignored){incomplete=true;}
                }
                if(incomplete)progress.accept("Agent installed; temporary upload cleanup was incomplete.");
            }
        }
    }
    private static void check(SshClient ssh,long generation)throws IOException{
        if(Thread.currentThread().isInterrupted() || ssh.generation()!=generation || !ssh.isEthernetConnection())throw new IOException("ENET changed; Bluetooth agent start was not repeated");
    }
}
