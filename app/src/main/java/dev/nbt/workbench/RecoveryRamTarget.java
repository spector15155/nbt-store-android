package dev.nbt.workbench;

import java.io.IOException;

/** Two flat /dev/shmem objects only. No directory, flash staging, remount, glob or recursive removal. */
record RecoveryRamTarget(String operation,boolean remote,String sha256,int size,String payloadName){
    RecoveryRamTarget(String operation,boolean remote,String sha256,int size){this(operation,remote,sha256,size,null);}
    RecoveryRamTarget{
        if(operation==null || !operation.matches("[0-9a-f]{32}") || sha256==null || !sha256.matches("[0-9a-f]{64}") || size<(payloadName==null?52:1) || size>1024*1024)
            throw new IllegalArgumentException("Invalid diagnostic RAM target");
        if(payloadName!=null && !java.util.Set.of("bootstrap.npm","nbtpm","nbtpm-inspect","nbtpm-boot-guard","libNpmManager.so","NpmManager.manifest","NpmManager.xml","NpmManager_ALL_Texts.zip","NpmManager_ALL_Images.zip").contains(payloadName))throw new IllegalArgumentException("Invalid store payload name");
    }
    String path(){return payloadName==null?"/dev/shmem/nbtpm-probe-"+operation:"/dev/shmem/npm-"+operation+"-"+payloadName;}
    String claim(){return path()+".claim";}
    private String identity(){return "NBTPM-PROBE-1 "+operation+" "+sha256+" "+size;}
    private String prefix(String phase){return "set -eu\nram_phase=environment\n"+
            "trap 'ram_status=$?; if [ \"$ram_status\" -ne 0 ]; then echo \"NBTPM-RAM-FAIL-1 phase=$ram_phase exit=$ram_status\" >&2; fi' 0\nPATH=/proc/boot:/bin:/usr/bin:/sbin:/usr/sbin; export PATH\nLC_ALL=C; export LC_ALL\nif [ \"${LD_PRELOAD+x}\" = x ]; then unset LD_PRELOAD || exit 39; fi\n[ \"${LD_PRELOAD+x}\" != x ] || exit 39\numask 077\nram_phase=identity\n"+
            "[ \"$(uname -s)\" = QNX ] || exit 40\ncase \"$(uname -n)\" in hu-omap|hu-omap.*) ;; *) exit 41 ;; esac\n"+
            BootstrapPreflight.ROOT_CHECK+"ram_phase=ram_root\nfor p in /dev /dev/shmem; do [ -d \"$p\" ] && [ ! -L \"$p\" ] || exit 43; done\nram_phase="+phase+"\n";}
    private String metadata(String file,String modes,String expected){
        return "[ ! -L '"+file+"' ] || exit 44\nm=$(ls -ldn '"+file+"') || exit 45\nset -- $m\n"+
                "case \"$1\" in "+modes+") ;; *) exit 46 ;; esac\n[ \"$3\" = 0 ] || exit 47\n"+
                (expected==null?"case \"$5\" in ''|*[!0-9]*) exit 48 ;; esac\n[ \"$5\" -le "+size+" ] || exit 48\n":"[ \"$5\" = "+expected+" ] || exit 48\n");
    }
    private String owned(){return metadata(claim(),"-rw-------|nrw-------",Integer.toString(identity().length()+1))+
            "[ \"$(cat '"+claim()+"')\" = '"+identity()+"' ] || exit 49\n";}
    private String command(String phase,String body){return (remote?"on -f /net/hu-omap /bin/sh -c ":"/bin/sh -c ")+quote(prefix(phase)+body);}
    String create(){return command("claim","[ ! -e '"+path()+"' ] && [ ! -L '"+path()+"' ] && [ ! -e '"+claim()+"' ] && [ ! -L '"+claim()+"' ] || exit 50\nset -C\necho '"+identity()+"' > '"+claim()+"'\n"+owned()+"echo NBTPM-RAM-CLAIMED-1\n");}
    String stageExisting(){
        if(payloadName==null)throw new IllegalStateException("Only store payloads can be reused");
        int index=java.util.Arrays.asList(QnxReadCommands.INSTALLED_NAMES).indexOf(payloadName);
        String src=QnxReadCommands.installedPath(index);
        return command("reuse",owned()+
                "command -v sha256sum >/dev/null 2>&1 || { echo UNSUPPORTED; exit 0; }\n"+
                "[ -f '"+src+"' ] && [ ! -L '"+src+"' ] || exit 0\n"+
                "m=$(ls -ldn '"+src+"') || exit 0; set -- $m\n[ \"$3\" = 0 ] && [ \"$5\" = "+size+" ] || exit 0\n"+
                "sum=$(sha256sum '"+src+"') || exit 0; set -- $sum\n[ \"$1\" = '"+sha256+"' ] || exit 0\n"+
                "[ ! -e '"+path()+"' ] && [ ! -L '"+path()+"' ] || exit 50\nset -C\ncat '"+src+"' > '"+path()+"'\necho REUSED\n");
    }
    String upload(){return command("upload",owned()+"[ ! -e '"+path()+"' ] && [ ! -L '"+path()+"' ] || exit 50\nset -C\nexec cat > '"+path()+"'\n");}
    String readback(){return command("readback",owned()+metadata(path(),"-rw-------|nrw-------",Integer.toString(size))+"exec cat '"+path()+"'\n");}
    String run(){return runArguments("probe");}
    String runUiUpgrade(int pid){if(pid<1)throw new IllegalArgumentException("Invalid HMI PID");return runArguments("probe "+pid);}
    private String runArguments(String args){if(payloadName!=null)throw new IllegalStateException("Store payloads cannot be executed");return command("execute",owned()+metadata(path(),"-rw-------|nrw-------",Integer.toString(size))+"chmod 700 '"+path()+"'\n"+metadata(path(),"-rwx------|nrwx------",Integer.toString(size))+"exec '"+path()+"' "+args+"\n");}
    String cleanup(){return command("cleanup","if [ ! -e '"+claim()+"' ] && [ ! -L '"+claim()+"' ]; then\n[ ! -e '"+path()+"' ] && [ ! -L '"+path()+"' ] || exit 51\necho NBTPM-RAM-CLEANED-1\nexit 0\nfi\n"+owned()+"if [ -e '"+path()+"' ] || [ -L '"+path()+"' ]; then\n"+
            metadata(path(),"-rw-------|nrw-------|-rwx------|nrwx------",null)+"rm -f '"+path()+"'\nfi\nrm -f '"+claim()+"'\necho NBTPM-RAM-CLEANED-1\n");}
    private static String quote(String value){return "'"+value.replace("'","'\\''")+"'";}
}
