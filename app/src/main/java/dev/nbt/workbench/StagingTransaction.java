package dev.nbt.workbench;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

/** Covers failures between remount/staging and the final installer, including Java-side failures. */
final class StagingTransaction implements AutoCloseable {
    private final SshClient ssh;
    private final String command;
    private final long generation;
    private boolean attempted;
    StagingTransaction(SshClient ssh,String command){this.ssh=ssh;this.command=command;generation=ssh.generation();}
    void begin(String directory)throws Exception{
        StagingTarget.parse(directory,"nbtpm-inspect");
        attempted=true;
        SshClient.Result result=ssh.execute(command,createScript(directory).getBytes(StandardCharsets.US_ASCII),15000);
        requireSuccess(result,"Staging creation");
    }
    // The plugin stage has a different file set; validate with its library before remounting.
    void beginPlugin(String directory)throws Exception{
        StagingTarget.parse(directory,"libNpmManager.so");attempted=true;
        requireSuccess(ssh.execute(command,createScript(directory).getBytes(StandardCharsets.US_ASCII),15000),"Plugin staging creation");
    }
    static String createScript(String directory)throws IOException{
        boolean plugin=directory!=null && directory.contains("/nbtpm-plugin-");
        StagingTarget target=StagingTarget.parse(directory,plugin?"libNpmManager.so":"nbtpm-inspect");
        String path=target.localDirectory();
        return "set -eu\numask 077\n[ \"$(uname -s)\" = QNX ] || exit 40\ncase \"$(uname -n)\" in hu-omap|hu-omap.*) ;; *) exit 41 ;; esac\n"+
            "for p in /fs /fs/sda0 /fs/sda0/opt; do [ -d \"$p\" ] && [ ! -L \"$p\" ] || exit 42; done\n"+
            "[ ! -e '"+path+"' ] && [ ! -L '"+path+"' ] || exit 43\n"+
            "mount -o remount rw /fs/sda0 || true\nmount -o remount,rw /fs/sda0 || true\n"+
            "mkdir '"+path+"'\nchmod 700 '"+path+"'\n";
    }
    static String restoreScript(){
        return "set -eu\n[ \"$(uname -s)\" = QNX ] || exit 40\ncase \"$(uname -n)\" in hu-omap|hu-omap.*) ;; *) exit 41 ;; esac\n"+
            "mount -o remount ro /fs/sda0 || mount -o remount,ro /fs/sda0\necho NBTPM-READONLY-REMOUNT-ACK\n";
    }
    @Override public void close()throws Exception{
        if(!attempted)return;
        if(!ssh.isConnected() || ssh.generation()!=generation || Thread.currentThread().isInterrupted())throw new IOException("ENET/SSH changed: read-only restoration could not be confirmed. Inspect the HU before another install");
        SshClient.Result result=ssh.execute(command,restoreScript().getBytes(StandardCharsets.US_ASCII),15000);
        requireSuccess(result,"Application-volume read-only restoration");
        if(!result.output().trim().equals("NBTPM-READONLY-REMOUNT-ACK"))throw new IOException("Unexpected read-only restoration response; inspect volume state");
    }
    private static void requireSuccess(SshClient.Result result,String phase)throws IOException{
        if(result.exitCode()!=0)throw new IOException(phase+" failed (exit "+result.exitCode()+"). "+result.output()+"\n"+result.stderr());
    }
}
