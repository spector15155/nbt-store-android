package dev.nbt.workbench;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.function.Consumer;

/** Initial final-path installation. Native HMI startup gates and boot files are not changed. */
final class ManagerSetup {
    record Plan(String command,long session,long createdNanos,BootstrapPreflight.Report report) { }
    static Plan inspect(SshClient ssh) throws Exception {
        long session=ssh.generation();
        SshClient.Result probe=ssh.execute(BootstrapPreflight.NODE_PROBE,null,15000);
        requireSuccess(probe,"SSH node identification");
        String command=BootstrapPreflight.omapCommand(probe.output());
        SshClient.Result check=ssh.execute(command,BootstrapPreflight.scriptBytes(),20000);
        requireSuccess(check,"Head unit precheck");
        BootstrapPreflight.Report report=BootstrapPreflight.parse(check.output());
        if(session!=ssh.generation()) throw new IOException("SSH connection changed during precheck");
        return new Plan(command,session,System.nanoTime(),report);
    }
    static String newOperation() { return UUID.randomUUID().toString().replace("-",""); }
    static String install(SshClient ssh,ManagerBundle.ImportedBundle bundle,Plan plan,String operation,String template,Consumer<String> progress)throws Exception {
        ssh.requireWiredInstall();String installer=installScript(operation,bundle.digest(),template);
        ManagerBundle.revalidate(bundle);checkSession(ssh,plan);
        if(System.nanoTime()-plan.createdNanos()>60_000_000_000L)throw new IOException("Precheck expired; run it again");
        Plan fresh=inspect(ssh);
        if(fresh.session()!=plan.session() || !fresh.command().equals(plan.command()) || fresh.report().blocked())throw new IOException("Connection or recovery state blocks initial setup");
        boolean remote=plan.command().startsWith("on ");String stage=StagingTarget.directory(operation,false,remote);
        int helpers=0;
        for(File file:bundle.files())if(helperFile(file.getName())){StagingTarget.parse(stage,file.getName());helpers++;}
        if(helpers!=4)throw new IOException("Diagnostic kit is incomplete");
        ssh.verifyInstallParents(remote);
        try(StagingTransaction transaction=new StagingTransaction(ssh,plan.command())){
            progress.accept("Creating private diagnostic staging directory");transaction.begin(stage);
            for(File file:bundle.files())if(helperFile(file.getName())){
                checkSession(ssh,plan);progress.accept("Transferring and verifying "+file.getName());
                ssh.uploadRam(file,stage,file.getName(),ManagerBundle.MAX_FILE_BYTES);
            }
            checkSession(ssh,plan);ManagerBundle.revalidate(bundle);
            progress.accept("Installing diagnostics into /opt/nbtpm. The HMI plugin is not copied.");
            SshClient.Result result=ssh.execute(plan.command(),installer.getBytes(StandardCharsets.US_ASCII),120000);
            requireSuccess(result,"Diagnostic installation");
            if(!result.output().trim().equals("INSTALLED_HELPER_ONLY="+operation))throw new IOException("Unexpected completion response; inspect operation "+operation+" before retrying");
        }
        return "/fs/sda0/opt/nbtpm";
    }
    static String installPlugin(SshClient ssh,ManagerBundle.ImportedBundle bundle,String operation,String template,Consumer<String> progress)throws Exception {
        ssh.requireWiredInstall();String installer=installScript(operation,bundle.digest(),template);
        ManagerBundle.revalidate(bundle);Plan plan=inspect(ssh);BootstrapPreflight.Report state=plan.report();
        if(state.pending() || state.uncertain() || state.manager() || state.setupLock() || state.guardState())throw new IOException("Existing plugin or unresolved operation blocks plugin installation; inspect state before retrying");
        if(!state.androidAuto())throw new IOException("The existing NbtAad plugin was not found; this installation adapter is not qualified for that layout");
        boolean remote=plan.command().startsWith("on ");String stage=StagingTarget.directory(operation,true,remote);
        int files=0;
        for(File file:bundle.files())if(pluginFile(file.getName())){StagingTarget.parse(stage,file.getName());files++;}
        if(files!=5)throw new IOException("Plugin kit is incomplete");
        String pluginGuard="set -eu\n[ ! -e /fs/sda0/opt/nbtpm-plugin.lock ] && [ ! -L /fs/sda0/opt/nbtpm-plugin.lock ] || { echo 'Unresolved plugin operation: inspect /fs/sda0/opt/nbtpm-plugin.lock' >&2; exit 48; }\n";
        requireSuccess(ssh.execute(plan.command(),pluginGuard.getBytes(StandardCharsets.US_ASCII),15000),"Plugin operation check");
        ssh.verifyInstallParents(remote);boolean publicationAttempted=false;
        try(StagingTransaction transaction=new StagingTransaction(ssh,plan.command())){
            progress.accept("Creating private plugin staging directory");transaction.beginPlugin(stage);
            for(File file:bundle.files())if(pluginFile(file.getName())){
                checkSession(ssh,plan);progress.accept("Transferring and verifying "+file.getName());
                ssh.uploadRam(file,stage,file.getName(),ManagerBundle.MAX_FILE_BYTES);
            }
            checkSession(ssh,plan);ManagerBundle.revalidate(bundle);
            progress.accept("Publishing the five verified plugin files next to NbtAad. HMI is not restarted.");publicationAttempted=true;
            SshClient.Result result=ssh.execute(plan.command(),installer.getBytes(StandardCharsets.US_ASCII),120000);
            requireSuccess(result,"Plugin file installation");
            if(!result.output().trim().equals("PLUGIN_INSTALLED="+operation))throw new IOException("Unexpected plugin completion response");
        }catch(Exception failure){
            String phase=publicationAttempted?"Publication was attempted; inspect the target and operation receipt before any retry":"No plugin publication command was sent; staging is retained for inspection";
            IOException error=new IOException("Plugin installation "+operation+": "+phase+". "+failure.getMessage(),failure);
            for(Throwable cleanup:failure.getSuppressed())error.addSuppressed(cleanup);throw error;
        }
        return "/fs/sda0/opt/hmi/ID5/data/ro/Plugins/NpmManager";
    }
    static String installScript(String operation,String digest,String template) throws IOException {
        if(!operation.matches("[0-9a-f]{32}") || !digest.matches("[0-9a-f]{64}"))throw new IOException("Invalid install identity");
        if(template==null || template.length()>120000 || !template.contains("__OPERATION__") || !template.contains("__DIGEST__"))throw new IOException("Missing packaged installer");
        return template.replace("__OPERATION__",operation).replace("__DIGEST__",digest);
    }
    // Legacy inactive staging format, retained for old receipts and regression fixtures.
    static String publishScript(String operation,String digest) throws IOException {
        if(!operation.matches("[0-9a-f]{32}") || !digest.matches("[0-9a-f]{64}")) throw new IOException("Invalid setup identity");
        String ram="/dev/shmem/nbtpm-setup-"+operation;
        String destination="/var/opt/nbtpm-stage-"+operation;
        return """
            set -eu
            umask 077
            [ "$(uname -s)" = QNX ] || exit 40
            case "$(uname -n)" in hu-omap|hu-omap.*) ;; *) exit 41 ;; esac
            for p in /var /var/opt /dev /dev/shmem; do
                [ -d "$p" ] && [ ! -L "$p" ] || exit 42
            done
            """+"r='"+ram+"'\nd='"+destination+"'\n"+"""
            [ -d "$r" ] && [ ! -L "$r" ] || exit 43
            [ ! -e "$d" ] && [ ! -L "$d" ] || exit 44
            [ ! -e "$d.incoming" ] && [ ! -L "$d.incoming" ] || exit 45
            mkdir "$d.incoming"
            for f in bootstrap.npm nbtpm-inspect nbtpm nbtpm-boot-guard libNpmManager.so NpmManager.manifest NpmManager.xml NpmManager_ALL_Texts.zip NpmManager_ALL_Images.zip; do
                [ -f "$r/$f" ] && [ ! -L "$r/$f" ] && [ -s "$r/$f" ] || exit 46
                cp "$r/$f" "$d.incoming/$f"
                chmod 600 "$d.incoming/$f"
                diff "$r/$f" "$d.incoming/$f" >/dev/null || exit 47
            done
            """+"echo 'NBTPM-STAGED-1' > \"$d.incoming/state.txt\"\necho 'operation="+operation+"' >> \"$d.incoming/state.txt\"\necho 'digest="+digest+"' >> \"$d.incoming/state.txt\"\necho 'activation=blocked' >> \"$d.incoming/state.txt\"\n"+"""
            if command -v sync >/dev/null 2>&1; then sync; fi
            mv "$d.incoming" "$d"
            if command -v sync >/dev/null 2>&1; then sync; fi
            """+"echo 'STAGED_INACTIVE="+operation+"'\n";
    }
    static String remove(SshClient ssh) throws Exception {
        ssh.requireWiredInstall();
        String id=newOperation();
        SshClient.Result probe=ssh.execute(BootstrapPreflight.NODE_PROBE,null,15000);
        if(probe.exitCode()!=0) throw new IOException("Could not identify the SSH node");
        String command=BootstrapPreflight.omapCommand(probe.output());
        byte[] script=("set -u\nLC_ALL=C\nexport LC_ALL\n"+
            "[ \"$(uname -s)\" = QNX ] || exit 40\ncase \"$(uname -n)\" in hu-omap|hu-omap.*) ;; *) exit 41 ;; esac\n"+
            "mount -o remount rw /fs/sda0 || true\nmount -o remount,rw /fs/sda0 || true\n"+
            "mount -o remount rw /fs/sda1 || true\nmount -o remount,rw /fs/sda1 || true\n"+
            "dest=/fs/sda0/opt/nbtpm-removed-"+id+"\n"+
            "[ ! -e \"$dest\" ] && [ ! -L \"$dest\" ] || exit 43\nmkdir \"$dest\" || exit 44\n"+
            "move_if() { if [ -e \"$1\" ] || [ -L \"$1\" ]; then mv \"$1\" \"$2\" || exit 45; fi; }\n"+
            "move_if /fs/sda0/opt/hmi/ID5/data/ro/Plugins/NpmManager \"$dest/NpmManager\"\n"+
            "move_if /fs/sda0/opt/nbtpm \"$dest/nbtpm\"\n"+
            "move_if /var/opt/nbtpm \"$dest/var-nbtpm\"\n"+
            "move_if /var/opt/nbtpm-bootstrap.lock \"$dest/bootstrap.lock\"\n"+
            "move_if /fs/sda0/opt/nbtpm-bootstrap \"$dest/nbtpm-bootstrap\"\n"+
            "for d in /fs/sda0/opt/nbtpm-setup-* /var/opt/nbtpm-setup-* /var/opt/nbtpm-bootstrap-*.state /var/opt/nbtpm-bootstrap-*.lock-done /var/opt/nbtpm-bootstrap-*.lock-failed; do\n"+
            "  [ -e \"$d\" ] || [ -L \"$d\" ] || continue\n"+
            "  base=${d##*/}\n"+
            "  mv \"$d\" \"$dest/$base\" || exit 46\n"+
            "done\n"+
            "mount -o remount ro /fs/sda1 || true\nmount -o remount ro /fs/sda0 || true\n"+
            "echo REMOVED="+id+"\n").getBytes(java.nio.charset.StandardCharsets.US_ASCII);
        SshClient.Result result=ssh.execute(command,script,120000);
        if(result.exitCode()!=0 || !result.output().contains("REMOVED="+id))
            throw new IOException("Remove failed (exit "+result.exitCode()+"). "+result.output()+"\n"+result.stderr());
        return "Store files moved aside to /fs/sda0/opt/nbtpm-removed-"+id+"\nAndroid Auto was not removed.\n"+result.output();
    }
    static boolean asideName(String name){
        if(name==null || !name.startsWith("nbtpm-removed-") || name.length()!="nbtpm-removed-".length()+32)return false;
        for(int i="nbtpm-removed-".length();i<name.length();i++){
            char c=name.charAt(i);
            if(!((c>='0' && c<='9') || (c>='a' && c<='f')))return false;
        }
        return true;
    }
    static String allowOneStart(SshClient ssh) throws Exception {
        ssh.requireWiredInstall();
        SshClient.Result probe=ssh.execute(BootstrapPreflight.NODE_PROBE,null,15000);
        if(probe.exitCode()!=0) throw new IOException("Could not identify the SSH node");
        String command=BootstrapPreflight.omapCommand(probe.output());
        SshClient.Result capability=ssh.execute(command,guardScript("capabilities").getBytes(StandardCharsets.US_ASCII),15000);
        if(capability.exitCode()!=0 || !capability.output().trim().equals("NBTPM-GUARD-2 settings-operation-lock"))
            throw new IOException("The installed guard needs the settings-lock update (bundled store 0.1.2-dev). No arm was requested. Use the current bundled kit to replace the installed diagnostics before allowing a start.\n"+capability.stderr());
        SshClient.Result status=ssh.execute(command,guardScript("status").getBytes(java.nio.charset.StandardCharsets.US_ASCII),30000);
        if(status.exitCode()!=0) throw new IOException("Guard status failed (exit "+status.exitCode()+"). No arm was written.\n"+status.output()+"\n"+status.stderr());
        String line=guardLine(status.output());
        if(flag(line,"hmi_arm") && !flag(line,"disabled") && !flag(line,"usb_stop"))
            return "An arm file already exists. No new arm was issued. Check start permission; Start store once verifies its timestamp and files before sending.";
        if(flag(line,"disabled") || flag(line,"attempt") || flag(line,"usb_stop"))
            throw new IOException("A previous trial, disable flag or safe-mode marker is present. No new arm was written.\n"+line);
        if(!flag(line,"manifest")) throw new IOException("NpmManager.manifest is not installed. No arm was written.\n"+line);
        if(!flag(line,"trial")){
            SshClient.Result armed=ssh.execute(command,guardScript("arm").getBytes(java.nio.charset.StandardCharsets.US_ASCII),120000);
            if(armed.exitCode()!=0 || !armed.output().contains("ARMED:"))
                throw new IOException("Could not prepare the one-shot trial (exit "+armed.exitCode()+").\n"+armed.output()+"\n"+armed.stderr());
        }
        SshClient.Result gate=ssh.execute(command,guardScript("gate").getBytes(java.nio.charset.StandardCharsets.US_ASCII),120000);
        if(gate.exitCode()!=0 || !gate.output().contains("TRIAL_ALLOWED:"))
            throw new IOException("The 60-second arm was not issued (exit "+gate.exitCode()+").\n"+gate.output()+"\n"+gate.stderr());
        return "One start is allowed for 60 seconds. Press Start store once now. Autostart was not changed.\n"+gate.output().trim();
    }
    private static String guardScript(String action) throws IOException {
        if(!action.equals("status") && !action.equals("arm") && !action.equals("gate") && !action.equals("capabilities")) throw new IOException("Refused guard action");
        return "set -eu\nLC_ALL=C\nexport LC_ALL\n"+
            "[ \"$(uname -s)\" = QNX ] || exit 40\ncase \"$(uname -n)\" in hu-omap|hu-omap.*) ;; *) exit 41 ;; esac\n"+
            "tool=/fs/sda0/opt/nbtpm/nbtpm-boot-guard\n"+
            "[ -f \"$tool\" ] && [ ! -L \"$tool\" ] && [ -x \"$tool\" ] || exit 44\n"+
            "exec \"$tool\" "+action+"\n";
    }
    private static String guardLine(String output) throws IOException {
        return StoreStartPermission.statusLine(output);
    }
    private static boolean flag(String line,String name) throws IOException {
        String key=name+"=";int at=line.indexOf(key);
        if(at<0 || at+key.length()>=line.length()) throw new IOException("Guard status is missing "+name+". No arm was written.");
        char value=line.charAt(at+key.length());
        if(value!='0' && value!='1') throw new IOException("Guard status has a bad "+name+" value. No arm was written.");
        return value=='1';
    }
    static java.util.List<String> listRemoved(SshClient ssh) throws Exception {
        ssh.requireWiredInstall();
        SshClient.Result probe=ssh.execute(BootstrapPreflight.NODE_PROBE,null,15000);
        if(probe.exitCode()!=0) throw new IOException("Could not identify the SSH node");
        String command=BootstrapPreflight.omapCommand(probe.output());
        byte[] script=("set -eu\nLC_ALL=C\nexport LC_ALL\n"+
            "[ \"$(uname -s)\" = QNX ] || exit 40\ncase \"$(uname -n)\" in hu-omap|hu-omap.*) ;; *) exit 41 ;; esac\n"+
            "[ -d /fs/sda0/opt ] && [ ! -L /fs/sda0/opt ] || exit 42\n"+
            "count=0\n"+
            "for d in /fs/sda0/opt/nbtpm-removed-*; do\n"+
            "  [ -e \"$d\" ] || continue\n"+
            "  base=${d##*/}\n"+
            "  id=${base#nbtpm-removed-}\n"+
            "  [ \"$base\" != \"$id\" ] && [ \"${#id}\" -eq 32 ] || continue\n"+
            "  case \"$id\" in *[!0-9a-f]*) continue ;; esac\n"+
            "  [ -d \"$d\" ] && [ ! -L \"$d\" ] || continue\n"+
            "  echo \"ASIDE $base\"\n"+
            "  count=$((count+1))\n"+
            "  [ \"$count\" -le 32 ] || exit 49\n"+
            "done\n"+
            "echo ASIDE_COUNT=$count\n").getBytes(java.nio.charset.StandardCharsets.US_ASCII);
        SshClient.Result result=ssh.execute(command,script,30000);
        if(result.exitCode()!=0) throw new IOException("Could not list aside copies (exit "+result.exitCode()+"). Nothing was deleted.\n"+result.stderr());
        java.util.ArrayList<String> names=new java.util.ArrayList<>();
        int reported=-1;
        for(String line:result.output().split("\\r?\\n")){
            if(line.startsWith("ASIDE ")){
                String name=line.substring(6);
                if(!asideName(name) || names.contains(name)) throw new IOException("Refused an unexpected aside name. Nothing was deleted.");
                names.add(name);
            }else if(line.startsWith("ASIDE_COUNT=")){
                reported=Integer.parseInt(line.substring("ASIDE_COUNT=".length()));
            }else if(!line.isEmpty()) throw new IOException("Refused unexpected list output. Nothing was deleted.");
        }
        if(reported!=names.size() || names.size()>32) throw new IOException("Aside list is inconsistent. Nothing was deleted.");
        return names;
    }
    static String deleteRemoved(SshClient ssh,java.util.List<String> names) throws Exception {
        if(names==null || names.isEmpty() || names.size()>32) throw new IOException("No confirmed aside copies to delete");
        java.util.LinkedHashSet<String> unique=new java.util.LinkedHashSet<>();
        for(String name:names){if(!asideName(name) || !unique.add(name)) throw new IOException("Refused an unexpected aside name. Nothing was deleted.");}
        ssh.requireWiredInstall();
        SshClient.Result probe=ssh.execute(BootstrapPreflight.NODE_PROBE,null,15000);
        if(probe.exitCode()!=0) throw new IOException("Could not identify the SSH node");
        String command=BootstrapPreflight.omapCommand(probe.output());
        String script=deleteRemovedScript(new java.util.ArrayList<>(unique));
        SshClient.Result result=ssh.execute(command,script.getBytes(StandardCharsets.US_ASCII),120000);
        if(result.exitCode()!=0 || !result.output().trim().equals("DELETED="+unique.size()))
            throw new IOException("Cleanup incomplete (exit "+result.exitCode()+"). Some copies may already have been deleted. "+result.output()+"\n"+result.stderr());
        return "Deleted "+unique.size()+" old "+(unique.size()==1?"copy":"copies")+". Current store files, Android Auto and new updater backups were not removed.";
    }
    static String deleteRemovedScript(java.util.List<String> names)throws IOException {
        if(names==null || names.isEmpty() || names.size()>32)throw new IOException("No confirmed old copies to delete");
        java.util.LinkedHashSet<String> unique=new java.util.LinkedHashSet<>();
        for(String name:names)if(!asideName(name) || !unique.add(name))throw new IOException("Refused an unexpected old copy name");
        StringBuilder script=new StringBuilder("set -eu\nLC_ALL=C\nexport LC_ALL\n");
        script.append("[ \"$(uname -s)\" = QNX ] || exit 40\ncase \"$(uname -n)\" in hu-omap|hu-omap.*) ;; *) exit 41 ;; esac\n");
        script.append(BootstrapPreflight.ROOT_CHECK);
        script.append("for p in /fs /fs/sda0 /fs/sda0/opt; do [ -d \"$p\" ] && [ ! -L \"$p\" ] || exit 42; done\n");
        script.append("for p in /var/opt/nbtpm/volume-uncertain /fs/sda0/opt/nbtpm/pending /var/opt/nbtpm-bootstrap.lock /fs/sda0/opt/nbtpm-plugin.lock; do [ ! -e \"$p\" ] && [ ! -L \"$p\" ] || { echo 'Resolve the unfinished operation before cleanup' >&2; exit 43; }; done\n");
        script.append("rw_attempted=0\nfinished=0\ncleanup() {\n  result=$?\n  trap - 0 1 2 15\n  if [ \"$rw_attempted\" -eq 1 ]; then\n    if ! mount -o remount ro /fs/sda0 && ! mount -o remount,ro /fs/sda0; then\n      echo 'CLEANUP-FAILED: read-only remount unconfirmed' >&2\n      result=1\n    fi\n  fi\n");
        script.append("  if [ \"$result\" -eq 0 ] && [ \"$finished\" -eq 1 ]; then echo DELETED=").append(unique.size()).append("; fi\n  exit \"$result\"\n}\ntrap cleanup 0\ntrap 'exit 1' 1 2 15\n");
        script.append("rw_attempted=1\nmount -o remount rw /fs/sda0 || true\nmount -o remount,rw /fs/sda0 || true\n");
        script.append("purge() {\n  id=${1#nbtpm-removed-}\n  [ \"$1\" != \"$id\" ] && [ \"${#id}\" -eq 32 ] || exit 50\n  case \"$id\" in *[!0-9a-f]*) exit 50 ;; esac\n  d=/fs/sda0/opt/$1\n  [ -d \"$d\" ] && [ ! -L \"$d\" ] || exit 51\n  rm -rf \"$d\"\n  [ ! -e \"$d\" ] && [ ! -L \"$d\" ] || exit 52\n}\n");
        for(String name:unique)script.append("purge ").append(name).append('\n');
        script.append("finished=1\n");return script.toString();
    }
    private static boolean pluginFile(String name) {
        return "libNpmManager.so".equals(name) || "NpmManager.manifest".equals(name) || "NpmManager.xml".equals(name)
            || "NpmManager_ALL_Texts.zip".equals(name) || "NpmManager_ALL_Images.zip".equals(name);
    }
    private static boolean helperFile(String name) {
        return "bootstrap.npm".equals(name) || "nbtpm-inspect".equals(name) || "nbtpm".equals(name) || "nbtpm-boot-guard".equals(name);
    }
    private static void checkSession(SshClient ssh,Plan plan) throws IOException {
        if(!ssh.isConnected() || ssh.generation()!=plan.session() || Thread.currentThread().isInterrupted()) throw new IOException("SSH session changed or setup cancelled; no automatic retry");
    }
    private static void requireSuccess(SshClient.Result result,String operation) throws IOException {
        if(result.exitCode()!=0) throw new IOException(operation+" failed (exit "+result.exitCode()+"). No automatic retry. "+result.output()+"\n"+result.stderr());
    }
}
