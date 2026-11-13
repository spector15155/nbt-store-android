package dev.nbt.workbench;

import com.jcraft.jsch.ChannelSftp;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/** Minimal same-package SSH fake for the report collector; never opens a socket. */
final class SshClient {
    private final String scenario;
    private final String node;
    final List<String> commands = new ArrayList<>();
    final List<String> inputs = new ArrayList<>();
    long generation;
    FakeChannelSftp channel;

    SshClient(String scenario, String node) {
        this.scenario = scenario;
        this.node = node;
    }

    long generation() { return generation; }

    final List<String> streamedPaths=new ArrayList<>();
    private final java.util.Map<Integer,Integer> metadataCalls=new java.util.HashMap<>();
    void noteFailure(String phase,Exception error){}
    Result execute(String command,byte[] stdin,int timeoutMillis){
        commands.add(command);inputs.add(stdin==null?"":new String(stdin,StandardCharsets.US_ASCII));
        if(command.equals(BootstrapPreflight.NODE_PROBE))return new Result(0,"QNX\n"+node+"\n");
        boolean remote=node.equals("hu-jacinto");
        if(command.equals(QnxReadCommands.command(remote,QnxReadCommands.Kind.RUNTIME,0))){
            String release=scenario.equals("runtimeSecret")?"VIN-9f8180 PRIVATE-MARKER":"7.1.0";
            String machine=scenario.equals("runtimeHardware")?"TI OMAP custom board":"armv7";
            return new Result(0,"NBTPM-RUNTIME-1\nos=QNX\nrelease="+release+"\nmachine="+machine+"\nprocessor=arm\nEND-NBTPM-RUNTIME\n",scenario.equals("runtimeStderr")?"PRIVATE-WARNING-MARKER":"");
        }
        if(scenario.equals("sftpUnavailable"))return new Result(127,"","PRIVATE-SHELL-ERROR-MARKER");
        for(int index=0;index<3;index++)if(command.equals(QnxReadCommands.command(remote,QnxReadCommands.Kind.METADATA,index))){
            int call=metadataCalls.merge(index,1,Integer::sum);
            if(scenario.equals("shellSymlink") && index==1)return new Result(71,"","");
            String time=scenario.equals("shellChanged") && index==0 && call>1?"10:01":"10:00";
            return new Result(0,"NBTPM-FILE-1\n-rw-r--r-- 1 0 0 64 Nov 13 "+time+" "+QnxReadCommands.FILES[index]+"\nEND-NBTPM-FILE\n");
        }
        if(command.equals(QnxReadCommands.command(remote,QnxReadCommands.Kind.STATES,0))){
            StringBuilder out=new StringBuilder("NBTPM-STATES-1\n");
            for(String[] item:QnxReadCommands.STATES)out.append(item[0]).append("=absent\n");
            return new Result(0,out+"END-NBTPM-STATES\n");
        }
        throw new AssertionError("Unexpected fixture command");
    }
    Result streamRead(String command,java.io.OutputStream output,long limit,int timeoutMillis)throws Exception{
        boolean remote=node.equals("hu-jacinto");
        for(int index=0;index<3;index++)if(command.equals(QnxReadCommands.command(remote,QnxReadCommands.Kind.FILE,index))){
            streamedPaths.add(QnxReadCommands.FILES[index]);
            byte[] payload=FakeChannelSftp.payload(index);
            if(scenario.equals("shellCancel"))generation++;
            if(scenario.equals("shellOversize") && index==0)payload=java.util.Arrays.copyOf(payload,65);
            if(scenario.equals("shellBadElf") && index==0)payload[18]=3;
            output.write(payload);return new Result(0,"");
        }
        throw new AssertionError("Unexpected streamed path");
    }

    ChannelSftp openReportChannel() throws IOException {
        if (scenario.equals("sftpUnavailable") || scenario.startsWith("shell")) throw new IOException("PRIVATE-SFTP-ERROR-MARKER");
        channel = new FakeChannelSftp(this, scenario);
        return channel;
    }

    record Result(int exitCode,String output,String stderr){Result(int code,String output){this(code,output,"");}}
}
