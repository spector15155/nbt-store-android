import dev.nbt.workbench.bluetooth.BluetoothTlsStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.Socket;
import java.nio.charset.Charset;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.security.KeyStore;
import javax.net.ssl.KeyManager;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;

/** Java SSLEngine client talking to the native Mbed TLS host fixture. */
public final class NativeTlsClientHostTest {
    private static final char[] PASSWORD = "changeit".toCharArray();
    private static final Charset UTF8 = Charset.forName("UTF-8");

    private static KeyManager[] keyManagers(String path) throws Exception {
        KeyStore store = KeyStore.getInstance("PKCS12");
        InputStream in = Files.newInputStream(Paths.get(path));
        try { store.load(in, PASSWORD); } finally { in.close(); }
        KeyManagerFactory factory = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        factory.init(store, PASSWORD);
        return factory.getKeyManagers();
    }

    private static byte[] decodeHex(String value) {
        if (value.length() != 64) throw new IllegalArgumentException("SHA-256 pin must be 64 hex characters");
        byte[] result = new byte[32];
        for (int i = 0; i < result.length; i++) {
            result[i] = (byte) Integer.parseInt(value.substring(i * 2, i * 2 + 2), 16);
        }
        return result;
    }

    public static void main(String[] args) throws Exception {
        if (args.length != 4) throw new IllegalArgumentException("port client.p12 pin-hex accept|reject");
        int port = Integer.parseInt(args[0]);
        byte[] pin = decodeHex(args[2]);
        SSLContext context = BluetoothTlsStream.pinnedClientContext(keyManagers(args[1]), pin);
        boolean expectedAccept = "accept".equals(args[3]);
        Socket raw = null;
        BluetoothTlsStream tls = null;
        try {
            long end = System.currentTimeMillis() + 5000;
            while (true) {
                try {
                    raw = new Socket(InetAddress.getByName("127.0.0.1"), port);
                    break;
                } catch (java.io.IOException e) {
                    if (System.currentTimeMillis() >= end) throw e;
                    Thread.sleep(25);
                }
            }
            raw.setSoTimeout(5000);
            tls = new BluetoothTlsStream(context, raw.getInputStream(), raw.getOutputStream(), 5000);
            tls.startHandshake();
            if (!expectedAccept) throw new AssertionError("TLS accepted an unexpected identity");
            Thread.sleep(100);
            OutputStream out = tls.getOutputStream();
            out.write("pi".getBytes(UTF8)); out.flush();
            Thread.sleep(25);
            out.write("ng".getBytes(UTF8)); out.flush();
            byte[] response = new byte[4];
            InputStream in = tls.getInputStream();
            int received = 0;
            while (received < response.length) {
                int count = in.read(response, received, response.length - received);
                if (count < 0) throw new AssertionError("native peer closed before response");
                received += count;
            }
            if (!"pong".equals(new String(response, UTF8))) throw new AssertionError("bad native response");
        } catch (Exception failure) {
            if (expectedAccept) throw failure;
        } finally {
            if (tls != null) try { tls.close(); } catch (Exception ignored) { }
            if (raw != null) raw.close();
        }
    }
}
