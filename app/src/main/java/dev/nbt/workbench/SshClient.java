package dev.nbt.workbench;

import android.net.Network;
import com.jcraft.jsch.*;
import java.io.*;
import java.net.*;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

final class SshClient implements AutoCloseable {
    record Result(int exitCode, String output) { }

    private static final ScheduledExecutorService CHANNEL_CLOSER = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "ssh-channel-deadline");
        t.setDaemon(true);
        return t;
    });
    private volatile Session session;
    private volatile long sessionGeneration;
    private volatile String verifiedEndpoint = "";
    private volatile boolean readOnlyConnection=true;
    void connect(Network network, String host, int port, String user, String password, String pin, boolean legacy) throws Exception {
        connect(network,host,port,user,password,pin,legacy,false);
    }
    void connect(Network network, String host, int port, String user, String password, String pin, boolean legacy,boolean readOnly) throws Exception {
        close(); Commands.host(host); Commands.pin(pin);
        readOnlyConnection=readOnly;
        final long attemptGeneration = sessionGeneration;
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
        try {
            s.connect(10000);
            synchronized(this) {
                if (session != s || sessionGeneration != attemptGeneration) throw new IOException("SSH connection cancelled");
                verifiedEndpoint = host + ":" + port;
            }
        } catch (Exception e) { s.disconnect(); if(session==s)close(); throw e; }
    }
    String read(String command) throws Exception {
        Result result=execute(command,null,15000);
        return "Exit: "+result.exitCode()+"\n"+result.output();
    }

    Result execute(String command, byte[] stdin, int timeoutMillis) throws Exception {
        Session s = session;
        if (s == null || !s.isConnected()) throw new IOException("Connect first");
        if (command == null || command.isEmpty()) throw new IllegalArgumentException("Command is required");
        if (stdin == null) stdin = new byte[0];
        if(readOnlyConnection)ReadOnlySshPolicy.check(command,stdin);
        if (stdin.length > 128 * 1024) throw new IllegalArgumentException("Input limit is 128 KiB");
        if (timeoutMillis < 1 || timeoutMillis > 120_000) throw new IllegalArgumentException("Timeout must be between 1 and 120000 ms");

        ChannelExec ch = (ChannelExec)s.openChannel("exec");
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        AtomicReference<IOException> outputFailure = new AtomicReference<>();
        OutputStream limited = new OutputStream() {
            public synchronized void write(int b) throws IOException {
                if (output.size() >= 65536) {
                    IOException e = new IOException("Output limit reached");
                    outputFailure.compareAndSet(null, e);
                    throw e;
                }
                output.write(b);
            }
            public synchronized void write(byte[] b, int off, int len) throws IOException {
                if (len > 65536 - output.size()) {
                    IOException e = new IOException("Output limit reached");
                    outputFailure.compareAndSet(null, e);
                    throw e;
                }
                output.write(b, off, len);
            }
        };
        long deadline = System.nanoTime() + timeoutMillis * 1_000_000L;
        try {
            ch.setCommand(command);
            ch.setInputStream(new ByteArrayInputStream(stdin));
            ch.setOutputStream(limited);
            ch.setErrStream(limited);
            ch.connect(Math.min(timeoutMillis, 8000));
            while (!ch.isClosed()) {
                if (Thread.currentThread().isInterrupted()) throw new InterruptedException("SSH command interrupted");
                IOException failure = outputFailure.get();
                if (failure != null) throw failure;
                if (System.nanoTime() >= deadline) throw new IOException("Command timed out; remote completion unknown");
                Thread.sleep(50);
            }
            IOException failure = outputFailure.get();
            if (failure != null) throw failure;
            int exitCode = ch.getExitStatus();
            if (exitCode < 0) throw new IOException("SSH command ended without an exit status");
            return new Result(exitCode, output.toString("UTF-8"));
        } finally { ch.disconnect(); }
    }

    void uploadRam(File source, String remoteDirectory, String leaf, int maxBytes) throws Exception {
        requireWiredInstall();
        if (source == null || !source.isFile()) throw new IOException("Source file is unavailable");
        if (maxBytes < 1) throw new IllegalArgumentException("Invalid upload size limit");
        if (remoteDirectory == null || !remoteDirectory.matches("(?:/dev/shmem|/net/hu-omap/dev/shmem)/nbtpm-setup-[0-9a-f]{32}"))
            throw new IllegalArgumentException("Invalid RAM staging directory");
        if (!"bootstrap.npm".equals(leaf) && !"nbtpm-inspect".equals(leaf) && !"nbtpm".equals(leaf)
                && !"nbtpm-boot-guard".equals(leaf) && !"libNpmManager.so".equals(leaf)
                && !"NpmManager.manifest".equals(leaf) && !"NpmManager.xml".equals(leaf)
                && !"NpmManager_ALL_Texts.zip".equals(leaf) && !"NpmManager_ALL_Images.zip".equals(leaf))
            throw new IllegalArgumentException("Invalid staging filename");
        if (source.length() > maxBytes) throw new IOException("Upload exceeds size limit");
        Session s = session;
        if (s == null || !s.isConnected()) throw new IOException("Connect first");

        ChannelSftp ch = (ChannelSftp)s.openChannel("sftp");
        long deadline = System.nanoTime() + 30_000_000_000L;
        AtomicReference<IOException> transferFailure = new AtomicReference<>();
        ScheduledFuture<?> closer = CHANNEL_CLOSER.schedule(ch::disconnect, 30, TimeUnit.SECONDS);
        try {
            checkTransfer(deadline);
            ch.connect(8000);
            checkTransfer(deadline);
            SftpATTRS directoryAttrs = ch.lstat(remoteDirectory);
            if (directoryAttrs.isLink() || !directoryAttrs.isDir()) throw new IOException("Staging path is not a real directory");
            if (directoryAttrs.getUId() != 0 || (directoryAttrs.getPermissions() & 0077) != 0)
                throw new IOException("Staging directory ownership or permissions are unsafe");
            String suffix = remoteDirectory.substring(remoteDirectory.lastIndexOf('/'));
            String resolvedDirectory = ch.realpath(remoteDirectory);
            if (!resolvedDirectory.equals("/dev/shmem" + suffix)
                    && !resolvedDirectory.equals("/net/hu-omap/dev/shmem" + suffix))
                throw new IOException("Staging directory resolves outside the approved RAM paths");
            String target = remoteDirectory + "/" + leaf;
            try {
                SftpATTRS existing = ch.lstat(target);
                if (existing.isLink()) throw new IOException("Refusing to replace a symbolic link");
                throw new IOException("Staging file already exists");
            } catch (SftpException e) {
                if (e.id != ChannelSftp.SSH_FX_NO_SUCH_FILE) throw e;
            }
            MessageDigest localDigest = MessageDigest.getInstance("SHA-256");
            long expectedLength = source.length();
            final long[] uploaded = {0};
            try (InputStream raw = new FileInputStream(source)) {
                InputStream bounded = new FilterInputStream(raw) {
                    private void beforeRead() throws IOException { checkTransfer(deadline); }
                    private void counted(long n) throws IOException {
                        if (n > 0) {
                            uploaded[0] += n;
                            if (uploaded[0] > maxBytes) throw new IOException("Upload exceeds size limit");
                        }
                    }
                    @Override public int read() throws IOException {
                        beforeRead(); int b = super.read(); counted(b < 0 ? 0 : 1);
                        if (b >= 0) localDigest.update((byte)b);
                        return b;
                    }
                    @Override public int read(byte[] b, int off, int len) throws IOException {
                        beforeRead(); int n = super.read(b, off, len); counted(n);
                        if (n > 0) localDigest.update(b, off, n);
                        return n;
                    }
                };
                ch.put(bounded, target, new SftpProgressMonitor() {
                    public void init(int op, String src, String dst, long max) { }
                    public boolean count(long count) {
                        try { checkTransfer(deadline); return true; }
                        catch (IOException e) { transferFailure.compareAndSet(null, e); return false; }
                    }
                    public void end() { }
                }, ChannelSftp.OVERWRITE);
            }
            IOException failure = transferFailure.get();
            if (failure != null) throw failure;
            if (uploaded[0] != expectedLength) throw new IOException("Source changed during upload");
            checkTransfer(deadline);
            MessageDigest remoteDigest = MessageDigest.getInstance("SHA-256");
            final long[] downloaded = {0};
            OutputStream verified = new OutputStream() {
                public void write(int b) throws IOException {
                    checkTransfer(deadline);
                    if (downloaded[0] >= maxBytes) throw new IOException("Remote readback exceeds size limit");
                    remoteDigest.update((byte)b);
                    downloaded[0]++;
                }
                public void write(byte[] b, int off, int len) throws IOException {
                    checkTransfer(deadline);
                    if (len > maxBytes - downloaded[0]) throw new IOException("Remote readback exceeds size limit");
                    remoteDigest.update(b, off, len);
                    downloaded[0] += len;
                }
            };
            ch.get(target, verified);
            checkTransfer(deadline);
            if (downloaded[0] != expectedLength || !MessageDigest.isEqual(localDigest.digest(), remoteDigest.digest()))
                throw new IOException("Remote upload readback did not match source");
        } finally { closer.cancel(false); ch.disconnect(); }
    }

    void verifyInstallParents(boolean throughOmap) throws Exception {
        Session s=session;
        if(s==null || !s.isConnected())throw new IOException("Connect first");
        String prefix=throughOmap?"/net/hu-omap":"";
        ChannelSftp ch=(ChannelSftp)s.openChannel("sftp");
        ScheduledFuture<?> closer=CHANNEL_CLOSER.schedule(ch::disconnect,15,TimeUnit.SECONDS);
        try {
            ch.connect(8000);
            String[] paths={"/fs","/fs/sda0","/fs/sda0/opt","/fs/sda0/opt/hmi","/fs/sda0/opt/hmi/ID5","/fs/sda0/opt/hmi/ID5/data","/fs/sda0/opt/hmi/ID5/data/ro","/fs/sda0/opt/hmi/ID5/data/ro/Plugins","/var","/var/opt","/dev/shmem"};
            for(String path:paths){
                SftpATTRS attrs=ch.lstat(prefix+path);
                // Shared RAM is intentionally writable; the random child is separately checked as 0700.
                if(attrs.isLink() || !attrs.isDir() || attrs.getUId()!=0 || (!path.equals("/dev/shmem") && (attrs.getPermissions()&0022)!=0))
                    throw new IOException("Unsafe installation parent: "+path);
            }
            try{
                SftpATTRS state=ch.lstat(prefix+"/var/opt/nbtpm");
                if(state.isLink() || !state.isDir() || state.getUId()!=0 || (state.getPermissions()&0022)!=0)throw new IOException("Unsafe manager state directory");
            }catch(SftpException e){if(e.id!=ChannelSftp.SSH_FX_NO_SUCH_FILE)throw e;}
        }finally{closer.cancel(false);ch.disconnect();}
    }

    byte[] readRemoteFile(String path, int maxBytes) throws Exception {
        if (path == null || !path.matches("(?:/net/hu-omap)?(?:/var/opt/nbtpm-stage-[0-9a-f]{32}/(?:bootstrap\\.npm|state\\.txt)|/var/opt/nbtpm-bootstrap-[0-9a-f]{32}\\.state|/fs/sda0/opt/nbtpm/bootstrap\\.npm)"))
            throw new IllegalArgumentException("Invalid reconciliation path");
        if (maxBytes < 1 || maxBytes > 8192) throw new IllegalArgumentException("Read limit must be between 1 and 8192 bytes");
        Session s = session;
        if (s == null || !s.isConnected()) throw new IOException("Connect first");
        ChannelSftp ch = (ChannelSftp)s.openChannel("sftp");
        long deadline = System.nanoTime() + 15_000_000_000L;
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        ScheduledFuture<?> closer = CHANNEL_CLOSER.schedule(ch::disconnect, 15, TimeUnit.SECONDS);
        try {
            ch.connect(8000);
            checkTransfer(deadline);
            String directory = path.substring(0,path.lastIndexOf('/'));
            SftpATTRS parentAttrs = ch.lstat(directory);
            if(parentAttrs.isLink() || !parentAttrs.isDir() || parentAttrs.getUId()!=0 || (parentAttrs.getPermissions()&(directory.contains("nbtpm-stage-")?0077:0022))!=0)
                throw new IOException("Unsafe reconciliation directory");
            String real = ch.realpath(directory);
            String relative = directory.startsWith("/net/hu-omap/") ? directory.substring("/net/hu-omap".length()) : directory;
            if(!real.equals(relative) && !real.equals("/net/hu-omap"+relative)) throw new IOException("Reconciliation path resolves outside its staging directory");
            SftpATTRS attrs = ch.lstat(path);
            if (attrs.isLink() || !attrs.isReg() || attrs.getUId()!=0 || (attrs.getPermissions()&0077)!=0) throw new IOException("Reconciliation target is not a private regular file");
            if (attrs.getSize() > maxBytes) throw new IOException("Remote file exceeds read limit");
            OutputStream bounded = new OutputStream() {
                public void write(int b) throws IOException {
                    checkTransfer(deadline);
                    if (bytes.size() >= maxBytes) throw new IOException("Remote file exceeds read limit");
                    bytes.write(b);
                }
                public void write(byte[] b, int off, int len) throws IOException {
                    checkTransfer(deadline);
                    if (len > maxBytes - bytes.size()) throw new IOException("Remote file exceeds read limit");
                    bytes.write(b, off, len);
                }
            };
            ch.get(path, bounded);
            checkTransfer(deadline);
            return bytes.toByteArray();
        } finally { closer.cancel(false); ch.disconnect(); }
    }

    ChannelSftp openReportChannel() throws Exception {
        Session current=session;
        if(current==null || !current.isConnected())throw new IOException("Connect first");
        return (ChannelSftp)current.openChannel("sftp");
    }
    long generation() { return sessionGeneration; }
    boolean isReadOnlyConnection(){return readOnlyConnection;}
    void requireWiredInstall()throws IOException{
        if(!isConnected() || readOnlyConnection)throw new IOException("Initial installation requires a verified ENET SSH session; Wi-Fi is read-only.");
    }
    String verifiedEndpoint() { return verifiedEndpoint; }

    private static void checkTransfer(long deadline) throws IOException {
        if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException("SSH transfer interrupted");
        if (System.nanoTime() >= deadline) throw new InterruptedIOException("SSH transfer timed out");
    }

    boolean isConnected() { Session s=session; return s!=null && s.isConnected(); }
    public synchronized void close() { Session s = session; session = null; verifiedEndpoint = ""; readOnlyConnection=true; sessionGeneration++; if (s != null) s.disconnect(); }
}
