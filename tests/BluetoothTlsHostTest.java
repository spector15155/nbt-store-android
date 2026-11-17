import dev.nbt.workbench.bluetooth.BluetoothTlsStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.PipedInputStream;
import java.io.PipedOutputStream;
import java.nio.ByteBuffer;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.Charset;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.security.KeyStore;
import java.security.MessageDigest;
import javax.net.ssl.KeyManager;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLEngine;
import javax.net.ssl.SSLEngineResult;
import javax.net.ssl.SSLServerSocket;
import javax.net.ssl.SSLServerSocketFactory;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.TrustManagerFactory;

/** Standalone host integration test: SSLEngine over raw TCP streams with mTLS. */
public final class BluetoothTlsHostTest {
    private static final char[] PASSWORD = "changeit".toCharArray();
    private static final Charset UTF8 = Charset.forName("UTF-8");

    private static KeyStore load(String path) throws Exception {
        KeyStore store = KeyStore.getInstance("PKCS12");
        java.io.InputStream in = Files.newInputStream(Paths.get(path));
        try { store.load(in, PASSWORD); } finally { in.close(); }
        return store;
    }

    private static KeyManager[] keyManagers(String path) throws Exception {
        KeyManagerFactory factory = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        factory.init(load(path), PASSWORD);
        return factory.getKeyManagers();
    }

    private static SSLContext serverContext(String serverStore, String clientCertificate) throws Exception {
        KeyStore trust = KeyStore.getInstance("PKCS12");
        trust.load(null, PASSWORD);
        X509CertificateRead.add(trust, clientCertificate);
        TrustManagerFactory tmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        tmf.init(trust);
        SSLContext context = SSLContext.getInstance("TLSv1.2");
        context.init(keyManagers(serverStore), tmf.getTrustManagers(), null);
        return context;
    }

    private static void check(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }

    private static void serveOnPipes(SSLContext context, InputStream transportIn,
                                     OutputStream transportOut) throws Exception {
        SSLEngine engine = context.createSSLEngine();
        engine.setUseClientMode(false);
        engine.setNeedClientAuth(true);
        engine.setEnabledProtocols(new String[] { "TLSv1.2" });
        engine.setEnabledCipherSuites(new String[] { "TLS_ECDHE_RSA_WITH_AES_128_GCM_SHA256" });
        engine.beginHandshake();
        ByteBuffer network = ByteBuffer.allocate(32768);
        ByteBuffer empty = ByteBuffer.allocate(0);
        while (true) {
            SSLEngineResult.HandshakeStatus status = engine.getHandshakeStatus();
            if (status == SSLEngineResult.HandshakeStatus.FINISHED ||
                    status == SSLEngineResult.HandshakeStatus.NOT_HANDSHAKING) break;
            if (status == SSLEngineResult.HandshakeStatus.NEED_TASK) {
                Runnable task;
                while ((task = engine.getDelegatedTask()) != null) task.run();
            } else if (status == SSLEngineResult.HandshakeStatus.NEED_WRAP) {
                ByteBuffer packet = ByteBuffer.allocate(32768);
                SSLEngineResult result = engine.wrap(empty, packet);
                if (result.getStatus() != SSLEngineResult.Status.OK) throw new AssertionError("server TLS wrap failed");
                packet.flip(); transportOut.write(packet.array(), packet.position(), packet.remaining()); transportOut.flush();
            } else {
                if (network.position() == 0) readTransport(network, transportIn);
                network.flip();
                SSLEngineResult result = engine.unwrap(network, ByteBuffer.allocate(0));
                network.compact();
                if (result.getStatus() == SSLEngineResult.Status.BUFFER_UNDERFLOW) readTransport(network, transportIn);
                else if (result.getStatus() == SSLEngineResult.Status.CLOSED) throw new AssertionError("client closed during handshake");
            }
        }

        byte[] request = new byte[4];
        int received = 0;
        ByteBuffer app = ByteBuffer.allocate(32768);
        while (received < request.length) {
            if (network.position() == 0) readTransport(network, transportIn);
            network.flip(); app.clear();
            SSLEngineResult result = engine.unwrap(network, app);
            network.compact();
            if (result.getStatus() == SSLEngineResult.Status.BUFFER_UNDERFLOW) {
                readTransport(network, transportIn); continue;
            }
            if (result.getStatus() != SSLEngineResult.Status.OK) throw new AssertionError("server TLS read failed");
            app.flip();
            while (app.hasRemaining() && received < request.length) request[received++] = app.get();
        }
        check("ping".equals(new String(request, UTF8)), "wrong client payload over pipes");
        ByteBuffer response = ByteBuffer.wrap("pong".getBytes(UTF8));
        ByteBuffer packet = ByteBuffer.allocate(32768);
        SSLEngineResult result = engine.wrap(response, packet);
        if (result.getStatus() != SSLEngineResult.Status.OK) throw new AssertionError("server TLS write failed");
        packet.flip(); transportOut.write(packet.array(), packet.position(), packet.remaining()); transportOut.flush();
    }

    private static void readTransport(ByteBuffer target, InputStream input) throws Exception {
        if (!target.hasRemaining()) throw new AssertionError("server TLS network buffer full");
        int count = input.read(target.array(), target.position(), target.remaining());
        if (count < 0) throw new AssertionError("TLS pipe closed");
        if (count == 0) return;
        target.position(target.position() + count);
    }

