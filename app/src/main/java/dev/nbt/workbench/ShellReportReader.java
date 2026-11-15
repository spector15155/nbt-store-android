package dev.nbt.workbench;

import java.io.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.TimeUnit;

/** SFTP-free fallback: metadata and bytes from fixed paths, without uploading a helper. */
final class ShellReportReader {
    private static final long MAX_FILE=128L*1024*1024,MAX_TOTAL=256L*1024*1024;
    private ShellReportReader(){}
    record Metadata(long size,int uid,int gid,int mode,String line){}
    static Metadata metadata(String response,String path)throws IOException{
        return metadata(response,path,52,MAX_FILE);
    }
    static Metadata metadata(String response,String path,long minimum,long maximum)throws IOException{
        if(minimum<0 || maximum<minimum || maximum>MAX_FILE)throw new IOException("Invalid metadata size policy");
        String[] lines=frame(response,"FILE");if(lines.length!=1)throw new IOException("Unexpected metadata record count");
        String[] fields=lines[0].trim().split("\\s+");
        if(fields.length<9 || !fields[0].matches("-[r-][w-][xsS-][r-][w-][xsS-][r-][w-][xtT-]") || !fields[fields.length-1].equals(path))throw new IOException("Unexpected file metadata type/path");
        try{
            if(!fields[1].matches("[0-9]{1,10}") || Long.parseLong(fields[1])<1)throw new IOException("Invalid link count");
            if(!fields[2].matches("[0-9]{1,10}") || !fields[3].matches("[0-9]{1,10}") || !fields[4].matches("[0-9]{1,12}"))throw new IOException("Metadata must be numeric");
            long size=Long.parseLong(fields[4]);int uid=Integer.parseInt(fields[2]),gid=Integer.parseInt(fields[3]);
            if(size<minimum || size>maximum)throw new IOException("File size refused");
            int mode=0;for(int i=1;i<10;i++){char c=fields[0].charAt(i);if(c!='-' && c!='S' && c!='T')mode|=1<<(9-i);}
            if(fields[0].charAt(3)=='s'||fields[0].charAt(3)=='S')mode|=04000;
            if(fields[0].charAt(6)=='s'||fields[0].charAt(6)=='S')mode|=02000;
            if(fields[0].charAt(9)=='t'||fields[0].charAt(9)=='T')mode|=01000;
            return new Metadata(size,uid,gid,mode,lines[0]);
        }catch(NumberFormatException e){throw new IOException("Invalid numeric metadata",e);}
    }
    static HuDiagnosticReport.FirmwareFile hash(SshClient ssh,boolean remote,int index,long generation,long deadline,long[] total)throws Exception{
        check(ssh,generation);String path=QnxReadCommands.FILES[index];
        Metadata before=readMetadata(ssh,remote,index,deadline);
        if(before.size()>MAX_TOTAL-total[0])throw new IOException("Total firmware read limit exceeded");
        MessageDigest digest=MessageDigest.getInstance("SHA-256");ByteArrayOutputStream header=new ByteArrayOutputStream(52);long[] count={0};
        OutputStream sink=new OutputStream(){
            public void write(int value)throws IOException{write(new byte[]{(byte)value},0,1);}
            public void write(byte[] data,int offset,int length)throws IOException{
                check(ssh,generation);timeout(deadline);
                if(length>before.size()-count[0] || length>MAX_TOTAL-total[0])throw new IOException("Firmware stream exceeded declared bounds");
                digest.update(data,offset,length);int keep=Math.min(length,52-header.size());if(keep>0)header.write(data,offset,keep);
                count[0]+=length;total[0]+=length;
            }
        };
        SshClient.Result result=ssh.streamRead(QnxReadCommands.command(remote,QnxReadCommands.Kind.FILE,index),sink,MAX_FILE,timeout(deadline));
        if(result.exitCode()!=0)throw new IOException("firmware_read_exit_"+result.exitCode());
        check(ssh,generation);Metadata after=readMetadata(ssh,remote,index,deadline);
        if(count[0]!=before.size() || !before.equals(after))throw new IOException("Firmware metadata changed");
        byte[] elf=header.toByteArray();
        if(elf.length!=52 || elf[0]!=127 || elf[1]!='E' || elf[2]!='L' || elf[3]!='F' || elf[4]!=1 || elf[5]!=1 || elf[18]!=40 || elf[19]!=0)throw new IOException("Unexpected firmware ELF architecture");
        return new HuDiagnosticReport.FirmwareFile(path,"ok",count[0],hex(digest.digest()),before.uid(),before.gid(),before.mode(),hex(elf));
    }
    private static Metadata readMetadata(SshClient ssh,boolean remote,int index,long deadline)throws Exception{
        SshClient.Result result=ssh.execute(QnxReadCommands.command(remote,QnxReadCommands.Kind.METADATA,index),null,Math.min(15000,timeout(deadline)));
        if(result.exitCode()!=0)throw new IOException("metadata_exit_"+result.exitCode());
        return metadata(result.output(),QnxReadCommands.FILES[index]);
    }
    static Map<String,String> states(SshClient ssh,boolean remote,long deadline)throws Exception{
        SshClient.Result result=ssh.execute(QnxReadCommands.command(remote,QnxReadCommands.Kind.STATES,0),null,Math.min(15000,timeout(deadline)));
        if(result.exitCode()!=0)throw new IOException("states_exit_"+result.exitCode());
        String[] lines=frame(result.output(),"STATES");if(lines.length!=QnxReadCommands.STATES.length)throw new IOException("Incomplete marker states");
        Map<String,String> states=new LinkedHashMap<>();
        for(int i=0;i<lines.length;i++){
            String[] pair=lines[i].split("=",-1);
            if(pair.length!=2 || !pair[0].equals(QnxReadCommands.STATES[i][0]) || !pair[1].matches("present|absent|unsafe_symlink|unexpected_type|unavailable"))throw new IOException("Unexpected marker state");
            states.put(pair[0],pair[1]);
        }
        return states;
    }
    static String[] frame(String response,String type)throws IOException{
        String[] lines=response.trim().split("\\r?\\n",-1);
        if(lines.length<2 || !lines[0].equals("NBTPM-"+type+"-1") || !lines[lines.length-1].equals("END-NBTPM-"+type))throw new IOException("Unexpected diagnostic frame");
        return Arrays.copyOfRange(lines,1,lines.length-1);
    }
    private static int timeout(long deadline)throws IOException{
        long left=TimeUnit.NANOSECONDS.toMillis(deadline-System.nanoTime());if(left<1)throw new IOException("Report deadline reached");return (int)Math.min(left,90000);
    }
    private static void check(SshClient ssh,long generation)throws InterruptedIOException{if(Thread.currentThread().isInterrupted() || generation!=ssh.generation())throw new InterruptedIOException("SSH session changed; report discarded");}
    private static String hex(byte[] bytes){StringBuilder text=new StringBuilder();for(byte value:bytes)text.append(String.format(Locale.ROOT,"%02x",value&255));return text.toString();}
}
