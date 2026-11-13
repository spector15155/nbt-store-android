package dev.nbt.workbench;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.io.OutputStream;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import com.jcraft.jsch.ChannelSftp;
import com.jcraft.jsch.SftpATTRS;
import com.jcraft.jsch.SftpException;

/** No upload, native execution, file writes, remount, process control or relay calls. */
final class HuReportCollector {
    private static final long MAX_FILE=128L*1024*1024, MAX_TOTAL=256L*1024*1024;
    private static final String[] FIRMWARE=QnxReadCommands.FILES;
    private static final String[][] STATES=QnxReadCommands.STATES;
    private static final ScheduledExecutorService CLOSER=Executors.newSingleThreadScheduledExecutor(r->{Thread t=new Thread(r,"hu-report-deadline");t.setDaemon(true);return t;});
    private HuReportCollector(){}

    static HuDiagnosticReport collect(SshClient ssh,String appVersion,Consumer<String> progress)throws Exception{
        long generation=ssh.generation();
        progress.accept("Identifying QNX node without installing software...");
        SshClient.Result probe=ssh.execute(BootstrapPreflight.NODE_PROBE,null,15000);
        if(probe.exitCode()!=0)throw new IOException("Could not identify the SSH node; no report collected");
        String command=BootstrapPreflight.omapCommand(probe.output());
        String prefix=command.startsWith("on ")?"/net/hu-omap":"";
        boolean remote=QnxReadCommands.throughOmap(command);
        List<String> issues=new ArrayList<>();
        String os="QNX",release="unavailable",machine="unavailable";
        checkSession(ssh,generation);
        try{
            SshClient.Result runtime=ssh.execute(QnxReadCommands.command(remote,QnxReadCommands.Kind.RUNTIME,0),null,15000);
            if(runtime.exitCode()!=0)throw new IOException("runtime_exit_"+runtime.exitCode());
            String[] values=ShellReportReader.frame(runtime.output(),"RUNTIME");
            if(values.length!=4 || !values[0].equals("os=QNX") || !values[1].startsWith("release=") || !values[2].startsWith("machine=") || !values[3].startsWith("processor="))throw new IOException("Unexpected runtime fields");
            String version=values[1].substring(8),hardware=values[2].substring(8),processor=values[3].substring(10);
            if(version.matches("[0-9][A-Za-z0-9._+\\-]{0,63}"))release=version;
            else issues.add("runtime_release_unrecognized");
            if(architecture(hardware))machine=hardware;
            else if(architecture(processor))machine=processor;
            else issues.add("runtime_machine_unrecognized");
        }catch(Exception e){checkSession(ssh,generation);ssh.noteFailure("Runtime identification",e);issues.add("runtime_identification_unavailable_or_unrecognized");}
        checkSession(ssh,generation);
        List<HuDiagnosticReport.FirmwareFile> files=new ArrayList<>();
        Map<String,String> states=new LinkedHashMap<>();
        ChannelSftp channel=null;ScheduledFuture<?> closer=null;boolean sftpConnected=false;String sftpStage="open";
        long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(90);
        long[] total={0};
        try{
            channel=ssh.openReportChannel();
            ChannelSftp captured=channel;
            closer=CLOSER.schedule(captured::disconnect,90,TimeUnit.SECONDS);
            sftpStage="connect";channel.connect(8000);sftpConnected=true;states.put("collection_transport","sftp");states.put("sftp_status","connected");
            for(int i=0;i<FIRMWARE.length;i++){
                checkSession(ssh,generation);
                String path=FIRMWARE[i];progress.accept("Hashing firmware file "+(i+1)+" of 3: "+path.substring(path.lastIndexOf('/')+1));
                try{files.add(hash(channel,prefix,path,deadline,total,ssh,generation));}
                catch(Exception e){checkSession(ssh,generation);ssh.noteFailure("SFTP firmware file "+(i+1),e);files.add(unavailable(path));issues.add("firmware_file_"+(i+1)+"_unavailable_or_changed");}
            }
            progress.accept("Reading installation and recovery marker presence...");
            for(String[] item:STATES){
                checkSession(ssh,generation);
                try{
                    budget(deadline);
                    String state=presence(channel,prefix,item[1]);states.put(item[0],state);
                    if(!state.equals("present") && !state.equals("absent"))issues.add(item[0]+"_"+state);
                }catch(Exception e){checkSession(ssh,generation);ssh.noteFailure("SFTP marker "+item[0],e);states.put(item[0],"unavailable");issues.add(item[0]+"_unavailable");}
            }
        }catch(Exception e){
            checkSession(ssh,generation);states.put("sftp_status",sftpStage+"_failed");ssh.noteFailure("SFTP "+sftpStage,e);if(sftpConnected)issues.add("sftp_collection_unavailable_or_timed_out");
        }finally{if(closer!=null)closer.cancel(false);if(channel!=null)channel.disconnect();}
        checkSession(ssh,generation);
        if(!sftpConnected){
            progress.accept("SFTP unavailable. Reading fixed firmware files over SSH without uploading software...");
            states.put("collection_transport","ssh_exec_fallback");
            states.put("file_metadata_precision","ls_numeric_before_after_time_precision_limited");
            for(int i=0;i<FIRMWARE.length;i++){
                checkSession(ssh,generation);
                try{files.add(ShellReportReader.hash(ssh,remote,i,generation,deadline,total));}
                catch(Exception e){checkSession(ssh,generation);ssh.noteFailure("SSH firmware file "+(i+1),e);files.add(unavailable(FIRMWARE[i]));issues.add("ssh_exec_file_"+(i+1)+"_unavailable_or_changed");}
            }
            try{
                states.putAll(ShellReportReader.states(ssh,remote,deadline));
                for(String[] item:STATES){String value=states.get(item[0]);if(!value.equals("present") && !value.equals("absent"))issues.add(item[0]+"_"+value);}
            }catch(Exception e){checkSession(ssh,generation);ssh.noteFailure("SSH marker states",e);issues.add("ssh_exec_marker_states_unavailable");}
        }
        for(String path:FIRMWARE)if(files.stream().noneMatch(file->file.path().equals(path)))files.add(unavailable(path));
        for(String[] item:STATES)if(!states.containsKey(item[0]))states.put(item[0],"unavailable");
        states.put("application_volume_mode","not_collected_without_native_execution");
        return new HuDiagnosticReport(appVersion,Instant.now().toString(),os,release,machine,files,states,issues,issues.isEmpty());
    }

