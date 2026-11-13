package dev.nbt.workbench;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.function.Consumer;

public final class HuReportCollectorDriver {
    private static void meta(String key, String value) {
        System.out.println("META\t" + key + "\t" + Base64.getEncoder().encodeToString(value.getBytes(StandardCharsets.UTF_8)));
    }

    public static void main(String[] args) throws Exception {
        String scenario = args[0];
        String node = args.length > 1 ? args[1] : "hu-omap";
        SshClient ssh = new SshClient(scenario, node);
        try {
            HuDiagnosticReport report = HuReportCollector.collect(ssh, "test-version", new Consumer<String>() {
                @Override public void accept(String ignored) { }
            });
            System.out.println("REPORT\t" + report.json());
        } catch (Exception e) {
            System.out.println("ERROR\t" + e.getClass().getSimpleName() + "\t" + e.getMessage());
        }
        meta("streamed",String.join("\u001f",ssh.streamedPaths));
        meta("commands", String.join("\u001f", ssh.commands));
        meta("inputs", String.join("\u001e", ssh.inputs));
        meta("gets", ssh.channel == null ? "" : String.join("\u001f", ssh.channel.getPaths));
        meta("lstats", ssh.channel == null ? "" : String.join("\u001f", ssh.channel.lstatPaths));
        meta("disconnected", ssh.channel != null && ssh.channel.disconnected ? "true" : "false");
    }
}
