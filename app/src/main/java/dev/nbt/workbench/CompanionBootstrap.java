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
    private CompanionBootstrap(){}
    static BluetoothCompanion.Lease install(Context context,SshClient ssh,Consumer<String> progress)throws Exception{
        progress.accept("Installing \u00b7 2% \u00b7 1/4 Checking agent");
        BluetoothCompanion.prepareListening(context);
        boolean ready=false;
        try{
            BluetoothCompanion.Lease lease=enroll(context,ssh,progress);ready=true;return lease;
        }finally{if(!ready)BluetoothCompanion.stopListening();}
    }
    private static BluetoothCompanion.Lease enroll(Context context,SshClient ssh,Consumer<String> progress)throws Exception{
        ssh.requireWiredInstall();long generation=ssh.generation();
        CompanionCredentials.Identity identity=CompanionCredentials.createPersistent(context);
        CompanionAgentAsset.Verified agent=CompanionAgentAsset.load(NativeRelease.open("companion/agent.bin"),NativeRelease.open("companion/metadata.properties"));
        SshClient.Result node=ssh.execute(BootstrapPreflight.NODE_PROBE,null,15000);
        if(node.exitCode()!=0)throw new IOException("Cannot identify SSH node");
        boolean remote=QnxReadCommands.throughOmap(BootstrapPreflight.omapCommand(node.output()));
        check(ssh,generation);
        SshClient.Result details=ssh.execute(CompanionRamTarget.installedControl(remote,"details"),null,15000);
        if(details.exitCode()==0){
            String installed=HuOverview.parse(details.output()).agentVersion();
            java.util.Properties metadata=new java.util.Properties();
            try(java.io.InputStream input=NativeRelease.open("companion/metadata.properties")){metadata.load(input);}
            HuOverview.Version version=HuOverview.compare(installed,metadata.getProperty("version"));
            if(version==HuOverview.Version.NEWER)throw new IOException("A newer agent is installed. Update the phone app.");
            if(version==HuOverview.Version.UNKNOWN)throw new IOException("Cannot verify agent version. Refresh HU details.");
        }else if(details.exitCode()!=52){
            throw new IOException("Cannot verify installed agent: "+details.stderr());
        }
        String session=ManagerSetup.newOperation();byte[] certificate=identity.certificatePem.getBytes(StandardCharsets.US_ASCII);
        CompanionRamTarget binary=new CompanionRamTarget(session,remote,"agent",agent.sha256(),agent.bytes().length);
        CompanionRamTarget enrollment=new CompanionRamTarget(session,remote,"client.pem",CompanionAgentAsset.hex(MessageDigest.getInstance("SHA-256").digest(certificate)),certificate.length);
        progress.accept("Installing \u00b7 15% \u00b7 2/4 Sending agent");
        for(CompanionRamTarget target:new CompanionRamTarget[]{binary,enrollment}){
            check(ssh,generation);SshClient.Result claim=ssh.execute(target.create(),null,15000);
            if(claim.exitCode()!=0 || !claim.output().trim().equals("NBTPM-BT-FILE-READY"))throw new IOException("Private RAM claim failed; agent not started");
            if(target==enrollment)progress.accept("Installing \u00b7 65% \u00b7 2/4 Sending certificate");
            ssh.uploadCompanionPayload(target==binary?agent.bytes():certificate,target);
        }
        check(ssh,generation);
        progress.accept("Installing \u00b7 75% \u00b7 3/4 Starting agent");
        boolean installedUploadCanBeCleaned=false;
        try{
        SshClient.Result start=ssh.execute(binary.install(identity.certificateSha256),null,65000);
        if(start.exitCode()==1){
            for(String reason:start.stderr().split("\\r?\\n")){
                if(reason.startsWith("Temporary companion failed: BT011: ")){
                    installedUploadCanBeCleaned=true;
                    throw new IOException(reason.substring("Temporary companion failed: ".length()));
                }
            }
        }
        if(start.exitCode()!=0 || !start.output().matches("NBTPM-BT-START-1\\r?\\n[0-9a-f]{32}\\r?\\n[1-9][0-9]*\\r?\\n0\\r?\\nEND-NBTPM-BT-START\\r?\\n?"))
            throw new IOException("Agent start was not confirmed. It was not retried; inspect the ENET session log.");
        installedUploadCanBeCleaned=true;
        progress.accept("Installing \u00b7 90% \u00b7 4/4 Checking startup");
        String actualSession=start.output().replace("\r\n","\n").split("\n")[1];
        CompanionRamTarget reader=actualSession.equals(session)?binary:new CompanionRamTarget(actualSession,remote,"agent",agent.sha256(),agent.bytes().length);
        long deadline=System.nanoTime()+java.util.concurrent.TimeUnit.SECONDS.toNanos(45);
        while(System.nanoTime()<deadline){
            check(ssh,generation);SshClient.Result state=ssh.execute(reader.readLease(),null,5000);
            if(state.exitCode()!=0)throw new IOException("Cannot read Bluetooth agent state");
            if(!state.output().trim().equals("NBTPM-BT-PENDING")){
                String[] fields=state.output().replace("\r\n","\n").split("\n");
                if(fields.length!=6 || !fields[0].equals("NBTPM-BT-LEASE-1") || !fields[1].equals(actualSession) || !fields[2].matches("[1-9][0-9]*") || !fields[3].matches("[0-9]{1,4}"))throw new IOException("Unrecognized agent state");
                if(fields[4].equals("failed") || fields[4].equals("stopped"))throw new IOException("Bluetooth agent: "+fields[5]);
                if(fields[4].equals("starting")){Thread.sleep(200);continue;}
                if(!fields[4].equals("waiting")&&!fields[4].equals("connected"))throw new IOException("Unexpected agent state: "+fields[4]);
                if(Integer.parseInt(fields[3])!=0)throw new IOException("Unexpected lease duration");
                SshClient.Result publicCertificate=ssh.execute(reader.readCertificate(),null,5000);
                if(publicCertificate.exitCode()!=0)throw new IOException("Cannot read HU public certificate");
                X509Certificate server=(X509Certificate)CertificateFactory.getInstance("X.509").generateCertificate(new ByteArrayInputStream(publicCertificate.output().getBytes(StandardCharsets.US_ASCII)));
                server.checkValidity();server.verify(server.getPublicKey());
                String pin=CompanionAgentAsset.hex(MessageDigest.getInstance("SHA-256").digest(server.getEncoded()));
                check(ssh,generation);
                try{ssh.execute(reader.readLog(),null,5000);}catch(Exception ignored){}
                return new BluetoothCompanion.Lease(actualSession,pin,0);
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
