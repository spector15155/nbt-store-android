package dev.nbt.workbench;

import com.jcraft.jsch.ChannelSftp;
import com.jcraft.jsch.FakeAttrsFactory;
import com.jcraft.jsch.SftpATTRS;
import com.jcraft.jsch.SftpException;
import java.io.IOException;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** In-memory, allowlist-aware SFTP fixture backed by actual JSch attribute objects. */
final class FakeChannelSftp extends ChannelSftp {
    static final String[] FILES = {
        "/fs/sda0/opt/hmi/ID5/bin/HmiMain3D",
        "/fs/sda0/opt/hmi/ID5/lib/libAppFramework.A.so",
        "/fs/sda0/opt/hmi/ID5/lib/libCoreFramework.A.so"
    };
    private final SshClient ssh;
    private final String scenario;
    private final Map<String, Integer> fileLstatCount = new HashMap<>();
    final List<String> getPaths = new ArrayList<>();
    final List<String> lstatPaths = new ArrayList<>();
    boolean disconnected;

    FakeChannelSftp(SshClient ssh, String scenario) {
        this.ssh = ssh;
        this.scenario = scenario;
    }

    @Override public void connect(int timeout) { }

    @Override public SftpATTRS lstat(String remotePath) throws SftpException {
        lstatPaths.add(remotePath);
        String path = normalize(remotePath);
        if (scenario.equals("symlink") && path.equals(FILES[1])) return attrs(0, 0120777, 10);
        for (int i = 0; i < FILES.length; i++) {
            if (path.equals(FILES[i])) {
                int count = fileLstatCount.merge(path, 1, Integer::sum);
                int mtime = scenario.equals("changed") && i == 0 && count >= 4 ? 11 : 10;
                return attrs(payload(i).length, 0100644, mtime);
            }
        }
        if (isDirectory(path)) return attrs(0, 0040755, 10);
        throw new SftpException(SSH_FX_NO_SUCH_FILE, "not found");
    }

    @Override public void get(String remotePath, OutputStream output) throws SftpException {
        getPaths.add(remotePath);
        String path = normalize(remotePath);
        boolean allowed = false;
        for (String file : FILES) if (file.equals(path)) allowed = true;
        if (!allowed) throw new SftpException(SSH_FX_PERMISSION_DENIED, "unexpected read path");
        try {
            if (scenario.equals("cancel")) ssh.generation++;
            output.write(payload(index(path)));
        } catch (IOException e) {
            throw new SftpException(SSH_FX_FAILURE, e.toString(), e);
        }
    }

    @Override public void disconnect() { disconnected = true; }

    private static SftpATTRS attrs(long size, int typeAndMode, int mtime) {
        return FakeAttrsFactory.create(size, 0, 0, typeAndMode | 0644, mtime);
    }

    private static String normalize(String path) {
        return path.startsWith("/net/hu-omap/") ? path.substring("/net/hu-omap".length()) : path;
    }

    private static int index(String path) {
        for (int i = 0; i < FILES.length; i++) if (FILES[i].equals(path)) return i;
        return -1;
    }

    private static byte[] payload(int index) {
        byte[] bytes = new byte[64];
        bytes[0] = 0x7f; bytes[1] = 'E'; bytes[2] = 'L'; bytes[3] = 'F';
        bytes[4] = 1; bytes[5] = 1; bytes[18] = 40;
        byte[] marker = ("SYNTHETIC-FIRMWARE-CONTENT-" + index).getBytes(java.nio.charset.StandardCharsets.US_ASCII);
        System.arraycopy(marker, 0, bytes, 24, Math.min(marker.length, bytes.length - 24));
        return bytes;
    }

    private static boolean isDirectory(String path) {
        if (path.equals("/var") || path.equals("/var/opt")) return true;
        String[] roots = {"/fs", "/fs/sda0", "/fs/sda0/opt", "/fs/sda0/opt/hmi",
                "/fs/sda0/opt/hmi/ID5", "/fs/sda0/opt/hmi/ID5/bin", "/fs/sda0/opt/hmi/ID5/lib",
                "/fs/sda0/opt/hmi/ID5/data", "/fs/sda0/opt/hmi/ID5/data/ro",
                "/fs/sda0/opt/hmi/ID5/data/ro/Plugins"};
        for (String root : roots) if (root.equals(path)) return true;
        return false;
    }
}
