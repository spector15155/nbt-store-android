package dev.nbt.workbench;

import java.nio.charset.StandardCharsets;

/** Same writable proof as nbt-aa-installer: remount, then a test file, not the mount exit code. */
final class WritableProbe {
    private WritableProbe() {}

    static String run(SshClient ssh) throws Exception {
        ssh.requireWiredInstall();
        SshClient.Result node = ssh.execute(BootstrapPreflight.NODE_PROBE, null, 15000);
        if (node.exitCode() != 0) throw new java.io.IOException("Node identification failed");
        String command = BootstrapPreflight.omapCommand(node.output());
        String script = """
            set -u
            [ "$(uname -s)" = QNX ] || exit 40
            case "$(uname -n)" in hu-omap|hu-omap.*) ;; *) exit 41 ;; esac
            mount -o remount rw /fs/sda0 || true
            mount -o remount,rw /fs/sda0 || true
            mount -o remount rw /fs/sda1 || true
            mount -o remount,rw /fs/sda1 || true
            mount -o remount rw / || true
            mount -o remount,rw / || true
            prove() {
              target=$1
              label=$2
              rm -f "$target"
              echo ok > "$target" 2>/dev/null || { echo "$label=STILL_READ_ONLY"; return 1; }
              got=$(cat "$target" 2>/dev/null || true)
              rm -f "$target"
              if [ "$got" = ok ]; then echo "$label=WRITABLE"; return 0; fi
              echo "$label=STILL_READ_ONLY"
              return 1
            }
            ok=0
            prove /fs/sda0/opt/.nbtaa_wtest SDA0 || ok=1
            prove /var/opt/.nbtaa_wtest VAR || ok=1
            exit $ok
            """;
        SshClient.Result result = ssh.execute(command, script.getBytes(StandardCharsets.US_ASCII), 20000);
        String text = result.output() + (result.stderr().isEmpty() ? "" : "\n" + result.stderr());
        if (result.exitCode() == 0 && result.output().contains("SDA0=WRITABLE") && result.output().contains("VAR=WRITABLE"))
            return "Fake system writable: both /fs/sda0 and /var/opt accepted a test file.\n" + text;
        return "Fake system writable is incomplete. Install needs both /fs/sda0 and /var/opt (/fs/sda1).\n" + text;
    }
}
