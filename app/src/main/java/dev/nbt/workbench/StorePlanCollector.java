package dev.nbt.workbench;

import java.io.IOException;
import java.time.Instant;
import java.util.function.Consumer;

/** Read-only firmware report plus store-readiness facts. No upload, remount, install or process control. */
final class StorePlanCollector {
    static final class Result {
        final byte[] json;
        final String summary;
        Result(byte[] json, String summary) { this.json = json; this.summary = summary; }
    }

    private StorePlanCollector() {}

    static Result collect(SshClient ssh, String appVersion, Consumer<String> progress) throws Exception {
        HuDiagnosticReport hu = HuReportCollector.collect(ssh, appVersion, progress);
        String readiness;
        String readinessSummary;
        try {
            progress.accept("Reading USB mounts, tools, volume text and boot-file markers...");
            long generation = ssh.generation();
            SshClient.Result probe = ssh.execute(BootstrapPreflight.NODE_PROBE, null, 15000);
            if (probe.exitCode() != 0) throw new IOException("Could not identify the SSH node for store readiness");
            if (ssh.generation() != generation) throw new IOException("SSH session changed during store readiness");
            boolean remote = QnxReadCommands.throughOmap(BootstrapPreflight.omapCommand(probe.output()));
            SshClient.Result result = ssh.execute(QnxReadCommands.command(remote, QnxReadCommands.Kind.STORE, 0), null, 20000);
            if (ssh.generation() != generation) throw new IOException("SSH session changed during store readiness");
            if (result.exitCode() != 0) {
                readiness = StoreReadiness.errorJson("store_ready_exit_" + result.exitCode());
                readinessSummary = "Store readiness script exited " + result.exitCode() + ".";
            } else {
                StoreReadiness parsed = StoreReadiness.parse(result.output());
                readiness = parsed.json();
                readinessSummary = parsed.summary();
            }
        } catch (Exception e) {
            readiness = StoreReadiness.errorJson(e.getMessage());
            readinessSummary = "Store readiness did not finish. The firmware section is still included.";
        }
        String json = StoreReadiness.plan(appVersion, Instant.now().toString(), hu.json(), readiness);
        String summary = hu.summary() + "\n" + readinessSummary
                + "\n\nSave store plan JSON and send that file back. Nothing was installed. This is not approval to start the store.";
        return new Result(json.getBytes(java.nio.charset.StandardCharsets.UTF_8), summary);
    }
}
