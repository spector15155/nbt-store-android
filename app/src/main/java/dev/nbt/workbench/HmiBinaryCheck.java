package dev.nbt.workbench;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.security.MessageDigest;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;

/** Read-only comparison of the running HMI binary with the ID5 file and the local plugin. */
final class HmiBinaryCheck {
    private HmiBinaryCheck() {}

    static String compare(SshClient ssh, File plugin, Consumer<String> progress) throws Exception {
        long generation = ssh.generation();
        progress.accept("Identifying QNX node");
        SshClient.Result probe = ssh.execute(BootstrapPreflight.NODE_PROBE, null, 15000);
        if (probe.exitCode() != 0) throw new IOException("Could not identify the SSH node");
        boolean remote = QnxReadCommands.throughOmap(BootstrapPreflight.omapCommand(probe.output()));
        String[] hashes = new String[QnxReadCommands.COMPARE_FILES.length];
        Set<String> defined = new HashSet<>();
        StringBuilder report = new StringBuilder();
        for (int i = 0; i < QnxReadCommands.COMPARE_FILES.length; i++) {
            if (generation != ssh.generation()) throw new IOException("SSH session changed");
            String path = QnxReadCommands.COMPARE_FILES[i];
            progress.accept("Reading " + path);
            File temp = File.createTempFile("nbt-hmi-", ".bin");
            temp.deleteOnExit();
            try {
                MessageDigest digest = MessageDigest.getInstance("SHA-256");
                try (FileOutputStream out = new FileOutputStream(temp)) {
                    SshClient.Result result = ssh.streamRead(QnxReadCommands.command(remote, QnxReadCommands.Kind.COMPARE, i), new java.io.OutputStream() {
                        public void write(int value) throws IOException { write(new byte[] {(byte) value}, 0, 1); }
                        public void write(byte[] data, int offset, int length) throws IOException {
                            digest.update(data, offset, length);
                            out.write(data, offset, length);
                        }
                    }, 80L * 1024 * 1024, 120000);
                    if (result.exitCode() != 0) {
                        report.append(path).append(" unread exit ").append(result.exitCode()).append('\n');
                        continue;
                    }
                }
                hashes[i] = hex(digest.digest());
                report.append(path).append('\n').append(hashes[i]).append('\n');
                if (i != 1) {
                    ElfSymbols.Table table = ElfSymbols.read(temp);
                    for (ElfSymbols.Symbol symbol : table.defined()) defined.add(symbol.name());
                    report.append("defined symbols ").append(table.defined().size()).append('\n');
                }
            } finally {
                if (!temp.delete()) temp.deleteOnExit();
            }
        }
        boolean hashesReady = hashes[0] != null && hashes[1] != null;
        if (!hashesReady) report.insert(0, "HMI_INCOMPLETE\n");
        else if (hashes[0].equals(hashes[1])) report.insert(0, "HMI_MATCH\n");
        else report.insert(0, "HMI_DIFFER\nThe running file and the ID5 file are different binaries.\n");
        if (plugin == null) {
            report.append("Plugin symbols were not checked because no store kit is selected.\n");
            return report.toString();
        }
        ElfSymbols.Table pluginTable = ElfSymbols.read(plugin);
        List<ElfSymbols.Symbol> required = ElfSymbols.globalUndefined(pluginTable);
        int hmiMissing = 0, runtime = 0;
        StringBuilder names = new StringBuilder();
        for (ElfSymbols.Symbol symbol : required) {
            if (defined.contains(symbol.name())) continue;
            if (!hmiSymbol(symbol.name())) { runtime++; continue; }
            hmiMissing++;
            if (hmiMissing <= 40) names.append(symbol.name()).append('\n');
        }
        report.append("plugin global undefined ").append(required.size()).append('\n');
        report.append("bmw symbols missing from the compared binaries ").append(hmiMissing).append('\n');
        report.append(names);
        if (hmiMissing > 40) report.append("and ").append(hmiMissing - 40).append(" more\n");
        report.append("runtime symbols left to libc, libstdc++ or libcrypto ").append(runtime).append('\n');
        return report.toString();
    }

    private static boolean hmiSymbol(String name) { return name.contains("bmw"); }
    private static String hex(byte[] bytes) {
        StringBuilder text = new StringBuilder();
        for (byte value : bytes) text.append(String.format(java.util.Locale.ROOT, "%02x", value & 255));
        return text.toString();
    }
}
