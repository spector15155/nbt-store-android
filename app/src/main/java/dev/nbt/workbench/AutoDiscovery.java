package dev.nbt.workbench;

import android.net.LinkAddress;
import android.net.LinkProperties;
import android.net.Network;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletionService;
import java.util.concurrent.ExecutorCompletionService;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

/** Bounded Ethernet discovery. Returned addresses are candidates, not authenticated identities. */
public final class AutoDiscovery {
    private static final int UDP_SOURCE = 7811;
    private static final int UDP_DESTINATION = 6811;
    private static final long UDP_WINDOW_MS = 5_000;
    private static final long SSH_WINDOW_MS = 20_000;
    private static final int SOCKET_TIMEOUT_MS = 500;
    private static final int MAX_SSH_CANDIDATES = 256;
    private static final int MAX_SSH_WORKERS = 8;
    private static final byte[] IDENT_REQUEST = {0, 0, 0, 0, 0, 0x11};
    private static final String DOCUMENTED_HU = "169.254.199.99";

    private AutoDiscovery() {}

    /** Broadcasts HSFZ identification on each IPv4 link broadcast and listens for at most five seconds. */
    public static List<VehicleDiscovery.Vehicle> vehicles(Network network, LinkProperties links) throws Exception {
        requireIpv4(network, links);
        List<Inet4Address> broadcasts = broadcasts(links);
        if (broadcasts.isEmpty()) throw new IllegalStateException("No usable IPv4 broadcast address on this network");
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(UDP_WINDOW_MS);
        Map<String, VehicleDiscovery.Vehicle> found = new LinkedHashMap<>();
        try (DatagramSocket socket = new DatagramSocket(null)) {
            network.bindSocket(socket);
            socket.setReuseAddress(true);
            socket.setBroadcast(true);
            socket.bind(new InetSocketAddress(UDP_SOURCE));
            for (Inet4Address broadcast : broadcasts) {
                socket.send(new DatagramPacket(IDENT_REQUEST, IDENT_REQUEST.length,
                        new InetSocketAddress(broadcast, UDP_DESTINATION)));
            }
            byte[] buffer = new byte[65_507];
            while (true) {
                if (Thread.currentThread().isInterrupted()) throw new InterruptedException("Vehicle discovery interrupted");
                long remaining = deadline - System.nanoTime();
                if (remaining <= 0) break;
                socket.setSoTimeout((int) Math.max(1, Math.min(SOCKET_TIMEOUT_MS,
                        TimeUnit.NANOSECONDS.toMillis(remaining))));
                DatagramPacket packet = new DatagramPacket(buffer, buffer.length);
                try { socket.receive(packet); }
                catch (java.net.SocketTimeoutException timeout) { continue; }
                if (Thread.currentThread().isInterrupted()) throw new InterruptedException("Vehicle discovery interrupted");
                if (!(packet.getAddress() instanceof Inet4Address)) continue;
                String address = packet.getAddress().getHostAddress();
                if (!isUsableOnLink(packet.getAddress(), links) || isLocal(address, links)) continue;
                try {
                    VehicleDiscovery.Vehicle vehicle = VehicleDiscovery.parseReply(address, buffer,
                            packet.getOffset(), packet.getLength());
                    VehicleDiscovery.Vehicle previous = found.get(address);
                    if (previous != null && !previous.equals(vehicle)) {
                        throw new IllegalStateException("Ambiguous vehicle identity response from " + address);
                    } else if (previous == null) {
                        if (found.size() >= 32)
                            throw new IllegalStateException("More than 32 vehicles answered discovery");
                        found.put(address, vehicle);
                    }
                } catch (IllegalArgumentException malformed) {
                    // Ignore malformed or incomplete advertisements; they are not candidates.
                }
            }
        }
        return Collections.unmodifiableList(new ArrayList<>(found.values()));
    }

