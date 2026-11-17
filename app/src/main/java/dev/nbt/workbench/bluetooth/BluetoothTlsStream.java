package dev.nbt.workbench.bluetooth;

import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.security.KeyManagementException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.cert.CertificateException;
import java.security.cert.X509Certificate;
import javax.net.ssl.KeyManager;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLEngine;
import javax.net.ssl.SSLEngineResult;
import javax.net.ssl.SSLException;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509TrustManager;

/** TLS 1.2 adapter for BluetoothSocket streams, which are not java.net.Socket. */
public final class BluetoothTlsStream implements Closeable {
    private static final int MAX_PACKET = 65536;
    private static final int MAX_PLAINTEXT = 65536;
    private final SSLEngine engine;
    private final InputStream transportIn;
    private final OutputStream transportOut;
    private final int timeoutMs;
    private ByteBuffer networkIn = ByteBuffer.allocate(32768);
    private ByteBuffer plaintext = ByteBuffer.allocate(32768);
    private boolean open;
    private boolean inputClosed;

    /**
     * Build a context that accepts only the enrolled HU leaf certificate.
     * clientKeys must contain the AndroidKeyStore client identity's key manager.
     */
    public static SSLContext pinnedClientContext(KeyManager[] clientKeys, byte[] serverLeafSha256)
            throws NoSuchAlgorithmException, KeyManagementException {
        if (clientKeys == null || serverLeafSha256 == null || serverLeafSha256.length != 32) {
            throw new IllegalArgumentException("client identity and 32-byte server pin are required");
        }
        final byte[] pin = serverLeafSha256.clone();
        X509TrustManager pinnedTrust = new X509TrustManager() {
            @Override public void checkClientTrusted(X509Certificate[] chain, String authType)
                    throws CertificateException {
                throw new CertificateException("unexpected TLS client-auth request");
            }
            @Override public void checkServerTrusted(X509Certificate[] chain, String authType)
                    throws CertificateException {
                if (chain == null || chain.length == 0) throw new CertificateException("missing HU certificate");
                try {
                    byte[] digest = MessageDigest.getInstance("SHA-256").digest(chain[0].getEncoded());
                    if (!MessageDigest.isEqual(pin, digest)) throw new CertificateException("HU certificate pin mismatch");
                } catch (NoSuchAlgorithmException e) {
                    throw new CertificateException("SHA-256 unavailable", e);
                }
            }
            @Override public X509Certificate[] getAcceptedIssuers() { return new X509Certificate[0]; }
        };
        SSLContext context = SSLContext.getInstance("TLSv1.2");
        context.init(clientKeys, new TrustManager[] { pinnedTrust }, null);
        return context;
    }

    public BluetoothTlsStream(SSLContext context, InputStream input, OutputStream output,
                             int timeoutMs) {
        if (context == null || input == null || output == null || timeoutMs < 1 || timeoutMs > 60000) {
            throw new IllegalArgumentException("TLS context, streams, and bounded timeout are required");
        }
        this.engine = context.createSSLEngine();
        this.transportIn = input;
        this.transportOut = output;
        this.timeoutMs = timeoutMs;
        this.engine.setUseClientMode(true);
        this.engine.setEnabledProtocols(new String[] { "TLSv1.2" });
        String[] supported = this.engine.getSupportedCipherSuites();
        String[] wanted = { "TLS_ECDHE_RSA_WITH_AES_128_GCM_SHA256",
                            "TLS_ECDHE_ECDSA_WITH_AES_128_GCM_SHA256" };
        java.util.ArrayList<String> suites = new java.util.ArrayList<String>();
        for (String candidate : wanted) {
            for (String available : supported) {
                if (candidate.equals(available)) {
                    suites.add(candidate);
                    break;
                }
            }
        }
        if (suites.isEmpty()) throw new IllegalStateException("TLS 1.2 AES-128-GCM ECDHE suite unavailable");
        this.engine.setEnabledCipherSuites(suites.toArray(new String[suites.size()]));
        SSLParameters parameters = this.engine.getSSLParameters();
        parameters.setProtocols(new String[] { "TLSv1.2" });
        this.engine.setSSLParameters(parameters);
        // Empty read-mode buffers mean "no buffered bytes".
        this.networkIn.limit(0);
        this.plaintext.limit(0);
    }

