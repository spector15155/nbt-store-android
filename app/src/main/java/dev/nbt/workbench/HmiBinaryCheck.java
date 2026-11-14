package dev.nbt.workbench;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.security.MessageDigest;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;

/** Read-only comparison of fixed firmware paths and the local plugin; not a runtime ABI approval. */
final class HmiBinaryCheck {
    private HmiBinaryCheck() {}

    static String compare(SshClient ssh, File plugin, Consumer<String> progress) throws Exception {
        return compare(ssh,plugin,progress,System.nanoTime()+java.util.concurrent.TimeUnit.MINUTES.toNanos(3));
    }

    static String compare(SshClient ssh, File plugin, Consumer<String> progress, long deadline) throws Exception {
        long generation = ssh.generation();
        progress.accept("Identifying QNX node");
        SshClient.Result probe = ssh.execute(BootstrapPreflight.NODE_PROBE, null, timeout(deadline,15000));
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
                    }, 80L * 1024 * 1024, timeout(deadline,120000));
                    if (result.exitCode() != 0) {
                        report.append(path).append(" unread exit ").append(result.exitCode()).append('\n');
                        continue;
                    }
                }
                hashes[i] = hex(digest.digest());
                report.append(path).append('\n').append(hashes[i]).append('\n');
                if (i != 0) {
                    try {
                        ElfSymbols.Table table = ElfSymbols.read(temp);
                        for (ElfSymbols.Symbol symbol : table.defined()) defined.add(symbol.name());
                        report.append("defined symbols ").append(table.defined().size()).append('\n');
                    } catch (IOException unavailable) {
                        report.append("symbol table unavailable; ABI coverage incomplete\n");
                    }
                }
            } finally {
                if (!temp.delete()) temp.deleteOnExit();
            }
        }
        if (generation != ssh.generation()) throw new IOException("SSH session changed; firmware comparison discarded");
        boolean requiredReady = hashes[1] != null && hashes[2] != null && hashes[3] != null;
        report.insert(0, requiredReady ? "HMI_REQUIRED_FILES_READ\n" : "HMI_REQUIRED_FILES_INCOMPLETE\n");
        if (hashes[0] == null) report.append("Optional bin/zipped/HmiMain3D copy unavailable; this does not make the required file collection incomplete.\n");
        else if (hashes[1] != null) report.append(hashes[0].equals(hashes[1]) ? "The two fixed HMI paths match.\n" : "The two fixed HMI paths differ.\n");
        if(hashes[4]==null)report.append("Runtime-path candidate /opt/hmi/bin/zipped/HmiMain3D unreadable; inspect PATH_LAYOUT for links.\n");
        else if(hashes[1]!=null)report.append(hashes[4].equals(hashes[1])?"Runtime-path candidate and ID5 file hashes match.\n":"Runtime-path candidate and ID5 file hashes differ.\n");
        report.append("These are file observations, not proof of which binary HMI mapped, ABI compatibility or recovery.\n");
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
    private static int timeout(long deadline,int maximum)throws IOException{
        long left=java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(deadline-System.nanoTime());
        if(left<1)throw new IOException("Firmware comparison deadline reached");
        return (int)Math.min(left,maximum);
    }
    private static String hex(byte[] bytes) {
        StringBuilder text = new StringBuilder();
        for (byte value : bytes) text.append(String.format(java.util.Locale.ROOT, "%02x", value & 255));
        return text.toString();
    }
}