    /** Finds hosts on the directly connected IPv4 links that present an SSH protocol banner. */
    public static List<String> sshHosts(Network network, LinkProperties links) throws Exception {
        requireIpv4(network, links);
        List<String> candidates = sshCandidates(links);
        if (candidates.isEmpty()) return Collections.emptyList();
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(SSH_WINDOW_MS);
        ExecutorService pool = Executors.newFixedThreadPool(MAX_SSH_WORKERS);
        CompletionService<String> completion = new ExecutorCompletionService<>(pool);
        List<Future<String>> tasks = new ArrayList<>();
        List<String> found = new ArrayList<>();
        try {
            for (String host : candidates) tasks.add(completion.submit(() -> hasSshBanner(network, host, deadline) ? host : null));
            for (int i = 0; i < tasks.size(); i++) {
                long remaining = deadline - System.nanoTime();
                if (remaining <= 0) break;
                Future<String> result = completion.poll(remaining, TimeUnit.NANOSECONDS);
                if (result == null) break;
                try {
                    String host = result.get();
                    if (host != null) found.add(host);
                } catch (java.util.concurrent.ExecutionException ignored) { }
            }
            if (Thread.currentThread().isInterrupted()) throw new InterruptedException("SSH discovery interrupted");
            return Collections.unmodifiableList(found);
        } finally {
            for (Future<String> task : tasks) task.cancel(true);
            pool.shutdownNow();
        }
    }

    private static boolean hasSshBanner(Network network, String host, long overallDeadline) {
        long probeDeadline = Math.min(overallDeadline,
                System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(SOCKET_TIMEOUT_MS));
        try (Socket socket = new Socket()) {
            network.bindSocket(socket);
            socket.connect(new InetSocketAddress(host, 22), remainingMillis(probeDeadline));
            socket.setSoTimeout(remainingMillis(probeDeadline));
            InputStream input = socket.getInputStream();
            ByteArrayOutputStream line = new ByteArrayOutputStream(64);
            while (line.size() < 255) {
                if (Thread.currentThread().isInterrupted()) return false;
                socket.setSoTimeout(remainingMillis(probeDeadline));
                int b = input.read();
                if (b < 0) return false;
                if (b == '\n') {
                    String banner = new String(line.toByteArray(), StandardCharsets.US_ASCII);
                    return banner.startsWith("SSH-2.0-") || banner.startsWith("SSH-1.99-");
                }
                if (b > 0x7f) return false;
                if (b != '\r') line.write(b);
            }
        } catch (Exception ignored) { }
        return false;
    }

    static List<String> sshCandidates(LinkProperties links) {
        List<Ipv4Prefix> prefixes = new ArrayList<>();
        for (LinkAddress link : links.getLinkAddresses())
            if (link.getAddress() instanceof Inet4Address)
                prefixes.add(new Ipv4Prefix(link.getAddress().getHostAddress(), link.getPrefixLength()));
        return sshCandidates(prefixes);
    }

    static record Ipv4Prefix(String address, int prefixLength) {}

    static List<String> sshCandidates(List<Ipv4Prefix> prefixes) {
        Set<String> values = new LinkedHashSet<>();
        Set<String> localAddresses = new LinkedHashSet<>();
        for (Ipv4Prefix p : prefixes) localAddresses.add(p.address());
        long reference = ipv4ToLong(parseIpv4(DOCUMENTED_HU));
        boolean referenceOnLink = false;
        for (Ipv4Prefix p : prefixes) {
            long local = ipv4ToLong(parseIpv4(p.address()));
            int prefix = p.prefixLength();
            if (prefix < 0 || prefix > 32) continue;
            long mask = prefix == 0 ? 0 : (0xffffffffL << (32 - prefix)) & 0xffffffffL;
            if ((reference & mask) == (local & mask)) referenceOnLink = true;
        }
        for (Ipv4Prefix p : prefixes) {
            long local = ipv4ToLong(parseIpv4(p.address()));
            int prefix = p.prefixLength();
            if (prefix < 0 || prefix > 32) continue;
            // Avoid enormous scans: a wide interface is narrowed to the local /24.
            int scanPrefix = prefix < 24 ? 24 : prefix;
            long scanMask = scanPrefix == 0 ? 0 : (0xffffffffL << (32 - scanPrefix)) & 0xffffffffL;
            long scanNetwork = local & scanMask;
            long scanBroadcast = scanNetwork | (~scanMask & 0xffffffffL);
            long start = scanPrefix >= 31 ? scanNetwork : scanNetwork + 1;
            long end = scanPrefix >= 31 ? scanBroadcast : scanBroadcast - 1;
            for (long candidate = start; candidate <= end && values.size() < MAX_SSH_CANDIDATES; candidate++) {
                String candidateIp = longToIpv4(candidate);
                if (localAddresses.contains(candidateIp) || !isUsableCandidate(candidate)) continue;
                values.add(candidateIp);
            }
            if (values.size() >= MAX_SSH_CANDIDATES) break;
        }
        if (referenceOnLink && !localAddresses.contains(DOCUMENTED_HU)
                && values.size() < MAX_SSH_CANDIDATES) values.add(DOCUMENTED_HU);
        return new ArrayList<>(values);
    }

