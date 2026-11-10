package dev.nbt.workbench;

import android.net.Network;
import com.jcraft.jsch.*;
import java.io.*;
import java.net.*;
import java.security.MessageDigest;
import java.util.Base64;

final class SshClient implements AutoCloseable {
    private volatile Session session;
    void connect(Network network, String host, int port, String user, String password, String pin, boolean legacy) throws Exception {
        close(); Commands.host(host); Commands.pin(pin);
        if (port < 1 || port > 65535 || !user.matches("[a-zA-Z0-9_-]{1,32}")) throw new IllegalArgumentException("Invalid port or username");
        JSch jsch = new JSch();
        jsch.setHostKeyRepository(new HostKeyRepository() {
            public int check(String host, byte[] key) {
                try { String actual = "SHA256:" + Base64.getEncoder().withoutPadding().encodeToString(MessageDigest.getInstance("SHA-256").digest(key));
                    return MessageDigest.isEqual(actual.getBytes("UTF-8"), pin.getBytes("UTF-8")) ? OK : CHANGED;
                } catch (Exception e) { return CHANGED; }
            }
            public void add(HostKey k, UserInfo u) { }
            public void remove(String h, String t) { }
            public void remove(String h, String t, byte[] k) { }
            public String getKnownHostsRepositoryID() { return "User-verified SHA256 fingerprint"; }
            public HostKey[] getHostKey() { return new HostKey[0]; }
            public HostKey[] getHostKey(String h, String t) { return new HostKey[0]; }
        });
        Session s = jsch.getSession(user, host, port); session = s;
        s.setConfig("StrictHostKeyChecking", "yes"); s.setConfig("PreferredAuthentications", "password");
        if (legacy) {
            s.setConfig("server_host_key", JSch.getConfig("server_host_key") + ",ssh-rsa");
            s.setConfig("mac.c2s", JSch.getConfig("mac.c2s") + ",hmac-sha1");
            s.setConfig("mac.s2c", JSch.getConfig("mac.s2c") + ",hmac-sha1");
        }
        s.setSocketFactory(new com.jcraft.jsch.SocketFactory() {
            public Socket createSocket(String h, int p) throws IOException {
                Socket sock = network.getSocketFactory().createSocket();
                try { sock.connect(new InetSocketAddress(h, p), 8000); return sock; }
                catch (IOException e) { sock.close(); throw e; }
            }
            public InputStream getInputStream(Socket s) throws IOException { return s.getInputStream(); }
            public OutputStream getOutputStream(Socket s) throws IOException { return s.getOutputStream(); }
        });
        s.setPassword(password); s.setTimeout(15000);
        try { s.connect(10000); } catch (Exception e) { close(); throw e; }
    }
    String read(String command) throws Exception {
        Session s = session;
        if (s == null || !s.isConnected()) throw new IOException("Connect first");
        ChannelExec ch = (ChannelExec)s.openChannel("exec");
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        OutputStream limited = new OutputStream() {
            public synchronized void write(int b) throws IOException {
                if (output.size() >= 65536) throw new IOException("Output limit reached"); output.write(b);
            }
            public synchronized void write(byte[] b, int off, int len) throws IOException {
                if (len > 65536-output.size()) throw new IOException("Output limit reached"); output.write(b,off,len);
            }
        };
        try {
            ch.setCommand(command); ch.setInputStream(null); ch.setOutputStream(limited); ch.setErrStream(limited); ch.connect(8000);
            long deadline = System.nanoTime() + 15000000000L;
            while (!ch.isClosed()) {
                if (System.nanoTime() > deadline) throw new IOException("Command timed out; remote completion unknown");
                Thread.sleep(50);
            }
            return "Exit: " + ch.getExitStatus() + "\n" + output.toString("UTF-8");
        } finally { ch.disconnect(); }
    }
    boolean isConnected() { Session s=session; return s!=null && s.isConnected(); }
    public void close() { Session s = session; session = null; if (s != null) s.disconnect(); }
}
