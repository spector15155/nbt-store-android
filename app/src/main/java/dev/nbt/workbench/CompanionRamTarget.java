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
    static String pluginCommand(boolean remote,String op,String action,String id,int source,String version){
        if(!op.matches("[a-f0-9]{32}"))throw new IllegalArgumentException("Invalid operation");
        String args="phone-inventory "+op;
        if(!action.equals("inventory")){
            if(!action.matches("start|stop|enable|disable|auto-on|auto-off|remove") ||
               !id.matches("NbtAad|Npm(?!Manager)[A-Za-z0-9]{1,37}") || (source!=0 && source!=2) ||
               !version.matches("[A-Za-z0-9._-]{1,64}"))throw new IllegalArgumentException("Invalid plugin action");
            args="phone-plugin "+action+" "+quote(id)+" "+source+" "+quote(version)+" "+op;
        }
        String exe="/fs/sda0/opt/nbtpm/nbtpm";
        return new CompanionRamTarget(op,remote,"agent","0".repeat(64),1).command(
                "[ -f "+exe+" ] && [ -x "+exe+" ] && [ ! -L "+exe+" ] || exit 52\n"+
                "LD_LIBRARY_PATH=/boot/lib:/lib:/usr/lib:/fs/sda0/opt/sys/lib; export LD_LIBRARY_PATH\nexec "+exe+" "+args+"\n");
    }
    private String metadata(String file,int expected,boolean executable){return "[ ! -L "+quote(file)+" ] || exit 44\nm=$(ls -ldn "+quote(file)+") || exit 45\nset -- $m\ncase \"$1\" in "+(executable?"-rwx------|nrwx------":"-rw-------|nrw-------")+") ;; *) exit 46;; esac\n[ \"$3\" = 0 ] && [ \"$5\" = "+expected+" ] || exit 47\n";}
    private String owned(){return metadata(claim(),identity().length()+1,false)+"[ \"$(cat "+quote(claim())+")\" = "+quote(identity())+" ] || exit 48\n";}
    String create(){return command("[ ! -e "+quote(path())+" ] && [ ! -L "+quote(path())+" ] && [ ! -e "+quote(claim())+" ] && [ ! -L "+quote(claim())+" ] || exit 49\nset -C\necho "+quote(identity())+" > "+quote(claim())+"\n"+owned()+"echo NBTPM-BT-FILE-READY\n");}
    public String upload(){return command(owned()+"[ ! -e "+quote(path())+" ] && [ ! -L "+quote(path())+" ] || exit 49\nset -C\nexec cat > "+quote(path())+"\n");}
    public String readback(){return command(owned()+metadata(path(),size,false)+"exec cat "+quote(path())+"\n");}
    String readLease(){return read("status",2048);}
    String cleanup(){return command(owned()+metadata(path(),size,name.equals("agent"))+"rm "+quote(path())+" "+quote(claim())+"\n");}
    String install(String clientPin){
        if(!name.equals("agent")||!clientPin.matches("[0-9a-f]{64}"))throw new IllegalArgumentException("Agent enrollment");
        return command(owned()+metadata(path(),size,false)+"chmod 700 "+quote(path())+"\n"+metadata(path(),size,true)+"LD_LIBRARY_PATH=/boot/lib:/lib:/usr/lib:/fs/sda0/opt/sys/lib; export LD_LIBRARY_PATH\nexec "+quote(path())+" install "+session+" "+clientPin+" 0\n");
    }
    static String storePresence(boolean remote){
        CompanionRamTarget reader=new CompanionRamTarget("0".repeat(32),remote,"agent","0".repeat(64),1);
        return reader.command("""
                base=/fs/sda0/opt
                plugins=$base/hmi/ID5/data/ro/Plugins
                [ -x "$base" ] && [ -x "$plugins" ] || exit 53
                for dir in "$plugins/NpmManager" "$base/nbtpm"; do
                    [ ! -L "$dir" ] || exit 53
                    if [ -e "$dir" ]; then
                        [ -d "$dir" ] && [ -x "$dir" ] || exit 53
                    fi
                done
                for file in "$plugins/NpmManager/libNpmManager.so" "$plugins/NpmManager/NpmManager.manifest" \
                        "$plugins/NpmManager/NpmManager.xml" "$plugins/NpmManager/NpmManager_ALL_Texts.zip" \
                        "$plugins/NpmManager/NpmManager_ALL_Images.zip" "$base/nbtpm/nbtpm-inspect" \
                        "$base/nbtpm/nbtpm" "$base/nbtpm/nbtpm-boot-guard" "$base/nbtpm/bootstrap.npm"; do
                    if [ -e "$file" ] || [ -L "$file" ]; then echo present; exit 0; fi
                done
                echo absent
                """);
    }
    static String installedControl(boolean remote,String action){return installedControl(remote,action,"");}
    static String installedControl(boolean remote,String action,String restartSession){
        if(!restartSession.isEmpty() && (!action.equals("start-installed")||!restartSession.matches("[0-9a-f]{32}")))throw new IllegalArgumentException("Invalid restart");
        if(!action.matches("status|enable|disable|remove|start-installed|details"))throw new IllegalArgumentException("Agent action");
        return installedCommand(remote,action,restartSession);
    }
    static String startStore(boolean remote,String operation,String kit){
        if(!operation.matches("[0-9a-f]{32}")||!kit.matches("[0-9a-f]{64}"))throw new IllegalArgumentException("Invalid Store identity");
        return installedCommand(remote,"start-store "+operation+" "+kit,"");
    }
    private static String installedCommand(boolean remote,String action,String restartSession){
        String executable="/fs/sda1/opt/nbtpm-bt/agent";
        CompanionRamTarget dummy=new CompanionRamTarget("0".repeat(32),remote,"agent","0".repeat(64),1);
        String absent=action.equals("remove")?"if [ ! -e /fs/sda1/opt/nbtpm-bt ] && [ ! -L /fs/sda1/opt/nbtpm-bt ]; then echo NBTPM-BT-MANAGE-1; echo installed=0; echo autostart=0; echo END-NBTPM-BT-MANAGE; exit 0; fi\n":"";
        return dummy.command(absent+"[ -x "+quote(executable)+" ] && [ ! -L "+quote(executable)+" ] || { echo 'Install the Bluetooth agent first'; exit 52; }\nLD_LIBRARY_PATH=/boot/lib:/lib:/usr/lib:/fs/sda0/opt/sys/lib; export LD_LIBRARY_PATH\nexec "+quote(executable)+(action.equals("start-installed")?" start-installed"+(restartSession.isEmpty()?"":" "+restartSession):" control "+action)+"\n");
    }
    String readCertificate(){return read("server.pem",32768);}
    String readLog(){String file="/dev/shmem/nbtpm-bt-"+session+"-log";return command("if [ ! -e "+quote(file)+" ]; then exit 0; fi\n[ ! -L "+quote(file)+" ] || exit 44\nm=$(ls -ldn "+quote(file)+"); set -- $m\ncase \"$1\" in -rw-------|nrw-------) ;; *) exit 46;; esac\n[ \"$3\" = 0 ] || exit 47\ncase \"$5\" in ''|*[!0-9]*) exit 47;; esac\n[ \"$5\" -le 65536 ] || exit 47\nexec tail -n 60 "+quote(file)+"\n");}
    /** Read an existing lease log. This target is not an upload. */
    static String storeLog(boolean remote){
        return new CompanionRamTarget("0".repeat(32),remote,"agent","0".repeat(64),1).command(
                "dir=/var/opt/nbtpm\n[ -d \"$dir\" ] && [ ! -L \"$dir\" ] || exit 0\n"+
                "for name in manager.log plugin-control; do\n"+
                "f=\"$dir/$name\"\n[ -f \"$f\" ] && [ ! -L \"$f\" ] || continue\n"+
                "m=$(ls -ldn \"$f\"); set -- $m\n[ \"$1\" = -rw------- ] && [ \"$2\" = 1 ] && [ \"$3\" = 0 ] || continue\n"+
                "echo \"$name\"\ntail -n 18 \"$f\" | cut -c 1-240\ndone\n");
    }
    static String agentLog(String session,boolean remote){return new CompanionRamTarget(session,remote,"agent","0000000000000000000000000000000000000000000000000000000000000000",1).readLog();}
    private String read(String suffix,int maximum){String file="/dev/shmem/nbtpm-bt-"+session+"-"+suffix;return command("if [ ! -e "+quote(file)+" ]; then echo NBTPM-BT-PENDING; exit 0; fi\n[ ! -L "+quote(file)+" ] || exit 44\nm=$(ls -ldn "+quote(file)+"); set -- $m\ncase \"$1\" in -rw-------|nrw-------) ;; *) exit 46;; esac\n[ \"$3\" = 0 ] || exit 47\ncase \"$5\" in ''|*[!0-9]*) exit 47;; esac\n[ \"$5\" -le "+maximum+" ] || exit 47\nexec cat "+quote(file)+"\n");}
}
