package dev.nbt.workbench;

/** Fixed diagnostics and quoted, validated read-only paths within the plugin export roots. */
final class QnxReadCommands {
    enum Kind { RUNTIME, STATES, METADATA, FILE, INVENTORY, LOGS, STATUS, NETWORK, STORE, COMPARE, LAUNCHER, INSTALLED_FILE, HMI_PROCESS, HMI_MEMORY, INSTALLATION, PATH_LAYOUT, STARTUP_METADATA, STARTUP_FILE, STARTUP_FACTS, SYSTEM_MEMORY, STORE_HISTORY }
    static final String[] HISTORY_NAMES={"store-unload-attempt","store-unload-ack","store-unload-result","store-install-attempt","boot-trial","boot-attempt","hmi-attempt","device.conf"};
    static final String[] INSTALLED_NAMES={"libNpmManager.so","NpmManager.manifest","NpmManager.xml","NpmManager_ALL_Texts.zip","NpmManager_ALL_Images.zip","nbtpm-inspect","nbtpm","nbtpm-boot-guard","bootstrap.npm"};
    static String installedPath(int index){
        if(index<0 || index>=INSTALLED_NAMES.length)throw new IllegalArgumentException("Unknown installed file");
        return (index<5?"/fs/sda0/opt/hmi/ID5/data/ro/Plugins/NpmManager/":"/fs/sda0/opt/nbtpm/")+INSTALLED_NAMES[index];
    }
    static final String[] NETWORK_NAMES={"identity","interfaces","routes","sockets","interface_stats","pf_rules","pf_nat","forwarding","available_tools"};
    private static final String[] NETWORK_READS={
        "uname -s; uname -n; uname -r; uname -m; uname -p; echo \"SOCK=${SOCK-unset}\"",
        "ifconfig -a", "netstat -rn", "netstat -an", "netstat -in", "pfctl -sr", "pfctl -sn",
        "sysctl net.inet.ip.forwarding net.inet6.ip6.forwarding",
        "for tool in ifconfig netstat pfctl sysctl sshd dropbear inetd sftp-server; do echo \"tool=$tool\"; command -v \"$tool\" || echo unavailable; done\n"+
        "for p in /dev/socket /sock2/dev/socket /sock3/dev/socket /usr/libexec/sftp-server /usr/lib/ssh/sftp-server /usr/sbin/sshd /proc/boot/sshd; do if [ -e \"$p\" ]; then ls -ld \"$p\"; fi; done"
    };
    static final String[] FILES={"/fs/sda0/opt/hmi/ID5/bin/HmiMain3D","/fs/sda0/opt/hmi/ID5/lib/libAppFramework.A.so","/fs/sda0/opt/hmi/ID5/lib/libCoreFramework.A.so"};
    static final String[] COMPARE_FILES={"/fs/sda0/opt/hmi/ID5/bin/zipped/HmiMain3D","/fs/sda0/opt/hmi/ID5/bin/HmiMain3D","/fs/sda0/opt/hmi/ID5/lib/libAppFramework.A.so","/fs/sda0/opt/hmi/ID5/lib/libCoreFramework.A.so","/fs/sda0/opt/hmi/bin/zipped/HmiMain3D"};
    static final String[][] STATES={
        {"manager_core","/fs/sda0/opt/nbtpm"},
        {"manager_manifest","/fs/sda0/opt/hmi/ID5/data/ro/Plugins/NpmManager/NpmManager.manifest"},
        {"android_auto_manifest","/fs/sda0/opt/hmi/ID5/data/ro/Plugins/NbtAad/NbtAad.manifest"},
        {"device_profile","/var/opt/nbtpm/device.conf"},{"pending_transaction","/fs/sda0/opt/nbtpm/pending"},
        {"volume_uncertain","/var/opt/nbtpm/volume-uncertain"},{"hmi_disabled","/var/opt/nbtpm/hmi-disabled"},
        {"hmi_attempt","/var/opt/nbtpm/hmi-attempt"},{"hmi_arm","/var/opt/nbtpm/hmi-arm"},
        {"boot_trial","/var/opt/nbtpm/boot-trial"},{"boot_attempt","/var/opt/nbtpm/boot-attempt"},
        {"registered_start_attempt","/var/opt/nbtpm/registered-start-attempt"},
        {"bootstrap_lock","/var/opt/nbtpm-bootstrap.lock"},{"store_unload_attempt","/var/opt/nbtpm/store-unload-attempt"},{"store_unload_ack","/var/opt/nbtpm/store-unload-ack"},{"store_unload_result","/var/opt/nbtpm/store-unload-result"}
    };
    // Finite review candidates, not an installation allowlist. Missing files are reported.
    static final int STARTUP_BINARIES=9;
    static final String[] STARTUP_FILES={
        "/fs/sda0/opt/hmi/ID5/lib/libhmiplugin.so", "/fs/sda0/opt/hmi/ID5/lib/libhmibase.so",
        "/bin/watchdog5-omap", "/proc/boot/watchdog5-omap",
        "/fs/sda0/opt/sys/bin/NBTPathology", "/proc/boot/NBTPathology",
        "/fs/sda0/opt/hmi/ID5/lib/libhmicom.so",
        "/fs/sda0/opt/sys/lib/libsys_dsi_colibry.cpp-ne.so.8",
        "/fs/sda0/opt/sys/lib/libimp_sys_most_base_nbt.cpp-ne.so.17",
        "/fs/sda0/opt/sys/etc/starter.cfg", "/fs/sda0/etc/starter.cfg",
        "/fs/sda0/opt/sys/etc/WatchdogHandler.cfg", "/fs/sda0/etc/WatchdogHandler.cfg",
        "/fs/sda0/opt/sys/etc/NBTPathology.cfg", "/fs/sda0/opt/sys/etc/ProcessStarter.cfg",
        "/fs/sda0/opt/hmi/ID5/bin/start_hmi.sh", "/fs/sda0/opt/hmi/bin/start_hmi.sh",
        "/fs/sda0/opt/conn/bin/start_webserver.sh"
    };
    static final String[] STARTUP_FACT_NAMES={"processes","hmi_memory","startup_inventory"};
    private static final String ENV="PATH=/proc/boot:/bin:/usr/bin:/sbin:/usr/sbin; export PATH; LC_ALL=C; export LC_ALL; unset LD_PRELOAD\n";
    private static final String GUARD="""
        trusted_var_alias() {
          [ -d '/fs' ] && [ ! -L '/fs' ] && [ -d '/fs/sda1' ] && [ ! -L '/fs/sda1' ] || return 1
          resolved_var=$( (cd -P '/var' && pwd -P) 2>/dev/null) || return 1
          [ "$resolved_var" = '/fs/sda1' ]
        }
        check_path() {
          result=present
          for p do
            if [ -L "$p" ]; then
              if [ "$p" != '/var' ] || ! trusted_var_alias; then result=unsafe_symlink; return; fi
            fi
            if [ ! -e "$p" ]; then result=absent; return; fi
            if [ "$p" != "$last" ]; then
              if [ ! -d "$p" ]; then result=unexpected_type; return; fi
              if [ ! -x "$p" ]; then result=unavailable; return; fi
            fi
          done
        }
        """;
    private QnxReadCommands(){}
    static boolean throughOmap(String route){
        if("/bin/sh -s".equals(route))return false;
        if("on -f /net/hu-omap/ /bin/sh -s".equals(route))return true;
        throw new IllegalArgumentException("Unknown QNX route");
    }
    static String command(boolean remote,Kind kind,int index){
        return (remote?"on -f /net/hu-omap /bin/sh -c ":"/bin/sh -c ")+quote(script(kind,index));
    }
    static int itemCount(Kind kind){
        if(kind==Kind.STARTUP_METADATA || kind==Kind.STARTUP_FILE)return STARTUP_FILES.length;
        if(kind==Kind.STARTUP_FACTS)return STARTUP_FACT_NAMES.length;
        if(kind==Kind.NETWORK)return NETWORK_READS.length;
        if(kind==Kind.METADATA || kind==Kind.FILE)return FILES.length;
        if(kind==Kind.COMPARE)return COMPARE_FILES.length;
        if(kind==Kind.INSTALLED_FILE)return INSTALLED_NAMES.length;
        return 1;
    }
    static String operationArtifacts(boolean remote,String operation,String kit){
        if(!operation.matches("[0-9a-f]{32}")||!kit.matches("[0-9a-f]{64}"))throw new IllegalArgumentException("Invalid operation identity");
        String script=ENV+GUARD+"[ \"$(uname -s)\" = QNX ] || exit 40\ncase \"$(uname -n)\" in hu-omap|hu-omap.*) ;; *) exit 41 ;; esac\n";
        script+="echo NBTPM-STORE-ARTIFACTS-1\necho operation="+operation+"\necho kit="+kit+"\n"+check("/fs/sda0/opt/nbtpm-store-"+operation)+"echo \"tx=$result\"\n"+check("/var/opt/nbtpm/store-install-"+kit.substring(0,16))+"echo \"history=$result\"\necho END-NBTPM-STORE-ARTIFACTS\n";
        return (remote?"on -f /net/hu-omap /bin/sh -c ":"/bin/sh -c ")+quote(script);
    }
    static String entryNetworkCommand(int index){
        if(index<0 || index>=NETWORK_READS.length)throw new IllegalArgumentException("Unknown network check");
        return "/bin/sh -c "+quote(ENV+"[ \"$(uname -s)\" = QNX ] || exit 40\ncase \"$(uname -n)\" in hu-jacinto|hu-jacinto.*|hu-omap|hu-omap.*) ;; *) exit 41 ;; esac\n"+NETWORK_READS[index]+"\n");
    }
    static String entryStartupCommand(){
        return "/bin/sh -c "+quote(ENV+"[ \"$(uname -s)\" = QNX ] || exit 40\ncase \"$(uname -n)\" in hu-jacinto|hu-jacinto.*|hu-omap|hu-omap.*) ;; *) exit 41 ;; esac\n"+startupFacts(0));
    }
    static boolean allowed(String command,boolean fileOnly){
        if(pluginReadAllowed(command))return true;
        if(!fileOnly && entryStartupCommand().equals(command))return true;
        if(!fileOnly)for(int i=0;i<NETWORK_READS.length;i++)if(entryNetworkCommand(i).equals(command))return true;
        for(boolean remote:new boolean[]{false,true})for(Kind kind:Kind.values()){
            if(fileOnly && kind!=Kind.FILE && kind!=Kind.COMPARE && kind!=Kind.INSTALLED_FILE && kind!=Kind.STARTUP_FILE)continue;
            int count=itemCount(kind);
            for(int index=0;index<count;index++)if(command(remote,kind,index).equals(command))return true;
        }
        return false;
    }
    static String script(Kind kind,int index){
        if(index<0 || index>=itemCount(kind))throw new IllegalArgumentException("Unknown fixed diagnostic item");
        String body;
        switch(kind){
            case STARTUP_METADATA:
            case STARTUP_FILE:
                String startup=STARTUP_FILES[index];
                body=GUARD+check(startup)+"[ \"$result\" = present ] || { echo \"status=$result\"; exit 71; }\n[ -f "+quote(startup)+" ] && [ -r "+quote(startup)+" ] || exit 72\n";
                body+=kind==Kind.STARTUP_FILE?"exec cat "+quote(startup)+"\n":"echo NBTPM-FILE-1\nls -ldn "+quote(startup)+" || exit 74\necho END-NBTPM-FILE\n";
                break;
            case STARTUP_FACTS: body=startupFacts(index);break;
            case PATH_LAYOUT:
                StringBuilder paths=new StringBuilder("echo NBTPM-PATH-LAYOUT-1\n");
                for(String p:new String[]{"/var","/fs","/fs/sda1","/var/opt","/var/opt/nbtpm","/opt","/fs/sda0/opt/hmi","/fs/sda0/opt/hmi/bin","/fs/sda0/opt/hmi/bin/zipped","/fs/sda0/opt/hmi/bin/zipped/HmiMain3D","/fs/sda0/opt/hmi/ID5/bin","/fs/sda0/opt/hmi/ID5/bin/zipped","/fs/sda0/opt/hmi/ID5/bin/zipped/HmiMain3D"})
                    paths.append("echo ").append(quote("path="+p)).append("\nls -ldn ").append(quote(p)).append(" 2>&1 || echo unavailable\n");
                body=paths+"echo END-NBTPM-PATH-LAYOUT\n";break;
            case INSTALLATION:
                StringBuilder layout=new StringBuilder(GUARD+"echo NBTPM-INSTALLATION-1\n");
                for(int i=0;i<INSTALLED_NAMES.length;i++){
                    String file=installedPath(i);
                    layout.append(check(file)).append("echo \"file_").append(i).append("=$result\"\n")
                            .append("if [ \"$result\" = present ]; then ls -ldn ").append(quote(file)).append("; fi\n");
                }
                layout.append(check("/fs/sda0/opt/nbtpm-plugin.lock")).append("echo \"plugin_install_lock=$result\"\n")
                        .append("echo END-NBTPM-INSTALLATION\n");
                body=layout.toString();break;
            case INSTALLED_FILE:
                String installed=installedPath(index);
                body=GUARD+check(installed)+"[ \"$result\" = present ] || exit 71\n[ -f "+quote(installed)+" ] && [ -r "+quote(installed)+" ] || exit 72\nexec cat "+quote(installed)+"\n";
                break;
            case STORE_HISTORY:
                StringBuilder history=new StringBuilder(GUARD+"echo NBTPM-STORE-HISTORY-1\n");
                for(String name:HISTORY_NAMES){String f="/var/opt/nbtpm/"+name;
                    history.append("echo item=").append(name).append('\n').append(check(f));
                    history.append("if [ \"$result\" = present ]; then\nif [ ! -f ").append(quote(f)).append(" ] || [ ! -r ").append(quote(f)).append(" ]; then result=unexpected_type; else\nmeta=$(ls -ldn ").append(quote(f)).append(") || result=unavailable\nset -- $meta\nif [ \"$result\" = present ]; then\nif [ \"$1\" != -rw------- ] || [ \"$2\" != 1 ] || [ \"$3\" != 0 ]; then result=unexpected_type; else\ncase \"$5\" in ''|*[!0-9]*) result=unavailable ;; *) if [ \"$5\" -gt 4096 ]; then result=oversized; fi ;; esac\nfi\nfi\nfi\nfi\necho \"state=$result\"\nif [ \"$result\" = present ]; then echo BEGIN-CONTENT; cat ").append(quote(f)).append(" || exit 74\necho END-CONTENT\nfi\n");
                }
                body=history+"echo END-NBTPM-STORE-HISTORY\n";break;
            case HMI_PROCESS:
                body="command -v pidin >/dev/null 2>&1 || exit 73\nexec pidin -p HmiMain3D -F '%a %n'\n";break;
            case HMI_MEMORY:
                // QNX 6.5 supports memory; 'libs' requires a newer QNX version.
                body="command -v pidin >/dev/null 2>&1 || exit 73\nexec pidin -p HmiMain3D memory\n";break;
            case SYSTEM_MEMORY:
                body="command -v pidin >/dev/null 2>&1 || exit 73\nexec pidin info\n";break;
            case NETWORK: body=NETWORK_READS[index]+"\n";break;
            case RUNTIME:
                body="echo NBTPM-RUNTIME-1\necho \"os=$(uname -s || echo unavailable)\"\necho \"release=$(uname -r || echo unavailable)\"\necho \"machine=$(uname -m || echo unavailable)\"\necho \"processor=$(uname -p || echo unavailable)\"\necho END-NBTPM-RUNTIME\n";break;
            case STATES:
                StringBuilder states=new StringBuilder("echo NBTPM-STATES-1\n");
                for(String[] item:STATES)states.append(check(item[1])).append("echo \"").append(item[0]).append("=$result\"\n");
                body=GUARD+states+"echo END-NBTPM-STATES\n";break;
            case METADATA:
            case FILE:
                String path=FILES[index];
                body=GUARD+check(path)+"[ \"$result\" = present ] || exit 71\n[ -f "+quote(path)+" ] && [ -r "+quote(path)+" ] || exit 72\n";
                if(kind==Kind.FILE)body+="exec cat "+quote(path)+"\n";
                else body+="echo NBTPM-FILE-1\nls -ldn "+quote(path)+" || exit 74\necho END-NBTPM-FILE\n";
                break;
            case INVENTORY:
                String plugins="/fs/sda0/opt/hmi/ID5/data/ro/Plugins";
                body=GUARD+"uname -s; uname -r; uname -m; uname -p\n"+check(plugins)+"[ \"$result\" = present ] || { echo \"Plugin directory: $result\"; exit 0; }\n[ -d "+quote(plugins)+" ] || exit 72\nls -1 "+quote(plugins)+"\n";break;
            case LOGS:
                StringBuilder diagnostics=new StringBuilder(GUARD+"echo NBTPM-MANAGER-DIAG-2\nuname -n\necho 'Missing paths may not be installed yet.'\n"+
                        check("/var/opt/nbtpm/manager.log")+"echo \"logical_log_state=$result\"\nif [ \"$result\" = unsafe_symlink ]; then exit 0; fi\n");
                for(String file:new String[]{"/fs/sda0/opt/nbtpm/nbtpm","/usr/lib/ldqnx.so.2","/fs/sda1/opt/nbtpm/manager.log","/fs/sda1/opt/nbtpm/ui-catalog"}){
                    diagnostics.append(check(file)).append(file.equals("/usr/lib/ldqnx.so.2")?"if [ \"$result\" = unsafe_symlink ]; then result=symlink_not_followed; fi\n":"").append("echo ").append(quote("path="+file)).append("\necho \"state=$result\"\n")
                            .append("if [ \"$result\" = present ]; then ls -ldn ").append(quote(file)).append("; fi\n");
                    if(file.endsWith("manager.log"))diagnostics.append("if [ \"$result\" = present ] && [ -f ").append(quote(file)).append(" ]; then tail -n 60 ").append(quote(file)).append("; fi\n");
                    if(file.endsWith("ui-catalog"))diagnostics.append("if [ \"$result\" = present ] && [ -f ").append(quote(file)).append(" ]; then m=$(ls -ldn ").append(quote(file)).append("); set -- $m; case \"$5\" in ''|*[!0-9]*) ;; *) if [ \"$5\" -le 16384 ]; then cat ").append(quote(file)).append("; fi;; esac; fi\n");
                }
                diagnostics.append("echo NBTPM-BT-METADATA-1\necho 'Metadata only; no Bluetooth node is opened or read. Presence does not establish service ownership.'\n");
                for(String node:new String[]{"/dev/","/net/hu-jacinto/dev/"})for(int i=0;i<8;i++){
                    String serialNode=node+"btspp"+i;
                    diagnostics.append("if [ -e ").append(quote(serialNode)).append(" ]; then ls -ldn ").append(quote(serialNode)).append("; fi\n");
                }
                body=diagnostics+"echo END-NBTPM-BT-METADATA\necho END-NBTPM-MANAGER-DIAG\n";break;
            case STATUS:
                String target="/var/opt/nbtpm/status";
                body=GUARD+check(target)+"[ \"$result\" = present ] || { echo \"Operation status file: $result (installation is checked separately)\"; exit 0; }\n[ -f "+quote(target)+" ] && [ -r "+quote(target)+" ] || exit 72\ncat "+quote(target)+"\n";break;
            case STORE: body=storeBody();break;
            case COMPARE:
                body=GUARD+check(COMPARE_FILES[index])+"[ \"$result\" = present ] || exit 71\n[ -f "+quote(COMPARE_FILES[index])+" ] && [ -r "+quote(COMPARE_FILES[index])+" ] || exit 72\nexec cat "+quote(COMPARE_FILES[index])+"\n";
                break;
            case LAUNCHER: body=launcherBody();break;
            default: throw new IllegalArgumentException("Unknown diagnostic command");
        }
        return ENV+"[ \"$(uname -s)\" = QNX ] || exit 40\ncase \"$(uname -n)\" in hu-omap|hu-omap.*) ;; *) exit 41 ;; esac\n"+body;
    }
    private static String startupFacts(int index){
        if(index==0)return """
            echo NBTPM-STARTUP-PROCESSES-1
            uname -s; uname -n; uname -r
            command -v pidin >/dev/null 2>&1 || exit 73
            pidin ar || exit 74
            echo END-NBTPM-STARTUP-PROCESSES
            """;
        if(index==1)return "command -v pidin >/dev/null 2>&1 || exit 73\nexec pidin -p HmiMain3D memory\n";
        if(index!=2)throw new IllegalArgumentException("Unknown startup fact");
        StringBuilder body=new StringBuilder(GUARD+"echo NBTPM-STARTUP-INVENTORY-1\n");
        for(String dir:new String[]{"/fs/sda0/opt/sys/etc","/fs/sda0/etc","/fs/sda0/opt/hmi/ID5/etc","/fs/sda0/opt/sys/bin","/proc/boot","/fs/sda0/opt/sys/lib","/fs/sda0/opt/hmi/ID5/lib"}){
            body.append(check(dir)).append("echo ").append(quote("directory="+dir)).append("\necho \"status=$result\"\n");
            body.append("if [ \"$result\" = present ] && [ -d ").append(quote(dir)).append(" ]; then\nn=0\nfor item in ").append(quote(dir)).append("/*; do\n")
                .append("[ -e \"$item\" ] || [ -L \"$item\" ] || continue\nn=$((n+1))\n[ \"$n\" -le 64 ] || { echo directory_truncated; break; }\nbase=${item##*/}\ncase \"$base\" in *[!A-Za-z0-9._+-]*) echo name_skipped;; *) if [ \"${#base}\" -le 80 ]; then echo \"$base\"; else echo name_too_long; fi;; esac\ndone\nfi\n");
        }
        return body+"echo END-NBTPM-STARTUP-INVENTORY\n";
    }
    private static String launcherBody(){
        StringBuilder body=new StringBuilder(2048);
        body.append("""
            echo NBTPM-LAUNCHER-1
            if command -v pidin >/dev/null 2>&1; then
              shown=0
              pidin -F '%a %A %n' 2>/dev/null | while IFS= read -r line; do
                case $line in
                  *HmiMain*)
                    shown=$((shown+1))
                    [ "$shown" -le 8 ] || break
                    echo "hmi=$line"
                    ;;
                esac
              done
              shown=0
              pidin ar 2>/dev/null | while IFS= read -r line; do
                case $line in
                  *HmiMain*)
                    shown=$((shown+1))
                    [ "$shown" -le 8 ] || break
                    [ "${#line}" -gt 180 ] && line=truncated
                    echo "argv=$line"
                    ;;
                esac
              done
            else
              echo "pidin=unavailable"
            fi
            """);
        for(String dir:new String[]{"/fs/sda0/opt/hmi","/fs/sda0/opt/hmi/bin","/fs/sda0/opt/hmi/scripts","/fs/sda0/opt/hmi/ID5/bin","/proc/boot"}){
            body.append("if [ -d ").append(quote(dir)).append(" ] && [ ! -L ").append(quote(dir)).append(" ]; then\n");
            body.append("  n=0\n  for item in ").append(quote(dir)).append("/*; do\n");
            body.append("    [ -e \"$item\" ] || continue\n    n=$((n+1))\n    [ \"$n\" -le 30 ] || break\n    base=${item##*/}\n");
            body.append("    case $base in *[!A-Za-z0-9._+-]*) echo \"name=skipped\";; *) echo \"name=").append(dir).append("/$base\";; esac\n");
            body.append("  done\nelse\n  echo \"dir=").append(dir).append(" absent\"\nfi\n");
        }
        for(String file:new String[]{"/fs/sda0/opt/conn/bin/start_webserver.sh","/fs/sda0/opt/hmi/bin/start_hmi.sh","/fs/sda0/opt/hmi/ID5/bin/start_hmi.sh"}){
            body.append("if [ -f ").append(quote(file)).append(" ] && [ ! -L ").append(quote(file)).append(" ]; then\n");
            body.append("  c=$(grep -c HmiMain3D ").append(quote(file)).append(" 2>/dev/null || true)\n");
            body.append("  echo \"hits=").append(file).append(" $c\"\nelse\n  echo \"hits=").append(file).append(" absent\"\nfi\n");
        }
        String scripts="/fs/sda0/opt/hmi/scripts";
        body.append("if [ -d ").append(quote(scripts)).append(" ] && [ ! -L ").append(quote(scripts)).append(" ]; then\n");
        body.append("  n=0\n  for item in ").append(quote(scripts)).append("/*; do\n");
        body.append("    [ -f \"$item\" ] && [ ! -L \"$item\" ] || continue\n");
        body.append("    n=$((n+1))\n    [ \"$n\" -le 20 ] || break\n    base=${item##*/}\n");
        body.append("    case $base in *[!A-Za-z0-9._+-]*) continue;; esac\n");
        body.append("    c=$(grep -c HmiMain3D \"$item\" 2>/dev/null || true)\n");
        body.append("    echo \"hits=").append(scripts).append("/$base $c\"\n");
        body.append("  done\nfi\n");
        body.append("echo END-NBTPM-LAUNCHER\n");
        return body.toString();
    }
    /** Read-only store facts: tools, mount text, USB names, plugin names and fixed boot-file markers. */
    private static String storeBody(){
        StringBuilder body=new StringBuilder(8192);
        body.append(GUARD);
        body.append("""
            echo NBTPM-STORE-READY-1
            echo "node=$(uname -n || echo unavailable)"
            for tool in mount df ls mv cp mkdir rm dd diff sync pidin openssl sha256sum stat grep OnOffDSICommander; do
              found=$(command -v "$tool" 2>/dev/null)
              if [ -n "$found" ]; then echo "tool=$tool $found"; else echo "tool=$tool unavailable"; fi
            done
            df_one() {
              target=$1
              n=0
              df "$target" 2>/dev/null | while IFS= read -r line; do
                n=$((n+1))
                [ "$n" -le 3 ] || break
                [ "${#line}" -gt 180 ] && line=truncated
                echo "df_line=$target $line"
              done
              echo "df_done=$target"
            }
            scan_hooks() {
              file=$1
              tile=no
              casella=no
              manager=no
              i=0
              while IFS= read -r line; do
                i=$((i+1))
                [ "$i" -gt 200 ] && break
                [ "${#line}" -gt 400 ] && continue
                case $line in
                  *"nbt-aa-tile hook"*) tile=yes;;
                esac
                case $line in
                  *"casella-aa hook"*) casella=yes;;
                esac
                case $line in
                  *nbtpm*|*NpmManager*) manager=yes;;
                esac
              done < "$file"
              echo "hook_tile=$tile"
              echo "hook_casella=$casella"
              echo "hook_manager=$manager"
              echo "hook_lines=$i"
            }
            """);
        for(String path:new String[]{"/opt","/fs/sda0","/var","/var/opt","/mnt"}){
            body.append("ls_out=$(ls -ldn ").append(quote(path)).append(" 2>/dev/null) || ls_out=\n");
            body.append("if [ -n \"$ls_out\" ]; then echo \"ls_line=").append(path).append(" $ls_out\"; else echo \"ls_missing=").append(path).append("\"; fi\n");
        }
        for(String path:new String[]{"/fs/sda0","/fs/sda0/opt","/fs/sda0/opt/hmi","/fs/sda0/opt/hmi/ID5",
                "/fs/sda0/opt/hmi/ID5/data/ro/Plugins","/fs/sda0/opt/aa","/fs/sda0/opt/nbtpm","/fs/sda0/opt/conn",
                "/var/opt","/var/opt/nbtpm","/var/opt/aa","/mnt","/opt/conn","/opt/conn/bin","/opt/conn/bin/start_webserver.sh"})
            body.append(check(path)).append("echo \"path=").append(path).append("=$result\"\n");
        for(String target:new String[]{"/fs/sda0","/fs/sda0/opt/hmi/ID5/data/ro/Plugins","/fs/sda0/opt/aa","/var/opt"})
            body.append("df_one ").append(quote(target)).append('\n');
        body.append("""
            n=0
            mount 2>/dev/null | while IFS= read -r line; do
              case $line in
                */fs/sda0*|*/var/opt*|*/mnt/*)
                  n=$((n+1))
                  [ "$n" -le 12 ] || break
                  [ "${#line}" -gt 180 ] && line=truncated
                  echo "mount_line=$line"
                  ;;
              esac
            done
            echo USB-BEGIN
            usb_found=0
            for d in /mnt/umass*; do
              [ -d "$d" ] && [ ! -L "$d" ] || continue
              usb_found=$((usb_found+1))
              [ "$usb_found" -le 8 ] || continue
              base=${d##*/}
              case $base in
                *[!A-Za-z0-9._-]*) echo "usb=skipped"; continue;;
              esac
              echo "usb=$base"
              if [ -L "$d/NBT_SAFE_MODE" ]; then echo "safe=$base symlink"
              elif [ -e "$d/NBT_SAFE_MODE" ]; then echo "safe=$base present"
              else echo "safe=$base absent"; fi
              if [ -d "$d/nbt-packages" ] && [ ! -L "$d/nbt-packages" ]; then
                pc=0
                shown=0
                for pkg in "$d"/nbt-packages/*; do
                  [ -d "$pkg" ] && [ ! -L "$pkg" ] || continue
                  pc=$((pc+1))
                  name=${pkg##*/}
                  case $name in
                    *[!A-Za-z0-9._-]*) ;;
                    *)
                      if [ "$shown" -lt 32 ]; then echo "package=$base/$name"; shown=$((shown+1)); fi
                      ;;
                  esac
                done
                echo "package_count=$base $pc"
              else
                echo "packages=$base absent"
              fi
            done
            echo "usb_count=$usb_found"
            echo USB-END
            """);
        String plugins="/fs/sda0/opt/hmi/ID5/data/ro/Plugins";
        body.append(check(plugins)).append("""
            echo PLUGINS-BEGIN
            if [ "$result" = present ]; then
              pn=0
              for item in /fs/sda0/opt/hmi/ID5/data/ro/Plugins/*; do
                [ -e "$item" ] || continue
                pn=$((pn+1))
                if [ "$pn" -le 60 ]; then
                  base=${item##*/}
                  case $base in
                    *[!A-Za-z0-9._+-]*) echo "plugin=skipped";;
                    *) echo "plugin=$base";;
                  esac
                fi
              done
              echo "plugin_count=$pn"
            else
              echo "plugins=$result"
            fi
            echo PLUGINS-END
            on=0
            for item in /fs/sda0/opt/*; do
              [ -e "$item" ] || continue
              on=$((on+1))
              if [ "$on" -le 40 ]; then
                base=${item##*/}
                case $base in
                  *[!A-Za-z0-9._+-]*) echo "opt=skipped";;
                  *) echo "opt=$base";;
                esac
              fi
            done
            echo "opt_count=$on"
            """);
        for(String file:new String[]{"/opt/conn/bin/start_webserver.sh","/fs/sda0/opt/conn/bin/start_webserver.sh"}){
            body.append(check(file));
            body.append("echo \"hook_path=").append(file).append("\"\n");
            body.append("echo \"hook_status=$result\"\n");
            body.append("[ \"$result\" = present ] && [ -f ").append(quote(file)).append(" ] && [ ! -L ").append(quote(file))
                .append(" ] && scan_hooks ").append(quote(file)).append(" || echo \"hook_scan=skipped\"\n");
        }
        for(String file:new String[]{"/bin/OnOffDSICommander","/usr/bin/OnOffDSICommander","/usr/sbin/OnOffDSICommander","/fs/sda0/opt/hmi/ID5/bin/OnOffDSICommander"})
            body.append("if [ -x ").append(quote(file)).append(" ] && [ ! -L ").append(quote(file)).append(" ]; then echo \"restart=").append(file).append("\"; fi\n");
        body.append("""
            if command -v pidin >/dev/null 2>&1; then
              pn=0
              pidin ar 2>/dev/null | while IFS= read -r line; do
                case $line in
                  *HmiMain*|*nbt-aad*|*NpmManager*|*start_webserver*)
                    pn=$((pn+1))
                    [ "$pn" -le 20 ] || break
                    [ "${#line}" -gt 180 ] && line=truncated
                    echo "proc=$line"
                    ;;
                esac
              done
            else
              echo "proc=unavailable"
            fi
            echo END-NBTPM-STORE-READY
            """);
        return body.toString();
    }
    private static String check(String path){
        StringBuilder call=new StringBuilder("last=").append(quote(path)).append("; check_path");
        String current="";for(String part:path.substring(1).split("/")){current+="/"+part;call.append(' ').append(quote(current));}
        return call.append('\n').toString();
    }
    private static String quote(String value){return "'"+value.replace("'","'\\''")+"'";}