    private static boolean architecture(String value){return value.matches("(?i)(arm[a-z0-9_.-]{0,32}|aarch64|x86pc|x86_64|i[3-6]86|ppc[a-z0-9_.-]{0,32}|omap[a-z0-9_.-]{0,32})");}
    private static HuDiagnosticReport.FirmwareFile hash(ChannelSftp channel,String prefix,String path,long deadline,long[] total,SshClient ssh,long generation)throws Exception{
        if(!presence(channel,prefix,path).equals("present"))throw new IOException("Firmware path unavailable");
        SftpATTRS before=channel.lstat(prefix+path);
        if(!before.isReg() || before.isLink() || before.getSize()<52 || before.getSize()>MAX_FILE)throw new IOException("Firmware size or type rejected");
        MessageDigest sha=MessageDigest.getInstance("SHA-256");
        ByteArrayOutputStream header=new ByteArrayOutputStream(52);
        long[] count={0};
        channel.get(prefix+path,new OutputStream(){
            public void write(int value)throws IOException{byte[] one={(byte)value};write(one,0,1);}
            public void write(byte[] data,int offset,int length)throws IOException{
                checkSession(ssh,generation);budget(deadline);
                if(length>MAX_FILE-count[0] || length>MAX_TOTAL-total[0])throw new IOException("Firmware read limit exceeded");
                sha.update(data,offset,length);int keep=Math.min(length,52-header.size());if(keep>0)header.write(data,offset,keep);
                count[0]+=length;total[0]+=length;
            }
        });
        budget(deadline);
        if(!presence(channel,prefix,path).equals("present"))throw new IOException("Firmware path changed");
        SftpATTRS after=channel.lstat(prefix+path);
        if(count[0]!=before.getSize() || before.getSize()!=after.getSize() || before.getMTime()!=after.getMTime() || before.getUId()!=after.getUId() || before.getGId()!=after.getGId() || before.getPermissions()!=after.getPermissions())throw new IOException("Firmware metadata changed");
        byte[] elf=header.toByteArray();
        if(elf.length!=52 || elf[0]!=0x7f || elf[1]!='E' || elf[2]!='L' || elf[3]!='F' || elf[4]!=1 || elf[5]!=1 || elf[18]!=40 || elf[19]!=0)throw new IOException("Unexpected firmware ELF architecture");
        return new HuDiagnosticReport.FirmwareFile(path,"ok",count[0],hex(sha.digest()),before.getUId(),before.getGId(),before.getPermissions()&07777,hex(elf));
    }
    private static String presence(ChannelSftp channel,String prefix,String path)throws SftpException{
        String[] parts=path.substring(1).split("/");String current=prefix;
        for(int i=0;i<parts.length;i++){
            current+="/"+parts[i];
            SftpATTRS attrs;
            try{attrs=channel.lstat(current);}catch(SftpException e){if(e.id==ChannelSftp.SSH_FX_NO_SUCH_FILE)return "absent";throw e;}
            if(attrs.isLink())return "unsafe_symlink";
            if(i<parts.length-1 && !attrs.isDir())return "unexpected_type";
        }
        return "present";
    }
    private static HuDiagnosticReport.FirmwareFile unavailable(String path){return new HuDiagnosticReport.FirmwareFile(path,"unavailable",0,"",-1,-1,0,"");}
    private static String hex(byte[] data){StringBuilder out=new StringBuilder();for(byte b:data)out.append(String.format(java.util.Locale.ROOT,"%02x",b&255));return out.toString();}
    private static void budget(long deadline)throws IOException{if(System.nanoTime()>=deadline)throw new IOException("Report collection timed out");}
    private static void checkSession(SshClient ssh,long generation)throws InterruptedIOException{
        if(Thread.currentThread().isInterrupted() || ssh.generation()!=generation)throw new InterruptedIOException("Report collection cancelled or SSH session changed; report discarded");
    }
}
