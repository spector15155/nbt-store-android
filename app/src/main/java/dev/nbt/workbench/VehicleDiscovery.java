package dev.nbt.workbench;

import android.net.Network;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Objects;

/** Unicast HSFZ identification and optional SSH banner check over a caller-selected network. */
public final class VehicleDiscovery {
    private static final int IDENT_SOURCE_PORT = 7811;
    private static final int IDENT_PORT = 6811;
    private static final int IDENT_TIMEOUT_MS = 5_000;
    private static final int MAX_DATAGRAM = 65_536;
    private static final String[] MARKERS = {"BMWVIN", "BMWMAC", "DIAGADR"};
    private static final int[] WIDTHS = {17, 12, 2};

    private VehicleDiscovery() {}

    public record Vehicle(String gateway, String diag, String mac, String vin) {}

    /** Sends one unicast identification request to the supplied numeric IPv4 gateway. */
    public static Vehicle query(Network ethernet, String gateway) throws Exception {
        Objects.requireNonNull(ethernet, "ethernet");
        InetAddress target = InetAddress.getByName(Commands.host(gateway));
        long deadline = System.nanoTime() + IDENT_TIMEOUT_MS * 1_000_000L;
        byte[] request = {0, 0, 0, 0, 0, 0x11};

        try (DatagramSocket socket = new DatagramSocket(null)) {
            ethernet.bindSocket(socket);
            socket.setReuseAddress(true);
            socket.bind(new InetSocketAddress(IDENT_SOURCE_PORT));
            socket.send(new DatagramPacket(request, request.length,
                    new InetSocketAddress(target, IDENT_PORT)));

            byte[] buffer = new byte[MAX_DATAGRAM];
            DatagramPacket response = new DatagramPacket(buffer, buffer.length);
            while (true) {
                long remaining = deadline - System.nanoTime();
                if (remaining <= 0) throw new java.net.SocketTimeoutException("Vehicle identification timed out");
                socket.setSoTimeout(Math.max(1, (int) Math.min(Integer.MAX_VALUE, (remaining + 999_999L) / 1_000_000L)));
                response.setLength(buffer.length);
                socket.receive(response);
                if (!target.equals(response.getAddress())) continue;
                return parseReply(target.getHostAddress(), buffer, response.getOffset(), response.getLength());
            }
        }
    }

    /** Connects through the supplied network and returns true only after an SSH identification line. */
    public static boolean sshAvailable(Network network, String host, int port) {
        Objects.requireNonNull(network, "network");
        String numericHost = Commands.host(host);
        if (port < 1 || port > 65535) throw new IllegalArgumentException("Invalid port");
        long deadline = System.nanoTime() + IDENT_TIMEOUT_MS * 1_000_000L;
        try (Socket socket = new Socket()) {
            network.bindSocket(socket);
            socket.connect(new InetSocketAddress(numericHost, port), remainingMillis(deadline));
            socket.setSoTimeout(remainingMillis(deadline));
            InputStream in = socket.getInputStream();
            ByteArrayOutputStream line = new ByteArrayOutputStream(64);
            boolean terminated = false;
            while (line.size() < 255) {
                socket.setSoTimeout(remainingMillis(deadline));
                int b = in.read();
                if (b < 0) return false;
                if (b == '\n') { terminated = true; break; }
                if (b > 0x7f) return false;
                if (b != '\r') line.write(b);
            }
            if (!terminated) return false;
            String banner = new String(line.toByteArray(), StandardCharsets.US_ASCII);
            return banner.startsWith("SSH-2.0-") || banner.startsWith("SSH-1.99-");
        } catch (Exception e) {
            return false;
        }
    }

    static Vehicle parseReply(String gateway, byte[] bytes, int offset, int length) {
        if (length < 6) throw new IllegalArgumentException("Incomplete HSFZ identification reply");
        long payloadLength = ((bytes[offset] & 0xffL) << 24)
                | ((bytes[offset + 1] & 0xffL) << 16)
                | ((bytes[offset + 2] & 0xffL) << 8)
                | (bytes[offset + 3] & 0xffL);
        int control = ((bytes[offset + 4] & 0xff) << 8) | (bytes[offset + 5] & 0xff);
        if (control != 0x0012 || payloadLength != length - 6L)
            throw new IllegalArgumentException("Invalid HSFZ identification frame");
        String payload = new String(bytes, offset + 6, length - 6, StandardCharsets.US_ASCII);
        for (int i = 0; i < payload.length(); i++) {
            if (payload.charAt(i) > 0x7f) throw new IllegalArgumentException("Non-ASCII identification payload");
        }
        String vin = field(payload, 0);
        String mac = field(payload, 1);
        String diag = field(payload, 2);
        if (vin == null || mac == null || diag == null)
            throw new IllegalArgumentException("Vehicle identity is incomplete");
        return new Vehicle(gateway, diag.toUpperCase(java.util.Locale.ROOT),
                mac.toUpperCase(java.util.Locale.ROOT), vin);
    }

    private static String field(String text, int field) {
        String marker = MARKERS[field];
        String found = null;
        int from = 0;
        while (true) {
            int at = text.indexOf(marker, from);
            if (at < 0) break;
            int start = at + marker.length();
            if (start < text.length() && (text.charAt(start) == ':' || text.charAt(start) == '=')) start++;
            while (start < text.length() && (text.charAt(start) == ' ' || text.charAt(start) == '\t')) start++;
            int end = start;
            while (end < text.length() && !isTerminator(text.charAt(end))
                    && nextMarker(text, end) == null) end++;
            String value = text.substring(start, end).trim();
            int width = WIDTHS[field];
            // Some ident payloads concatenate fixed-width fields with no delimiter.
            if (value.length() != width || !validValue(field, value))
                throw new IllegalArgumentException("Invalid " + marker + " identity field");
            if (found != null && !found.equals(value))
                throw new IllegalArgumentException("Conflicting duplicate " + marker + " fields");
            found = value;
            from = at + marker.length();
        }
        return found;
    }

    private static boolean isTerminator(char c) {
        return c == '\n' || c == '\r' || c == ';' || c == 0 || c == '<';
    }

    private static String nextMarker(String text, int at) {
        for (String marker : MARKERS) if (text.startsWith(marker, at)) return marker;
        return null;
    }

    private static boolean validValue(int field, String value) {
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            boolean ok;
            if (field == 0) ok = (c >= 'A' && c <= 'H') || (c >= 'J' && c <= 'N')
                    || c == 'P' || (c >= 'R' && c <= 'Z')
                    || (c >= '0' && c <= '9');
            else ok = (c >= '0' && c <= '9') || (c >= 'a' && c <= 'f') || (c >= 'A' && c <= 'F');
            if (!ok) return false;
        }
        return true;
    }

    private static int remainingMillis(long deadline) throws java.net.SocketTimeoutException {
        long remaining = deadline - System.nanoTime();
        if (remaining <= 0) throw new java.net.SocketTimeoutException("Connection timed out");
        return Math.max(1, (int) Math.min(Integer.MAX_VALUE, (remaining + 999_999L) / 1_000_000L));
    }
}