    public synchronized void startHandshake() throws IOException {
        if (open) return;
        long deadline = deadline();
        engine.beginHandshake();
        ByteBuffer empty = ByteBuffer.allocate(0);
        while (true) {
            checkDeadline(deadline);
            SSLEngineResult.HandshakeStatus status = engine.getHandshakeStatus();
            if (status == SSLEngineResult.HandshakeStatus.FINISHED ||
                    status == SSLEngineResult.HandshakeStatus.NOT_HANDSHAKING) {
                open = true;
                return;
            }
            if (status == SSLEngineResult.HandshakeStatus.NEED_TASK) {
                runTasks();
            } else if (status == SSLEngineResult.HandshakeStatus.NEED_WRAP) {
                ByteBuffer packet = ByteBuffer.allocate(packetCapacity());
                SSLEngineResult result = engine.wrap(empty, packet);
                if (result.getStatus() == SSLEngineResult.Status.BUFFER_OVERFLOW) {
                    packet = ByteBuffer.allocate(MAX_PACKET);
                    result = engine.wrap(empty, packet);
                }
                checkResult(result, "TLS handshake wrap");
                packet.flip(); writeTransport(packet, deadline);
            } else if (status == SSLEngineResult.HandshakeStatus.NEED_UNWRAP ||
                    "NEED_UNWRAP_AGAIN".equals(status.name())) {
                boolean unwrapAgain = "NEED_UNWRAP_AGAIN".equals(status.name());
                if (!networkIn.hasRemaining() && !unwrapAgain) {
                    fillNetwork(deadline);
                }
                networkIn.flip();
                SSLEngineResult result = engine.unwrap(networkIn, ByteBuffer.allocate(0));
                networkIn.compact();
                if (result.getStatus() == SSLEngineResult.Status.BUFFER_UNDERFLOW) fillNetwork(deadline);
                else checkResult(result, "TLS handshake unwrap");
            }
        }
    }

    public synchronized InputStream getInputStream() {
        return new InputStream() {
            @Override public int read() throws IOException {
                byte[] one = new byte[1];
                int n = read(one, 0, 1);
                return n < 0 ? -1 : one[0] & 0xff;
            }
            @Override public int read(byte[] b, int off, int len) throws IOException {
                return readPlaintext(b, off, len);
            }
            @Override public void close() throws IOException { BluetoothTlsStream.this.close(); }
        };
    }

    public synchronized OutputStream getOutputStream() {
        return new OutputStream() {
            @Override public void write(int b) throws IOException { write(new byte[] { (byte) b }, 0, 1); }
            @Override public void write(byte[] b, int off, int len) throws IOException {
                writePlaintext(b, off, len);
            }
            @Override public void flush() throws IOException { transportOut.flush(); }
            @Override public void close() throws IOException { BluetoothTlsStream.this.close(); }
        };
    }

    private synchronized int readPlaintext(byte[] target, int offset, int length) throws IOException {
        if (target == null) throw new NullPointerException("target");
        if (offset < 0 || length < 0 || length > target.length - offset) throw new IndexOutOfBoundsException();
        if (length == 0) return 0;
        requireOpen();
        long deadline = deadline();
        while (true) {
            if (plaintext.hasRemaining()) {
                int count = Math.min(length, plaintext.remaining());
                plaintext.get(target, offset, count);
                return count;
            }
            if (inputClosed) return -1;
            if (!networkIn.hasRemaining()) fillNetwork(deadline);
            networkIn.flip();
            plaintext.clear();
            SSLEngineResult result = engine.unwrap(networkIn, plaintext);
            networkIn.compact();
            if (result.getStatus() == SSLEngineResult.Status.BUFFER_OVERFLOW) {
                growPlaintext();
                continue;
            }
            if (result.getStatus() == SSLEngineResult.Status.BUFFER_UNDERFLOW) {
                plaintext.limit(0);
                fillNetwork(deadline);
                continue;
            }
            if (result.getStatus() == SSLEngineResult.Status.CLOSED) inputClosed = true;
            if (result.getHandshakeStatus() == SSLEngineResult.HandshakeStatus.NEED_TASK) runTasks();
            plaintext.flip();
            if (plaintext.hasRemaining()) {
                int count = Math.min(length, plaintext.remaining());
                plaintext.get(target, offset, count);
                return count;
            }
            if (inputClosed) return -1;
        }
    }

