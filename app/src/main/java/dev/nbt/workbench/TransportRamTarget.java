package dev.nbt.workbench;

import java.io.IOException;

/** Two flat /dev/shmem objects only. Transport inspection only; no flash staging, remount, glob or recursive removal. */
record TransportRamTarget(String operation,boolean remote,String sha256,int size){
    // Fixed subset of the HU's starter.cfg library directories; no inherited paths or current directory.
    static final String LIBRARY_PATH="/boot/lib:/lib:/usr/lib:/fs/sda0/opt/sys/lib";
    TransportRamTarget{
        if(operation==null || !operation.matches("[0-9a-f]{32}") || sha256==null || !sha256.matches("[0-9a-f]{64}") || size<52 || size>1024*1024)
            throw new IllegalArgumentException("Invalid diagnostic RAM target");
    }
    String path(){return "/dev/shmem/nbtpm-transport-"+operation;}
    String claim(){return path()+".claim";}
    private String identity(){return "NBTPM-TRANSPORT-1 "+operation+" "+sha256+" "+size;}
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
    String upload(){return command("upload",owned()+"[ ! -e '"+path()+"' ] && [ ! -L '"+path()+"' ] || exit 50\nset -C\nexec cat > '"+path()+"'\n");}
    String readback(){return command("readback",owned()+metadata(path(),"-rw-------|nrw-------",Integer.toString(size))+"exec cat '"+path()+"'\n");}
    String run(){return run("discover");}
    String runRegistration(){return run("register-check");}
    String runVersion(){return run("version-check");}
    String runLoad(){return run("load-check");}
    String runPermission(){return run("permission-check");}
    String runRegistered(){return run("registered-start");}
    String runStore(int pid){if(pid<1)throw new IllegalArgumentException("Invalid HMI PID");return run("install-store "+operation+" "+pid);}
    String recoverStorePreparation(String original,int pid){
        if(pid<1 || !original.matches("[0-9a-f]{32}"))throw new IllegalArgumentException("Invalid preparation identity");
        return run("recover-store-preparation "+original+" "+pid);
    }
    String runStoreReview(int pid){if(pid<1)throw new IllegalArgumentException("Invalid HMI PID");return run("review-store "+operation+" "+pid);}
    String runStoreAfterReview(int pid){if(pid<1)throw new IllegalArgumentException("Invalid HMI PID");return run("install-store-live "+operation+" "+pid,true);}
    String runStoreStart(int pid){if(pid<1)throw new IllegalArgumentException("Invalid HMI PID");return run("start-store "+operation+" "+pid);}
    String runStoreRestart(int pid){if(pid<1)throw new IllegalArgumentException("Invalid HMI PID");return run("restart-store "+operation+" "+pid);}
    String runUnload(int pid){if(pid<1)throw new IllegalArgumentException("Invalid HMI PID");return run("unload-store "+pid);}
    String runStoreLifecycle(String action,int pid){
        if(pid<1||!(action.equals("enable-store-autostart")||action.equals("disable-store-autostart")||action.equals("remove-store")))throw new IllegalArgumentException("Invalid store lifecycle command");
        return run(action+" "+operation+" "+pid);
    }
    String runStoreRemoval(int pid,String kit){
        if(pid<1||!kit.matches("[0-9a-f]{64}"))throw new IllegalArgumentException("Invalid store removal identity");
        return run("remove-store "+operation+" "+pid+" "+kit);
    }
    String runStoreReceiptReview(String original,int pid,String kit){
        if(pid<1||!original.matches("[0-9a-f]{32}")||!kit.matches("[0-9a-f]{64}"))throw new IllegalArgumentException("Invalid original receipt");
        return run("review-store-receipt "+original+" "+pid+" "+kit);
    }
    String runStoreRemovalCheck(int pid){
        if(pid<1)throw new IllegalArgumentException("Invalid HMI PID");
        return run("check-store-removal "+operation+" "+pid);
    }
    String runStoreAutostartCheck(){return run("check-store-autostart");}
    String runStoreLifecycleCheck(String original,String action){
        if(!original.matches("[0-9a-f]{32}")||!action.matches("enable|disable|remove"))throw new IllegalArgumentException("Invalid lifecycle receipt");
        return run("check-store-lifecycle "+original+" "+action);
    }
    private String run(String operation){return run(operation,false);}
    private String run(String operation,boolean reviewed){return command("execute",owned()+metadata(path(),reviewed?"-rwx------|nrwx------":"-rw-------|nrw-------",Integer.toString(size))+"chmod 700 '"+path()+"'\n"+metadata(path(),"-rwx------|nrwx------",Integer.toString(size))+
            "ram_phase=loader_environment\nif [ \"${LD_DEBUG_OUTPUT+x}\" = x ]; then unset LD_DEBUG_OUTPUT || exit 39; fi\n"+
            "[ \"${LD_DEBUG_OUTPUT+x}\" != x ] || exit 39\n"+
            "LD_LIBRARY_PATH='"+LIBRARY_PATH+"'; export LD_LIBRARY_PATH\nDL_DEBUG=libs; export DL_DEBUG\n"+
            "echo 'NBTPM-TRANSPORT-LOADER-1' >&2\necho 'library_path="+LIBRARY_PATH+"' >&2\necho 'loader_trace=libs_stderr' >&2\n"+
            "ram_phase=execute\nexec '"+path()+"' "+operation+"\n");}
    String cleanup(){return command("cleanup","if [ ! -e '"+claim()+"' ] && [ ! -L '"+claim()+"' ]; then\n[ ! -e '"+path()+"' ] && [ ! -L '"+path()+"' ] || exit 51\necho NBTPM-RAM-CLEANED-1\nexit 0\nfi\n"+owned()+"if [ -e '"+path()+"' ] || [ -L '"+path()+"' ]; then\n"+
            metadata(path(),"-rw-------|nrw-------|-rwx------|nrwx------",null)+"rm -f '"+path()+"'\nfi\nrm -f '"+claim()+"'\necho NBTPM-RAM-CLEANED-1\n");}
    private static String quote(String value){return "'"+value.replace("'","'\\''")+"'";}
}
