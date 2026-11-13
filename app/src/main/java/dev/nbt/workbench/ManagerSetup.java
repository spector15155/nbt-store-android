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
    static String install(SshClient ssh,ManagerBundle.ImportedBundle bundle,Plan plan,String operation,String template,Consumer<String> progress) throws Exception {
        ssh.requireWiredInstall();
        if(!operation.matches("[0-9a-f]{32}")) throw new IOException("Invalid setup operation");
        String installer=installScript(operation,bundle.digest(),template);
        ManagerBundle.revalidate(bundle);
        checkSession(ssh,plan);
        if(System.nanoTime()-plan.createdNanos()>60_000_000_000L) throw new IOException("Precheck expired; run it again");
        Plan fresh=inspect(ssh);
        if(fresh.session()!=plan.session() || !fresh.command().equals(plan.command()) || fresh.report().blocked())
            throw new IOException("Connection or recovery state blocks initial setup");
        ssh.verifyInstallParents(plan.command().startsWith("on "));
        String ram="/dev/shmem/nbtpm-setup-"+operation;
        String transfer=(plan.command().startsWith("on ")?"/net/hu-omap":"")+ram;
        progress.accept("Creating private RAM staging directory");
        String create="set -eu\numask 077\n[ \"$(uname -s)\" = QNX ] || exit 40\ncase \"$(uname -n)\" in hu-omap|hu-omap.*) ;; *) exit 41 ;; esac\n"+
            "[ -d /dev/shmem ] && [ ! -L /dev/shmem ] || exit 42\n[ ! -e '"+ram+"' ] && [ ! -L '"+ram+"' ] || exit 43\nmkdir '"+ram+"'\n";
        requireSuccess(ssh.execute(plan.command(),create.getBytes(StandardCharsets.US_ASCII),15000),"RAM staging creation");
        for(File file:bundle.files()) {
            checkSession(ssh,plan);
            progress.accept("Transferring and verifying "+file.getName());
            ssh.uploadRam(file,transfer,file.getName(),32*1024*1024);
        }
        checkSession(ssh,plan);
        progress.accept("Installing manager into final paths; do not switch off power");
        SshClient.Result result=ssh.execute(plan.command(),installer.getBytes(StandardCharsets.US_ASCII),120000);
        requireSuccess(result,"Initial manager installation");
        if(!result.output().trim().equals("INSTALLED_STARTUP_BLOCKED="+operation)) throw new IOException("Unexpected completion response; inspect operation "+operation+" before retrying");
        return "/fs/sda0/opt/nbtpm";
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
    private static void checkSession(SshClient ssh,Plan plan) throws IOException {
        if(!ssh.isConnected() || ssh.generation()!=plan.session() || Thread.currentThread().isInterrupted()) throw new IOException("SSH session changed or setup cancelled; no automatic retry");
    }
    private static void requireSuccess(SshClient.Result result,String operation) throws IOException {
        if(result.exitCode()!=0) throw new IOException(operation+" failed (exit "+result.exitCode()+"). No automatic retry. "+result.output());
    }
}
