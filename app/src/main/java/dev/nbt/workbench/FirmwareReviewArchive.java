package dev.nbt.workbench;

import java.io.ByteArrayOutputStream;
import java.io.FilterOutputStream;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** Exports three fixed regular firmware files for offline review. Never executes or installs them. */
final class FirmwareReviewArchive {
    static final long MAX_TOTAL=256L*1024*1024;
    private FirmwareReviewArchive() {}

    static String write(SshClient ssh,long generation,OutputStream destination,String version,
                        Consumer<String> progress)throws Exception {
        long deadline=System.nanoTime()+TimeUnit.MINUTES.toNanos(3);
        check(ssh,generation,deadline);
        SshClient.Result node=ssh.execute(BootstrapPreflight.NODE_PROBE,null,timeout(deadline,15000));
        if(node.exitCode()!=0)throw new IOException("Could not identify the SSH node");
        boolean remote=QnxReadCommands.throughOmap(BootstrapPreflight.omapCommand(node.output()));
        check(ssh,generation,deadline);
        List<HuDiagnosticReport.FirmwareFile> files=new ArrayList<>();
        long[] total={0};
        StringBuilder entries=new StringBuilder("[");
        // The caller owns its document stream. Close the ZIP compressor on both success and failure.
        try(ZipOutputStream zip=new ZipOutputStream(new FilterOutputStream(destination){
            @Override public void close()throws IOException{flush();}
        },StandardCharsets.UTF_8)){
            zip.setLevel(1);
            for(int index=0;index<QnxReadCommands.FILES.length;index++){
                check(ssh,generation,deadline);
                String path=QnxReadCommands.FILES[index];
                String name=path.substring(path.lastIndexOf('/')+1);
                progress.accept("Exporting firmware "+(index+1)+" / 3: "+name+" (read-only)...");
                ShellReportReader.Metadata before=metadata(ssh,remote,index,deadline);
                if(before.uid()!=0 || (before.mode()&07002)!=0)throw new IOException("Unexpected firmware owner/permissions: "+name);
                if(before.size()>MAX_TOTAL-total[0])throw new IOException("Firmware archive exceeds total read limit");
                MessageDigest digest=MessageDigest.getInstance("SHA-256");
                ByteArrayOutputStream header=new ByteArrayOutputStream(52);
                long[] count={0};
                ZipEntry entry=new ZipEntry("firmware/"+name);entry.setTime(0);zip.putNextEntry(entry);
                SshClient.Result read=ssh.streamRead(QnxReadCommands.command(remote,QnxReadCommands.Kind.FILE,index),new OutputStream(){
                    @Override public void write(int value)throws IOException{write(new byte[]{(byte)value},0,1);}
                    @Override public void write(byte[] bytes,int offset,int length)throws IOException{
                        check(ssh,generation,deadline);
                        if(length>before.size()-count[0] || length>MAX_TOTAL-total[0])throw new IOException("Firmware stream exceeded declared bounds");
                        digest.update(bytes,offset,length);
                        int keep=Math.min(length,52-header.size());if(keep>0)header.write(bytes,offset,keep);
                        zip.write(bytes,offset,length);count[0]+=length;total[0]+=length;
                    }
                },before.size(),timeout(deadline,90000));
                if(read.exitCode()!=0)throw new IOException("Firmware read failed: "+name+" (exit "+read.exitCode()+")");
                check(ssh,generation,deadline);
                ShellReportReader.Metadata after=metadata(ssh,remote,index,deadline);
                if(count[0]!=before.size() || !before.equals(after))throw new IOException("Firmware changed during export: "+name);
                byte[] elf=header.toByteArray();
                if(elf.length!=52 || elf[0]!=127 || elf[1]!='E' || elf[2]!='L' || elf[3]!='F' || elf[4]!=1 || elf[5]!=1 || elf[18]!=40 || elf[19]!=0)
                    throw new IOException("Unexpected firmware ELF architecture: "+name);
                zip.closeEntry();
                files.add(new HuDiagnosticReport.FirmwareFile(path,"ok",count[0],hex(digest.digest()),before.uid(),before.gid(),before.mode(),hex(elf)));
                if(index>0)entries.append(',');entries.append('"').append(entry.getName()).append('"');
            }
            check(ssh,generation,deadline);
            HuDiagnosticReport report=new HuDiagnosticReport(version,Instant.now().toString(),"QNX","unavailable","armle",files,
                    Map.of("collection_transport","ssh_exec_firmware_export","file_metadata_precision","ls_numeric_before_after_time_precision_limited",
                            "snapshot_atomic","false","route",remote?"hu-omap via hu-jacinto":"hu-omap"),List.of(),true);
            String manifest="{\"schema\":\"NBTPM-FIRMWARE-REVIEW-1\",\"archive_complete\":true,\"native_compatibility_verified\":false,"
                    +"\"recovery_verified\":false,\"archive_files\":"+entries+"]"+",\"hu_report\":"+report.json()+"}";
            // Written last, only after all three bounded reads and metadata checks succeeded.
            ZipEntry review=new ZipEntry("review.json");review.setTime(0);zip.putNextEntry(review);
            zip.write(manifest.getBytes(StandardCharsets.UTF_8));zip.closeEntry();zip.finish();zip.flush();
            return "Firmware review ZIP saved: 3 files, "+total[0]+" uncompressed bytes.\nFingerprint: "+report.fingerprint()+
                    "\nFor offline compatibility review only. Nothing was installed, activated or sent automatically. Native startup remains restricted.";
        }
    }
    private static ShellReportReader.Metadata metadata(SshClient ssh,boolean remote,int index,long deadline)throws Exception{
        SshClient.Result result=ssh.execute(QnxReadCommands.command(remote,QnxReadCommands.Kind.METADATA,index),null,timeout(deadline,15000));
        if(result.exitCode()!=0)throw new IOException("Firmware metadata unavailable (exit "+result.exitCode()+")");
        return ShellReportReader.metadata(result.output(),QnxReadCommands.FILES[index]);
    }
    private static void check(SshClient ssh,long generation,long deadline)throws InterruptedIOException{
        if(Thread.currentThread().isInterrupted() || generation!=ssh.generation() || !ssh.isEthernetConnection())
            throw new InterruptedIOException("ENET SSH session changed; export stopped without retry");
        if(System.nanoTime()>=deadline)throw new InterruptedIOException("Firmware export deadline reached");
    }
    private static int timeout(long deadline,int max)throws IOException{
        long remaining=TimeUnit.NANOSECONDS.toMillis(deadline-System.nanoTime());
        if(remaining<1)throw new IOException("Firmware export deadline reached");
        return (int)Math.min(remaining,max);
    }
    private static String hex(byte[] bytes){
        StringBuilder text=new StringBuilder();for(byte value:bytes)text.append(String.format(java.util.Locale.ROOT,"%02x",value&255));return text.toString();
    }
}
