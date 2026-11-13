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
            mount -o remount rw / || true
            mount -o remount,rw / || true
            target=/fs/sda0/opt/.nbtaa_wtest
            rm -f "$target"
            echo ok > "$target" || { echo STILL_READ_ONLY; exit 1; }
            got=$(cat "$target" 2>/dev/null || true)
            rm -f "$target"
            if [ "$got" = ok ]; then echo WRITABLE; else echo STILL_READ_ONLY; exit 1; fi
            """;
        SshClient.Result result = ssh.execute(command, script.getBytes(StandardCharsets.US_ASCII), 20000);
        String text = result.output() + (result.stderr().isEmpty() ? "" : "\n" + result.stderr());
        if (result.exitCode() == 0 && result.output().contains("WRITABLE"))
            return "Fake system writable: the test file was written on /fs/sda0/opt.\n" + text;
        return "Fake system writable did not stick. The volume is still read-only.\n" + text;
    }
}
