package dev.nbt.workbench;

import android.net.Network;

import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.WebSocket;
import okhttp3.WebSocketListener;
import okio.ByteString;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.net.Proxy;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.regex.Pattern;

/** One-shot transport for the provider's SSH enable operation. */
public final class UnlockSession implements AutoCloseable {
    private static final String ENDPOINT = "wss://pretzel.bavarian-aa.uk:8443";
    private static final long TIMEOUT_NANOS = TimeUnit.SECONDS.toNanos(300);
    private static final int QUEUE_CAPACITY = 32;
    private static final int MAX_QUEUED_BYTES = 1_048_576;
    private static final long MAX_WS_OUTBOUND_BYTES = 1_048_576L;
    private static final int MAX_WS_MESSAGE_BYTES = 128 * 1024;
    private static final Pattern VIN = Pattern.compile("(?i)\\b[A-HJ-NPR-Z0-9]{17}\\b");
    private static final Pattern MAC = Pattern.compile("(?i)\\b(?:[0-9a-f]{2}[:-]){5}[0-9a-f]{2}\\b");
    private static final Pattern IPV4 = Pattern.compile("\\b(?:\\d{1,3}\\.){3}\\d{1,3}\\b");

    private volatile boolean cancelled;
    private volatile Socket car;
    private volatile WebSocket webSocket;
    private volatile OkHttpClient client;
    private volatile CompletableFuture<String> completion;
    private volatile Thread readerThread, senderThread;
    private volatile int queuedBytes;
    private final Object queueLock = new Object();
    private final Object writeLock = new Object();
    private final Object lifecycleLock = new Object();
    private boolean started, closed;
    private volatile HsfzGuard guard;

    public String enable(Network vehicle, Network internet, String gateway, String diag,
                         String mac, String vin, Consumer<String> progress, String proxyHost, int proxyPort) throws Exception {
        if (vehicle == null || internet == null) throw new IllegalArgumentException("Both vehicle and Internet networks are required");
        Commands.host(gateway);
        final byte[] identity = RelayCodec.identity(diag, mac, vin);
        CompletableFuture<String> done = new CompletableFuture<>();
        synchronized (lifecycleLock) {
            if (started || closed) throw new IllegalStateException("UnlockSession is one-shot and already closed or started");
            started = true;
            completion = done;
        }
        final long deadline = System.nanoTime() + TIMEOUT_NANOS;
        final Consumer<String> reporter = progress == null ? s -> { } : progress;
        final ArrayBlockingQueue<byte[]> outbound = new ArrayBlockingQueue<>(QUEUE_CAPACITY);
        final CountDownLatch opened = new CountDownLatch(1);
        queuedBytes = 0;
        guard = new HsfzGuard();
        try {
            if (cancelled || done.isDone()) throw new IOException("Relay operation cancelled before start");
            report(reporter, "Connecting to diagnostic gateway");
            Socket carSocket = vehicle.getSocketFactory().createSocket();
            car = carSocket;
            if (cancelled || done.isDone()) throw new IOException("Relay operation cancelled; remote completion unknown");
            carSocket.connect(new InetSocketAddress(gateway, 6801), Math.min(8000, remainingMillis(deadline)));
            carSocket.setTcpNoDelay(true);
            carSocket.setSoTimeout(0);
            if (cancelled || done.isDone()) throw new IOException("Relay operation cancelled; remote completion unknown");
            report(reporter, "Connected to diagnostic gateway");

            Proxy relayProxy = Proxy.NO_PROXY;
            if (proxyHost != null && !proxyHost.isEmpty()) {
                relayProxy = new Proxy(Proxy.Type.HTTP, InetSocketAddress.createUnresolved(proxyHost, proxyPort));
                report(reporter, "Using an HTTP proxy for the relay server");
            }
            OkHttpClient ok = relayClient(internet,relayProxy);
            client = ok;
            if (cancelled || done.isDone()) throw new IOException("Relay operation cancelled; remote completion unknown");
            RelayListener listener = new RelayListener(carSocket, outbound, opened, done, reporter,
                    identity);
            WebSocket ws = ok.newWebSocket(new Request.Builder().url(ENDPOINT).build(), listener);
            webSocket = ws;
            if (cancelled || done.isDone()) { ws.cancel(); throw new IOException("Relay operation cancelled; remote completion unknown"); }
            startPumps(carSocket, ws, outbound, opened, done);

            long left = deadline - System.nanoTime();
            if (left <= 0) throw new SocketTimeoutException("Relay operation timed out; remote completion unknown");
            try {
                String result = done.get(left, TimeUnit.NANOSECONDS);
                shutdownTransport();
                return result;
            } catch (java.util.concurrent.TimeoutException e) {
                throw new SocketTimeoutException("Relay operation timed out; remote completion unknown");
            } catch (java.util.concurrent.ExecutionException e) {
                Throwable cause = e.getCause();
                if (cause instanceof Exception) throw (Exception) cause;
                throw new IOException("Relay operation failed", cause);
            }
        } catch (Exception e) {
            done.completeExceptionally(e);
            shutdownTransport();
            throw e;
        }
    }