    static final String[] PLUGIN_ROOTS={
        "/fs/sda0/opt/hmi/ID5/data/ro/Plugins", "/fs/sda0/opt/hmi/ID5/data/ro/PluginsCoded",
        "/fs/sda1/opt/hmi/data/ID5/Plugins", "/fs/sda1/opt/hmi/data/ID5/PluginsCoded"
    };
    enum PluginOp { LIST, METADATA, FILE }
    static void pluginPath(String path){
        if(path==null || path.length()>1024)throw new IllegalArgumentException("Plugin path exceeds limit");
        boolean scoped=false;
        for(String root:PLUGIN_ROOTS)if(path.equals(root) || path.startsWith(root+"/")){scoped=true;break;}
        if(!scoped)throw new IllegalArgumentException("Path is outside the plugin roots");
        for(String part:path.substring(1).split("/",-1))
            if(part.equals(".") || part.equals("..") || !part.matches("[\\x20-\\x7e]{1,128}") || part.indexOf('|')>=0 || part.indexOf('\\')>=0)
                throw new IllegalArgumentException("Unsupported plugin path component");
    }
    static String pluginCommand(boolean remote,PluginOp op,String path){
        return (remote?"on -f /net/hu-omap /bin/sh -c ":"/bin/sh -c ")+quote(pluginScript(op,path));
    }
    static String pluginScript(PluginOp op,String path){
        pluginPath(path);
        String env="PATH=/proc/boot:/bin:/usr/bin:/sbin:/usr/sbin; export PATH; LC_ALL=C; export LC_ALL\n"+
                "[ \"${LD_PRELOAD+x}\" != x ] || unset LD_PRELOAD\n[ \"${LD_PRELOAD+x}\" != x ] || exit 43\n";
        String marker=op==PluginOp.FILE?"# NBTPM-PLUGIN-READ "+java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(path.getBytes(java.nio.charset.StandardCharsets.UTF_8))+"\n":"";
        String body=env+marker+"[ \"$(uname -s)\" = QNX ] || exit 40\ncase \"$(uname -n)\" in hu-omap|hu-omap.*) ;; *) exit 41 ;; esac\n"+
                GUARD+check(path)+"[ \"$result\" = present ] || { echo \"status=$result\"; exit 71; }\n";
        if(op==PluginOp.LIST)return body+"[ -d "+quote(path)+" ] && [ -r "+quote(path)+" ] && [ -x "+quote(path)+" ] || exit 72\n"+
                "echo NBTPM-PLUGIN-DIR-1\nn=0; bytes=0\nfor p in "+quote(path)+"/* "+quote(path)+"/.[!.]* "+quote(path)+"/..?*; do\n"+
                "  [ -e \"$p\" ] || [ -L \"$p\" ] || continue\n  n=$((n+1)); [ \"$n\" -le 512 ] || { echo 'X|entry_limit'; break; }\n"+
                "  name=${p##*/}\n  case \"$name\" in *[![:print:]]*|*'|'*|*'\\'*) echo 'X|unsupported_name'; continue;; esac\n"+
                "  [ \"${#name}\" -le 128 ] || { echo 'X|name_limit'; continue; }\n"+
                "  bytes=$((bytes+${#name}+3)); [ \"$bytes\" -le 60000 ] || { echo 'X|entry_limit'; break; }\n"+
                "  if [ -L \"$p\" ]; then echo \"L|$name\"; elif [ -d \"$p\" ]; then echo \"D|$name\"; elif [ -f \"$p\" ]; then echo \"F|$name\"; else echo \"O|$name\"; fi\ndone\necho END-NBTPM-PLUGIN-DIR\n";
        body+="[ -f "+quote(path)+" ] && [ ! -L "+quote(path)+" ] && [ -r "+quote(path)+" ] || exit 72\n";
        return body+(op==PluginOp.FILE?"exec cat "+quote(path)+"\n":"echo NBTPM-FILE-1\nls -ldn "+quote(path)+" || exit 74\necho END-NBTPM-FILE\n");
    }
    private static boolean pluginReadAllowed(String command){
        if(command==null)return false;
        String marker="# NBTPM-PLUGIN-READ ";int start=command.indexOf(marker);
        if(start<0)return false;
        int end=command.indexOf('\n',start);if(end<0 || end-start>1500)return false;
        try{
            String path=new String(java.util.Base64.getUrlDecoder().decode(command.substring(start+marker.length(),end)),java.nio.charset.StandardCharsets.UTF_8);
            for(boolean remote:new boolean[]{false,true})if(pluginCommand(remote,PluginOp.FILE,path).equals(command))return true;
        }catch(IllegalArgumentException refused){}
        return false;
    }
}
