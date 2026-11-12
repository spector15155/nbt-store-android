package dev.nbt.workbench;

import java.util.List;

/** Pure IPv4 candidate-generation checks; no network access is performed. */
public final class AutoDiscoveryTest {
    public static void main(String[] args) {
        scansOnlyLocal24ForWidePrefix();
        includesDocumentedHostOnlyWhenOnLink();
        handlesPointToPointPrefix();
        capsTotalCandidatesAndOmitsLocalAddresses();
    }

    private static void scansOnlyLocal24ForWidePrefix() {
        List<String> hosts = AutoDiscovery.sshCandidates(List.of(new AutoDiscovery.Ipv4Prefix("172.16.153.182", 16)));
        equal(253, hosts.size());
        check(hosts.contains("172.16.153.57"));
        check(!hosts.contains("172.16.154.1"));
        check(!hosts.contains("172.16.153.182"));
    }

    private static void includesDocumentedHostOnlyWhenOnLink() {
        List<String> onLink = AutoDiscovery.sshCandidates(List.of(new AutoDiscovery.Ipv4Prefix("169.254.1.10", 16)));
        check(onLink.contains("169.254.199.99"));
        List<String> offLink = AutoDiscovery.sshCandidates(List.of(new AutoDiscovery.Ipv4Prefix("172.16.153.182", 24)));
        check(!offLink.contains("169.254.199.99"));
    }

    private static void handlesPointToPointPrefix() {
        List<String> hosts = AutoDiscovery.sshCandidates(List.of(new AutoDiscovery.Ipv4Prefix("192.0.2.10", 31)));
        equal(1, hosts.size());
        check(hosts.contains("192.0.2.11"));
    }

    private static void capsTotalCandidatesAndOmitsLocalAddresses() {
        List<String> hosts = AutoDiscovery.sshCandidates(List.of(
                new AutoDiscovery.Ipv4Prefix("10.1.1.1", 24),
                new AutoDiscovery.Ipv4Prefix("10.2.2.1", 24)));
        check(hosts.size() <= 256);
        check(!hosts.contains("10.1.1.1"));
        check(!hosts.contains("10.2.2.1"));
    }

    private static void check(boolean condition) {
        if (!condition) throw new AssertionError("candidate check failed");
    }
    private static void equal(int expected, int actual) {
        if (expected != actual) throw new AssertionError("expected " + expected + " but got " + actual);
    }
}