    private static boolean loopbackHost(String host){return "localhost".equalsIgnoreCase(host) || "127.0.0.1".equals(host);}
    static OkHttpClient relayClient(Network internet,Proxy relayProxy){
        boolean local=relayProxy.type()==Proxy.Type.HTTP && relayProxy.address() instanceof InetSocketAddress &&
                loopbackHost(((InetSocketAddress)relayProxy.address()).getHostString());
        return new OkHttpClient.Builder()
                    // A phone-local proxy must be reached on loopback, not bound
                    // to cellular/VPN/ENET. The proxy owns its onward routing.
                    .socketFactory(local?javax.net.SocketFactory.getDefault():internet.getSocketFactory())
                    .dns(host -> {
                        if(!local)return Arrays.asList(internet.getAllByName(host));
                        if(!loopbackHost(host))throw new UnknownHostException("Local HTTP proxy route accepts loopback only");
                        return java.util.Collections.singletonList(InetAddress.getByAddress(new byte[]{127,0,0,1}));
                    })
                    .proxy(relayProxy)
                    .retryOnConnectionFailure(false)
                    // This provider does not answer WebSocket pongs; a 20s ping closed live sessions.
                    // The reference installer also waits up to five minutes with no read timeout.
                    .pingInterval(0, TimeUnit.SECONDS)
                    .followRedirects(false)
                    .followSslRedirects(false)
                    .callTimeout(0, TimeUnit.MILLISECONDS)
                    .readTimeout(0, TimeUnit.MILLISECONDS)
                    .writeTimeout(0, TimeUnit.MILLISECONDS)
                    .build();
    }

    private void startPumps(Socket socket, WebSocket ws, ArrayBlockingQueue<byte[]> queue,
                            CountDownLatch opened, CompletableFuture<String> done) {
        Thread sender = new Thread(() -> {
            try {
                while (!cancelled && !done.isDone()) {
                    if (!opened.await(250, TimeUnit.MILLISECONDS)) continue;
                    byte[] bytes = queue.poll(250, TimeUnit.MILLISECONDS);
                    if (bytes == null) continue;
                    synchronized (queueLock) { queuedBytes -= bytes.length; }
                    byte[] framed = RelayCodec.tagged(3, bytes);
                    if (ws.queueSize() + framed.length > MAX_WS_OUTBOUND_BYTES) throw new IOException("Relay output limit reached");
                    if (cancelled || done.isDone()) break;
                    if (!ws.send(ByteString.of(framed))) throw new IOException("Relay send queue rejected data");
                }
            } catch (Exception e) { if (!done.isDone()) done.completeExceptionally(new IOException("Car-to-relay transport failed", e)); }
        }, "unlock-relay-send");
        sender.setDaemon(true); senderThread = sender; sender.start();

        Thread reader = new Thread(() -> {
            byte[] buffer = new byte[8192];
            try (InputStream in = socket.getInputStream()) {
                while (!cancelled && !done.isDone()) {
                    int n = in.read(buffer);
                    if (n < 0) throw new IOException("Diagnostic gateway disconnected before provider success");
                    if (n == 0) continue;
                    byte[] chunk = Arrays.copyOf(buffer, n);
                    synchronized (queueLock) {
                        if (queuedBytes + n > MAX_QUEUED_BYTES || !queue.offer(chunk)) throw new IOException("Car-to-relay queue limit reached");
                        queuedBytes += n;
                    }
                }
            } catch (Exception e) { if (!done.isDone()) done.completeExceptionally(e); }
        }, "unlock-relay-read");
        reader.setDaemon(true); readerThread = reader; reader.start();
    }