    private synchronized void writePlaintext(byte[] bytes, int offset, int length) throws IOException {
        if (bytes == null) throw new NullPointerException("bytes");
        if (offset < 0 || length < 0 || length > bytes.length - offset) throw new IndexOutOfBoundsException();
        requireOpen();
        long deadline = deadline();
        ByteBuffer source = ByteBuffer.wrap(bytes, offset, length);
        while (source.hasRemaining()) {
            ByteBuffer packet = ByteBuffer.allocate(packetCapacity());
            SSLEngineResult result = engine.wrap(source, packet);
            if (result.getStatus() == SSLEngineResult.Status.BUFFER_OVERFLOW) {
                packet = ByteBuffer.allocate(MAX_PACKET);
                result = engine.wrap(source, packet);
            }
            checkResult(result, "TLS application wrap");
            packet.flip(); writeTransport(packet, deadline);
            if (result.getHandshakeStatus() == SSLEngineResult.HandshakeStatus.NEED_TASK) runTasks();
        }
        transportOut.flush();
    }

    private void fillNetwork(long deadline) throws IOException {
        if (!networkIn.hasRemaining()) growNetwork();
        checkDeadline(deadline);
        int count = transportIn.read(networkIn.array(), networkIn.position(), networkIn.remaining());
        if (count < 0) throw new SSLException("Bluetooth transport closed during TLS");
        if (count == 0) return;
        networkIn.position(networkIn.position() + count);
    }

    private void writeTransport(ByteBuffer packet, long deadline) throws IOException {
        checkDeadline(deadline);
        if (packet.remaining() > MAX_PACKET) throw new SSLException("TLS record exceeds bounded packet size");
        transportOut.write(packet.array(), packet.position(), packet.remaining());
        transportOut.flush();
    }

    private int packetCapacity() {
        int size = engine.getSession().getPacketBufferSize();
        return Math.min(MAX_PACKET, Math.max(18432, size));
    }

    private void growNetwork() throws IOException {
        if (networkIn.capacity() >= MAX_PACKET) throw new SSLException("TLS input buffer limit exceeded");
        int next = Math.min(MAX_PACKET, networkIn.capacity() * 2);
        ByteBuffer replacement = ByteBuffer.allocate(next);
        networkIn.flip(); replacement.put(networkIn); networkIn = replacement;
    }

    private void growPlaintext() throws IOException {
        if (plaintext.capacity() >= MAX_PLAINTEXT) throw new SSLException("TLS plaintext buffer limit exceeded");
        int next = Math.min(MAX_PLAINTEXT, plaintext.capacity() * 2);
        ByteBuffer replacement = ByteBuffer.allocate(next);
        plaintext.flip(); replacement.put(plaintext); plaintext = replacement;
    }

    private void runTasks() {
        Runnable task;
        while ((task = engine.getDelegatedTask()) != null) task.run();
    }

    private static void checkResult(SSLEngineResult result, String operation) throws IOException {
        if (result.getStatus() == SSLEngineResult.Status.CLOSED) throw new SSLException(operation + " closed");
        if (result.getStatus() == SSLEngineResult.Status.BUFFER_UNDERFLOW ||
                result.getStatus() == SSLEngineResult.Status.BUFFER_OVERFLOW) {
            throw new SSLException(operation + " could not fit bounded buffer");
        }
    }

    private void requireOpen() throws IOException {
        if (!open) throw new SSLException("TLS handshake has not completed");
    }

    private long deadline() { return System.nanoTime() + timeoutMs * 1000000L; }
    private static void checkDeadline(long deadline) throws IOException {
        if (System.nanoTime() - deadline >= 0) throw new java.net.SocketTimeoutException("TLS operation timed out");
    }

    @Override public synchronized void close() throws IOException {
        if (!open) return;
        open = false;
        engine.closeOutbound();
        ByteBuffer packet = ByteBuffer.allocate(packetCapacity());
        SSLEngineResult result = engine.wrap(ByteBuffer.allocate(0), packet);
        if (result.getStatus() == SSLEngineResult.Status.OK) {
            packet.flip(); writeTransport(packet, deadline());
        }
    }
}
