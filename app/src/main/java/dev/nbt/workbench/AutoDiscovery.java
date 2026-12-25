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
    private static final String DIRECT_HU = "169.254.199.119";

    private AutoDiscovery() {}

    private static String failureDetail(Exception error){String value=error.getClass().getSimpleName()+": "+String.valueOf(error.getMessage());if(error.getCause()!=null)value+="; "+error.getCause().getClass().getSimpleName()+": "+String.valueOf(error.getCause().getMessage());return value.length()>350?value.substring(0,350):value;}
    private static final class EnetDenied extends SecurityException {
        EnetDenied(Throwable cause){
            super("Android denied access to ENET. Unplug the USB Ethernet adapter, reconnect it and try again.",cause);
        }
    }

    private static boolean denied(Throwable error){
        for(int i=0;i<6 && error!=null;i++,error=error.getCause()){
            String message=String.valueOf(error.getMessage());
            if(error instanceof SecurityException || message.contains("EPERM") || message.contains("EACCES")
                    || message.toLowerCase(java.util.Locale.ROOT).contains("permission denied"))return true;
        }
        return false;
    }

    private static DatagramSocket vehicleSocket(Network network,java.util.function.Consumer<String> progress)throws Exception{
        for(int attempt=0;;attempt++){
            DatagramSocket socket=null;
            try{
                socket=new DatagramSocket(null);
                network.bindSocket(socket);
                socket.setReuseAddress(true);
                socket.setBroadcast(true);
                socket.bind(new InetSocketAddress(UDP_SOURCE));
                return socket;
            }catch(Exception failure){
                if(socket!=null)socket.close();
                if(!denied(failure))throw failure;
                progress.accept("Android denied ENET bind: "+failureDetail(failure));
                if(attempt==2 || failure instanceof SecurityException)throw new EnetDenied(failure);
                Thread.sleep(400L);
            }
        }
    }

    /** Broadcasts HSFZ identification on each IPv4 link broadcast and listens for at most five seconds. */
    public static List<VehicleDiscovery.Vehicle> vehicles(Network network, LinkProperties links) throws Exception {
        return vehicles(network,links,message->{});
    }
    public static List<VehicleDiscovery.Vehicle> vehicles(Network network,LinkProperties links,java.util.function.Consumer<String> progress)throws Exception{
        return vehicles(network,links,progress,vehicle->false);
    }
    static List<VehicleDiscovery.Vehicle> vehicles(Network network,LinkProperties links,
            java.util.function.Consumer<String> progress,java.util.function.Predicate<VehicleDiscovery.Vehicle> remembered)throws Exception{
        requireIpv4(network, links);
        List<Inet4Address> broadcasts = broadcasts(links);
        if (broadcasts.isEmpty()) throw new IllegalStateException("No usable IPv4 broadcast address on this network");
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(UDP_WINDOW_MS);
        Map<String, VehicleDiscovery.Vehicle> found = new LinkedHashMap<>();
        try (DatagramSocket socket = vehicleSocket(network,progress)) {
            progress.accept("Vehicle discovery: UDP 6811 identification; SSH port 22 is not scanned. Link: "+links.getLinkAddresses().toString());
            for (Inet4Address broadcast : broadcasts) {
                try{socket.send(new DatagramPacket(IDENT_REQUEST, IDENT_REQUEST.length,new InetSocketAddress(broadcast,UDP_DESTINATION)));}
                catch(java.io.IOException e){progress.accept("Discovery warning at "+broadcast.getHostAddress()+": "+failureDetail(e)+". Link-specific discovery continues.");}
            }
            for(String address:gatewayCandidates(links)){
                try{socket.send(new DatagramPacket(IDENT_REQUEST,IDENT_REQUEST.length,new InetSocketAddress(address,UDP_DESTINATION)));}
                catch(java.io.IOException e){progress.accept("Discovery unicast failed at "+address+": "+failureDetail(e));}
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
                        if(found.size()==1 && remembered.test(vehicle))break;
                        // Allow other gateways to answer without waiting out the no-reply timeout.
                        if(found.size()==1)deadline=Math.min(deadline,System.nanoTime()+TimeUnit.MILLISECONDS.toNanos(600));
                    }
                } catch (IllegalArgumentException malformed) {
                    progress.accept("Rejected incomplete/invalid vehicle identity from "+address);
                    // Ignore malformed or incomplete advertisements; they are not candidates.
                }
            }
        }
        // Like the reference APK, a discovery reply alone is not an open diagnostic channel.
        java.util.Iterator<Map.Entry<String,VehicleDiscovery.Vehicle>> entries=found.entrySet().iterator();
        while(entries.hasNext()){
            Map.Entry<String,VehicleDiscovery.Vehicle> entry=entries.next();
            progress.accept("Checking diagnostic TCP 6801 at "+entry.getKey()+" (not SSH)");
            if(!diagnosticAvailable(network,entry.getKey())){progress.accept("Identity received but TCP 6801 is unavailable at "+entry.getKey());entries.remove();}
        }
        progress.accept("Vehicle discovery complete: "+found.size()+" identified diagnostic gateways");
        return Collections.unmodifiableList(new ArrayList<>(found.values()));
    }
    static List<String> gatewayCandidates(LinkProperties links){
        Set<String> values=new LinkedHashSet<>();
        for(String address:new String[]{DOCUMENTED_HU,DIRECT_HU}){
            try{if(isUsableOnLink(InetAddress.getByName(address),links) && !isLocal(address,links))values.add(address);}catch(Exception ignored){}
        }
        for(android.net.RouteInfo route:links.getRoutes()){
            InetAddress gateway=route.getGateway();
            if(gateway instanceof Inet4Address && isUsableOnLink(gateway,links) && !isLocal(gateway.getHostAddress(),links))values.add(gateway.getHostAddress());
        }
        return new ArrayList<>(values);
    }
    private static boolean diagnosticAvailable(Network network,String host){
        try(Socket socket=network.getSocketFactory().createSocket()){
            socket.connect(new InetSocketAddress(host,6801),800);return true;
        }catch(Exception e){if(denied(e))throw new EnetDenied(e);return false;}
    }
    /** Called only after provider success, or by an explicit existing-SSH action. Never activates. */
    static List<String> sshAfterActivation(Network network,LinkProperties links,String gateway,boolean providerConfirmed,java.util.function.Consumer<String> progress)throws Exception{
        if(!providerConfirmed)throw new java.io.IOException("SSH discovery requires provider success; use the explicit existing-SSH action to skip activation");
        requireIpv4(network,links);
        Set<String> preferred=new LinkedHashSet<>();
        if(isUsableOnLink(InetAddress.getByName(Commands.host(gateway)),links) && !isLocal(gateway,links))preferred.add(gateway);
        preferred.addAll(gatewayCandidates(links));
        long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(8);
        for(int round=0;round<3 && System.nanoTime()<deadline;round++){
            if(Thread.currentThread().isInterrupted())throw new InterruptedException("SSH availability check cancelled");
            progress.accept("SSH activation completed. Checking known HU addresses, pass "+(round+1)+" of 3");
            for(String address:preferred)if(hasSshBanner(network,address,deadline))return Collections.singletonList(address);
            if(round<2)Thread.sleep(round==0?300:800);
        }
        progress.accept("Known addresses have no SSH banner yet. Running the bounded post-activation subnet search");
        return sshHosts(network,links);
    }

    /** Finds hosts on the directly connected IPv4 links that present an SSH protocol banner. */
    public static List<String> sshHosts(Network network,LinkProperties links)throws Exception{return sshHosts(network,links,message->{});}
    public static List<String> sshHosts(Network network, LinkProperties links,java.util.function.Consumer<String> progress) throws Exception {
        requireIpv4(network, links);
        List<String> candidates = sshCandidates(links);
        if (candidates.isEmpty()) return Collections.emptyList();
        long started=System.nanoTime();progress.accept("Bounded SSH search: "+candidates.size()+" candidates, "+MAX_SSH_WORKERS+" workers, "+SOCKET_TIMEOUT_MS+" ms per probe");
        long deadline = started + TimeUnit.MILLISECONDS.toNanos(SSH_WINDOW_MS);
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
                } catch (java.util.concurrent.ExecutionException failed) {
                    if(failed.getCause() instanceof EnetDenied refusal)throw refusal;
                }
            }
            if (Thread.currentThread().isInterrupted()) throw new InterruptedException("SSH discovery interrupted");
            progress.accept("SSH search complete: "+found.size()+" candidates "+found+"; duration ms="+TimeUnit.NANOSECONDS.toMillis(System.nanoTime()-started));
            return Collections.unmodifiableList(found);
        } finally {
            for (Future<String> task : tasks) task.cancel(true);
            pool.shutdownNow();
        }
    }

    static boolean hasSshBanner(Network network, String host, long overallDeadline) {
        return hasSshBanner(network,host,overallDeadline,message->{});
    }
    static boolean hasSshBanner(Network network,String host,long overallDeadline,java.util.function.Consumer<String> progress){
        long started=System.nanoTime();String result="No complete SSH banner within 255 bytes",stage="create_socket";
        long probeDeadline = Math.min(overallDeadline,
                System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(SOCKET_TIMEOUT_MS));
        try (Socket socket = new Socket()) {
            stage="bind_network";
            network.bindSocket(socket);
            stage="connect";
            socket.connect(new InetSocketAddress(host, 22), remainingMillis(probeDeadline));
            stage="read_banner";
            socket.setSoTimeout(remainingMillis(probeDeadline));
            InputStream input = socket.getInputStream();
            ByteArrayOutputStream line = new ByteArrayOutputStream(64);
            while (line.size() < 255) {
                if (Thread.currentThread().isInterrupted()){result="Cancelled";return false;}
                socket.setSoTimeout(remainingMillis(probeDeadline));
                int b = input.read();
                if (b < 0){result="Connection closed before SSH banner";return false;}
                if (b == '\n') {
                    String banner = new String(line.toByteArray(), StandardCharsets.US_ASCII);
                    boolean ssh=banner.startsWith("SSH-2.0-") || banner.startsWith("SSH-1.99-");
                    result=ssh?"SSH banner received":"Non-SSH identification line";return ssh;
                }
                if (b > 0x7f){result="Non-ASCII identification line";return false;}
                if (b != '\r') line.write(b);
            }
        } catch (Exception failure) {
            String detail=String.valueOf(failure.getMessage());
            if(failure.getCause()!=null)detail+="; cause="+failure.getCause().getClass().getSimpleName()+": "+failure.getCause().getMessage();
            if(detail.length()>300)detail=detail.substring(0,300);
            result=failure.getClass().getSimpleName()+": "+detail;
            if(denied(failure))throw new EnetDenied(failure);
        }finally{
            progress.accept("SSH probe "+host+":22; stage="+stage+"; "+result+"; duration ms="+TimeUnit.NANOSECONDS.toMillis(System.nanoTime()-started));
        }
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
        for(String referenceAddress:new String[]{DOCUMENTED_HU,DIRECT_HU}){
            long reference=ipv4ToLong(parseIpv4(referenceAddress));
            for(Ipv4Prefix p:prefixes){
                if(p.prefixLength()<1 || p.prefixLength()>32)continue;
                long mask=(0xffffffffL<<(32-p.prefixLength()))&0xffffffffL;
                if((reference&mask)==(ipv4ToLong(parseIpv4(p.address()))&mask) && !localAddresses.contains(referenceAddress)){values.add(referenceAddress);break;}
            }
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
        return new ArrayList<>(values);
    }

    private static boolean isUsableCandidate(long address) {
        int first = (int) ((address >>> 24) & 255);
        return first != 0 && first != 127 && first < 224;
    }

    static boolean isLocal(String address, LinkProperties links) {
        for (LinkAddress link : links.getLinkAddresses())
            if (address.equals(link.getAddress().getHostAddress())) return true;
        return false;
    }

    static boolean isUsableOnLink(InetAddress address, LinkProperties links) {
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

    static List<Inet4Address> broadcasts(LinkProperties links) {
        Set<String> result = new LinkedHashSet<>();
        result.add("255.255.255.255");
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