    private static boolean isUsableCandidate(long address) {
        int first = (int) ((address >>> 24) & 255);
        return first != 0 && first != 127 && first < 224;
    }

    private static boolean isLocal(String address, LinkProperties links) {
        for (LinkAddress link : links.getLinkAddresses())
            if (address.equals(link.getAddress().getHostAddress())) return true;
        return false;
    }

    private static boolean isUsableOnLink(InetAddress address, LinkProperties links) {
        if (!(address instanceof Inet4Address)) return false;
        long target = ipv4ToLong((Inet4Address) address);
        if (!isUsableCandidate(target)) return false;
        for (LinkAddress link : links.getLinkAddresses()) {
            if (!(link.getAddress() instanceof Inet4Address)) continue;
            int prefix = link.getPrefixLength();
            if (prefix < 0 || prefix > 32) continue;
            long mask = prefix == 0 ? 0 : (0xffffffffL << (32 - prefix)) & 0xffffffffL;
            if ((target & mask) == (ipv4ToLong((Inet4Address) link.getAddress()) & mask)) return true;
        }
        return false;
    }

    private static int remainingMillis(long deadline) throws java.net.SocketTimeoutException {
        long remaining = deadline - System.nanoTime();
        if (remaining <= 0) throw new java.net.SocketTimeoutException("Discovery probe timed out");
        return Math.max(1, (int) Math.min(Integer.MAX_VALUE, TimeUnit.NANOSECONDS.toMillis(remaining)));
    }

    private static List<Inet4Address> broadcasts(LinkProperties links) {
        Set<String> result = new LinkedHashSet<>();
        for (LinkAddress link : links.getLinkAddresses()) {
            if (!(link.getAddress() instanceof Inet4Address)) continue;
            Inet4Address local = (Inet4Address) link.getAddress();
            int prefix = link.getPrefixLength();
            if (prefix < 0 || prefix > 30) continue;
            long mask = (0xffffffffL << (32 - prefix)) & 0xffffffffL;
            long broadcast = (ipv4ToLong(local) & mask) | (~mask & 0xffffffffL);
            result.add(longToIpv4(broadcast));
        }
        List<Inet4Address> out = new ArrayList<>();
        for (String address : result) {
            try { out.add((Inet4Address) InetAddress.getByName(address)); }
            catch (Exception impossible) { throw new AssertionError(impossible); }
        }
        return out;
    }

    private static List<Inet4Address> requireIpv4(Network network, LinkProperties links) {
        if (network == null || links == null) throw new IllegalArgumentException("Network and link properties are required");
        List<Inet4Address> result = new ArrayList<>();
        for (LinkAddress address : links.getLinkAddresses())
            if (address.getAddress() instanceof Inet4Address) result.add((Inet4Address) address.getAddress());
        if (result.isEmpty()) throw new IllegalStateException("No IPv4 address is available on this network");
        return result;
    }

    private static Inet4Address parseIpv4(String value) {
        try { return (Inet4Address) InetAddress.getByName(value); }
        catch (Exception impossible) { throw new AssertionError(impossible); }
    }
    private static long ipv4ToLong(Inet4Address address) {
        byte[] b = address.getAddress();
        return ((b[0] & 255L) << 24) | ((b[1] & 255L) << 16) | ((b[2] & 255L) << 8) | (b[3] & 255L);
    }
    private static String longToIpv4(long value) {
        return ((value >>> 24) & 255) + "." + ((value >>> 16) & 255) + "."
                + ((value >>> 8) & 255) + "." + (value & 255);
    }
}