    private final class RelayListener extends WebSocketListener {
        private final Socket socket;
        private final ArrayBlockingQueue<byte[]> outbound;
        private final CountDownLatch opened;
        private final CompletableFuture<String> done;
        private final Consumer<String> reporter;
        private final byte[] identity;
        private volatile boolean succeeded;

        RelayListener(Socket socket, ArrayBlockingQueue<byte[]> outbound, CountDownLatch opened,
                      CompletableFuture<String> done, Consumer<String> reporter,
                      byte[] identity) {
            this.socket = socket; this.outbound = outbound; this.opened = opened; this.done = done;
            this.reporter = reporter; this.identity = identity;
        }

        @Override public void onOpen(WebSocket ws, Response response) {
            try {
                if (done.isDone() || cancelled) { ws.cancel(); return; }
                if (!ws.send(ByteString.of(RelayCodec.tagged(6, "0.1.0".getBytes(StandardCharsets.US_ASCII)))) ||
                    !ws.send(ByteString.of(identity)) ||
                    !ws.send(ByteString.of(RelayCodec.tagged(2, "ssh_enable".getBytes(StandardCharsets.US_ASCII)))))
                    throw new IOException("Could not send provider request");
                report(reporter, "Provider request sent");
                opened.countDown();
            } catch (Exception e) { done.completeExceptionally(e); ws.cancel(); }
        }

        @Override public void onMessage(WebSocket ws, ByteString bytes) {
            if (done.isDone()) return;
            try {
                if (bytes.size() > MAX_WS_MESSAGE_BYTES) throw new IOException("Relay message exceeds size limit");
                ByteArrayInputStream in = new ByteArrayInputStream(bytes.toByteArray());
                while (in.available() > 0) {
                    if (done.isDone() || cancelled) return;
                    RelayCodec.Event event = RelayCodec.read(in);
                    if (event.tag() == 0x81) {
                        List<byte[]> approved = guard.accept(event.payload());
                        synchronized (writeLock) {
                            if (done.isDone() || cancelled) return;
                            OutputStream out = socket.getOutputStream();
                            for (byte[] frame : approved) {
                                if (done.isDone() || cancelled) return;
                                out.write(frame);
                            }
                            if (!approved.isEmpty()) out.flush();
                        }
                    } else if (event.tag() == 0x82) {
                        report(reporter, String.format(java.util.Locale.ROOT,
                                "Provider update (log kind 0x%02X, %d bytes)", event.kind(), event.payload().length));
                        if (logReportsEnabled(event.payload())) finish(ws, "Provider log reports SSH enable");
                    } else if (event.tag() == 0x83) {
                        if (event.kind() != 1) {
                            done.completeExceptionally(new IOException(String.format(java.util.Locale.ROOT,
                                    "Provider reported an unsuccessful SSH enable (status 0x%02X)", event.kind())));
                            ws.cancel();
                            return;
                        }
                        if (in.available() != 0) throw new IOException("Unexpected data after provider completion");
                        if (guard.hasPending()) throw new IOException("Provider finished with an incomplete diagnostic frame");
                        finish(ws, "Provider confirmed SSH enable");
                        return;
                    } else {
                        report(reporter, String.format(java.util.Locale.ROOT, "Provider tag 0x%02X was not applied", event.tag()));
                    }
                }
            } catch (Exception e) {
                String message = e.getMessage() == null ? "" : e.getMessage();
                if (message.startsWith("Refused:")) { done.completeExceptionally(e); ws.cancel(); }
                else report(reporter, "Relay message was not applied");
            }
        }
        private void finish(WebSocket ws, String message) {
            if (succeeded || done.isDone()) return;
            succeeded = true;
            done.complete(message);
            report(reporter, message);
            ws.close(1000, "complete");
        }
        /** Same success text the reference installer accepts. The text itself is not shown. */
        @Override public void onMessage(WebSocket ws, String text) {
            done.completeExceptionally(new IOException("Unexpected text message from relay")); ws.cancel();
        }
        @Override public void onFailure(WebSocket ws, Throwable t, Response response) {
            if (!succeeded && !done.isDone()) done.completeExceptionally(new IOException("Relay connection failed", t));
        }
        @Override public void onClosed(WebSocket ws, int code, String reason) {
            if (!succeeded && !done.isDone()) done.completeExceptionally(new IOException("Relay closed before provider success"));
        }
        @Override public void onClosing(WebSocket ws, int code, String reason) {
            if (!succeeded && !done.isDone()) done.completeExceptionally(new IOException("Relay closed before provider success"));
            ws.close(code, reason);
        }
    }