    private static void exchangeOverPipes(String serverStore, String clientStore, String clientCert,
                                          byte[] serverPin) throws Exception {
        final PipedInputStream clientIn = new PipedInputStream(65536);
        final PipedOutputStream serverOut = new PipedOutputStream(clientIn);
        final PipedInputStream serverIn = new PipedInputStream(65536);
        final PipedOutputStream clientOut = new PipedOutputStream(serverIn);
        final Throwable[] serverFailure = new Throwable[1];
        final SSLContext context = serverContext(serverStore, clientCert);
        Thread server = new Thread(new Runnable() {
            @Override public void run() {
                try { serveOnPipes(context, serverIn, serverOut); }
                catch (Throwable t) { serverFailure[0] = t; }
            }
        });
        server.start();
        BluetoothTlsStream tls = new BluetoothTlsStream(
                BluetoothTlsStream.pinnedClientContext(keyManagers(clientStore), serverPin),
                clientIn, clientOut, 4000);
        try {
            tls.startHandshake();
            tls.getOutputStream().write("ping".getBytes(UTF8));
            byte[] response = new byte[4];
            int offset = 0;
            while (offset < response.length) {
                int n = tls.getInputStream().read(response, offset, response.length - offset);
                if (n < 0) throw new AssertionError("pipe server closed before response");
                offset += n;
            }
            check("pong".equals(new String(response, UTF8)), "wrong pipe server payload");
        } finally {
            try { tls.close(); } catch (Exception ignored) { }
            clientOut.close(); clientIn.close(); serverIn.close(); serverOut.close();
        }
        server.join(5000);
        check(!server.isAlive(), "pipe TLS server thread did not finish");
        if (serverFailure[0] != null) throw new AssertionError("pipe TLS server failed", serverFailure[0]);
    }

    private static void exchange(String serverStore, String clientStore, String clientCert,
                                 byte[] serverPin, boolean shouldSucceed) throws Exception {
        SSLServerSocketFactory factory = serverContext(serverStore, clientCert).getServerSocketFactory();
        final SSLServerSocket listener = (SSLServerSocket) factory.createServerSocket(0, 1,
                java.net.InetAddress.getByName("127.0.0.1"));
        listener.setEnabledProtocols(new String[] { "TLSv1.2" });
        listener.setEnabledCipherSuites(new String[] { "TLS_ECDHE_RSA_WITH_AES_128_GCM_SHA256" });
        listener.setNeedClientAuth(true);
        final Throwable[] serverFailure = new Throwable[1];
        Thread server = new Thread(new Runnable() {
            @Override public void run() {
                try {
                    SSLSocket socket = (SSLSocket) listener.accept();
                    socket.setSoTimeout(4000);
                    InputStream in = socket.getInputStream();
                    OutputStream out = socket.getOutputStream();
                    byte[] request = new byte[4];
                    int count = 0;
                    while (count < request.length) {
                        int n = in.read(request, count, request.length - count);
                        if (n < 0) throw new AssertionError("client closed before request");
                        count += n;
                    }
                    check("ping".equals(new String(request, UTF8)), "wrong client payload");
                    out.write("pong".getBytes(UTF8)); out.flush();
                    socket.close();
                } catch (Throwable t) { serverFailure[0] = t; }
                finally { try { listener.close(); } catch (Exception ignored) { } }
            }
        });
        server.start();

        Socket raw = new Socket("127.0.0.1", listener.getLocalPort());
        raw.setSoTimeout(4000);
        BluetoothTlsStream tls = new BluetoothTlsStream(
                BluetoothTlsStream.pinnedClientContext(keyManagers(clientStore), serverPin),
                raw.getInputStream(), raw.getOutputStream(), 4000);
        boolean success = false;
        try {
            tls.startHandshake();
            success = true;
            tls.getOutputStream().write("ping".getBytes(UTF8));
            byte[] response = new byte[4];
            int offset = 0;
            while (offset < response.length) {
                int n = tls.getInputStream().read(response, offset, response.length - offset);
                if (n < 0) throw new AssertionError("server closed before response");
                offset += n;
            }
            check("pong".equals(new String(response, UTF8)), "wrong server payload: " +
                    java.util.Arrays.toString(response));
        } catch (Exception e) {
            if (shouldSucceed) throw e;
        } finally {
            try { tls.close(); } catch (Exception ignored) { }
            raw.close();
        }
        server.join(5000);
        check(!server.isAlive(), "server thread did not finish");
        check(success == shouldSucceed, "pin acceptance did not match expected outcome");
        if (shouldSucceed && serverFailure[0] != null) throw new AssertionError("server failed", serverFailure[0]);
    }

    public static void main(String[] args) throws Exception {
        if (args.length != 4) throw new IllegalArgumentException("server.p12 client.p12 client.der server.der");
        byte[] hu = Files.readAllBytes(Paths.get(args[3]));
        byte[] pin = MessageDigest.getInstance("SHA-256").digest(
                java.security.cert.CertificateFactory.getInstance("X.509")
                        .generateCertificate(new java.io.ByteArrayInputStream(hu)).getEncoded());
        exchange(args[0], args[1], args[2], pin, true);
        exchangeOverPipes(args[0], args[1], args[2], pin);
        byte[] wrong = pin.clone(); wrong[0] ^= 1;
        exchange(args[0], args[1], args[2], wrong, false);
    }

    private static final class X509CertificateRead {
        static void add(KeyStore store, String path) throws Exception {
            java.security.cert.Certificate cert = java.security.cert.CertificateFactory.getInstance("X.509")
                    .generateCertificate(Files.newInputStream(Paths.get(path)));
            store.setCertificateEntry("client", cert);
        }
    }
}
