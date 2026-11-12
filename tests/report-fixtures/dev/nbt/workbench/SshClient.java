package dev.nbt.workbench;

import com.jcraft.jsch.ChannelSftp;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/** Minimal same-package SSH fake for the report collector; never opens a socket. */
final class SshClient {
    private final String scenario;
    private final String node;
    final List<String> commands = new ArrayList<>();
    final List<String> inputs = new ArrayList<>();
    long generation;
    FakeChannelSftp channel;

    SshClient(String scenario, String node) {
        this.scenario = scenario;
        this.node = node;
    }

    long generation() { return generation; }

    Result execute(String command, byte[] stdin, int timeoutMillis) {
        commands.add(command);
        inputs.add(stdin == null ? "" : new String(stdin, StandardCharsets.US_ASCII));
        if (commands.size() == 1) return new Result(0, "QNX\n" + node + "\n");
        if (scenario.equals("runtimeSecret")) {
            return new Result(0, "QNX\nVIN-9f8180 PRIVATE-MARKER\narmv7\n");
        }
        return new Result(0, "QNX\n7.1.0\narmv7\n");
    }

    ChannelSftp openReportChannel() throws IOException {
        if (scenario.equals("sftpUnavailable")) throw new IOException("PRIVATE-SFTP-ERROR-MARKER");
        channel = new FakeChannelSftp(this, scenario);
        return channel;
    }

    record Result(int exitCode, String output) { }
}