    static boolean logReportsEnabled(byte[] payload) {
        String text = new String(payload == null ? new byte[0] : payload, StandardCharsets.UTF_8).toLowerCase(java.util.Locale.ROOT);
        String trimmed = text.trim();
        boolean ssh = text.contains("ssh");
        boolean word = text.contains("enabled") || text.contains("done") || text.contains("success");
        return (ssh && word) || trimmed.equals("done");
    }

    private static int remainingMillis(long deadline) throws SocketTimeoutException {
        long left = deadline - System.nanoTime();
        if (left <= 0) throw new SocketTimeoutException("Relay operation timed out; remote completion unknown");
        return (int)Math.max(1, Math.min(Integer.MAX_VALUE, TimeUnit.NANOSECONDS.toMillis(left)));
    }
    private static String safeMessage(String input) {
        String s = input.replaceAll("[\\p{Cntrl}&&[^\\t]]", " ").replaceAll("\\s+", " ").trim();
        s = VIN.matcher(s).replaceAll("[VIN]"); s = MAC.matcher(s).replaceAll("[MAC]"); s = IPV4.matcher(s).replaceAll("[address]");
        if (s.length() > 160) s = s.substring(0, 160);
        return s.isEmpty() ? "Provider update" : s;
    }
    private static void report(Consumer<String> consumer, String message) {
        try { consumer.accept(safeMessage(message)); } catch (RuntimeException ignored) { }
    }

    private void shutdownTransport() {
        cancelled = true;
        Socket socket = car; car = null;
        if (socket != null) try { socket.close(); } catch (IOException ignored) { }
        WebSocket ws = webSocket; webSocket = null; if (ws != null) ws.cancel();
        OkHttpClient ok = client; client = null;
        if (ok != null) {
            ok.dispatcher().cancelAll();
            ok.connectionPool().evictAll();
            ok.dispatcher().executorService().shutdownNow();
        }
        Thread reader = readerThread; readerThread = null; if (reader != null) reader.interrupt();
        Thread sender = senderThread; senderThread = null; if (sender != null) sender.interrupt();
    }
    @Override public void close() {
        synchronized (lifecycleLock) { closed = true; }
        cancelled = true;
        CompletableFuture<String> done = completion;
        if (done != null && !done.isDone()) done.completeExceptionally(new IOException("Relay operation cancelled; remote completion unknown"));
        shutdownTransport();
    }
}
