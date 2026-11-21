package dev.nbt.workbench;

/** Fixed flat RAM objects. This path never changes boot settings or remounts a volume. */
record CompanionRamTarget(String session,boolean remote,String name,String digest,int size) implements SshClient.CompanionTransfer{
    CompanionRamTarget{
        if(!session.matches("[0-9a-f]{32}") || !digest.matches("[0-9a-f]{64}") || !name.matches("agent|client\\.pem") || size<1 || size>(name.equals("agent")?CompanionAgentAsset.MAX_SIZE:32768))throw new IllegalArgumentException("Companion RAM target");
    }
    String path(){return "/dev/shmem/nbtpm-bt-"+session+"-"+name;}
    private String claim(){return path()+".claim";}
    private String identity(){return "NBTPM-BT-FILE-1 "+session+" "+name+" "+digest+" "+size;}
    private static String quote(String value){return "'"+value.replace("'","'\\''")+"'";}
    private static String clear(String name){return "if [ \"${"+name+"+x}\" = x ]; then unset "+name+" || exit 39; fi\n[ \"${"+name+"+x}\" != x ] || exit 39\n";}
    private String prefix(){return "set -eu\nPATH=/proc/boot:/bin:/usr/bin:/sbin:/usr/sbin; export PATH\nLC_ALL=C; export LC_ALL\n"+clear("LD_PRELOAD")+clear("LD_DEBUG_OUTPUT")+clear("DL_DEBUG")+"umask 077\n"+
            "[ \"$(uname -s)\" = QNX ] || exit 40\ncase \"$(uname -n)\" in hu-omap|hu-omap.*) ;; *) exit 41;; esac\n"+BootstrapPreflight.ROOT_CHECK+
            "[ -d /dev/shmem ] && [ ! -L /dev/shmem ] || exit 43\n";}
    private String command(String body){return (remote?"on -f /net/hu-omap /bin/sh -c ":"/bin/sh -c ")+quote(prefix()+body);}
    private String metadata(String file,int expected,boolean executable){return "[ ! -L "+quote(file)+" ] || exit 44\nm=$(ls -ldn "+quote(file)+") || exit 45\nset -- $m\ncase \"$1\" in "+(executable?"-rwx------|nrwx------":"-rw-------|nrw-------")+") ;; *) exit 46;; esac\n[ \"$3\" = 0 ] && [ \"$5\" = "+expected+" ] || exit 47\n";}
    private String owned(){return metadata(claim(),identity().length()+1,false)+"[ \"$(cat "+quote(claim())+")\" = "+quote(identity())+" ] || exit 48\n";}
    String create(){return command("[ ! -e "+quote(path())+" ] && [ ! -L "+quote(path())+" ] && [ ! -e "+quote(claim())+" ] && [ ! -L "+quote(claim())+" ] || exit 49\nset -C\necho "+quote(identity())+" > "+quote(claim())+"\n"+owned()+"echo NBTPM-BT-FILE-READY\n");}
    String preflight(){return command("for old in /dev/shmem/nbtpm-bt-*-agent; do\nif [ -e \"$old\" ] || [ -L \"$old\" ]; then echo NBTPM-BT-PREVIOUS-RAM-RETAINED; exit 51; fi\ndone\necho NBTPM-BT-RAM-AVAILABLE\n");}
    public String upload(){return command(owned()+"[ ! -e "+quote(path())+" ] && [ ! -L "+quote(path())+" ] || exit 49\nset -C\nexec cat > "+quote(path())+"\n");}
    public String readback(){return command(owned()+metadata(path(),size,false)+"exec cat "+quote(path())+"\n");}
    String start(String clientPin,int seconds){
        if(!name.equals("agent") || !clientPin.matches("[0-9a-f]{64}") || seconds<30 || seconds>1800)throw new IllegalArgumentException("Agent lease");
        return command(owned()+metadata(path(),size,false)+"chmod 700 "+quote(path())+"\n"+metadata(path(),size,true)+"LD_LIBRARY_PATH=/boot/lib:/lib:/usr/lib:/fs/sda0/opt/sys/lib; export LD_LIBRARY_PATH\nexec "+quote(path())+" start "+session+" "+clientPin+" "+seconds+"\n");
    }
    String readLease(){return read("status",2048);}
    String readCertificate(){return read("server.pem",32768);}
    String readLog(){String file="/dev/shmem/nbtpm-bt-"+session+"-log";return command("if [ ! -e "+quote(file)+" ]; then exit 0; fi\n[ ! -L "+quote(file)+" ] || exit 44\nm=$(ls -ldn "+quote(file)+"); set -- $m\ncase \"$1\" in -rw-------|nrw-------) ;; *) exit 46;; esac\n[ \"$3\" = 0 ] || exit 47\ncase \"$5\" in ''|*[!0-9]*) exit 47;; esac\n[ \"$5\" -le 65536 ] || exit 47\nexec tail -n 60 "+quote(file)+"\n");}
    /** Read an existing lease log. This target is not an upload. */
    static String agentLog(String session,boolean remote){return new CompanionRamTarget(session,remote,"agent","0000000000000000000000000000000000000000000000000000000000000000",1).readLog();}
    private String read(String suffix,int maximum){String file="/dev/shmem/nbtpm-bt-"+session+"-"+suffix;return command("if [ ! -e "+quote(file)+" ]; then echo NBTPM-BT-PENDING; exit 0; fi\n[ ! -L "+quote(file)+" ] || exit 44\nm=$(ls -ldn "+quote(file)+"); set -- $m\ncase \"$1\" in -rw-------|nrw-------) ;; *) exit 46;; esac\n[ \"$3\" = 0 ] || exit 47\ncase \"$5\" in ''|*[!0-9]*) exit 47;; esac\n[ \"$5\" -le "+maximum+" ] || exit 47\nexec cat "+quote(file)+"\n");}
}
