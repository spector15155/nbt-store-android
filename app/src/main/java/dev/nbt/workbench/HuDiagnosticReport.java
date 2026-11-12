package dev.nbt.workbench;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Immutable, exportable diagnostic snapshot for read-only HU collection. */
public final class HuDiagnosticReport {
    public static final String SCHEMA = "NBTPM-HU-REPORT-1";

    private static final String[] EXPECTED_PATHS = new String[] {
            "/fs/sda0/opt/hmi/ID5/bin/HmiMain3D",
            "/fs/sda0/opt/hmi/ID5/lib/libAppFramework.A.so",
            "/fs/sda0/opt/hmi/ID5/lib/libCoreFramework.A.so"
    };

    /** Metadata for one explicitly allowlisted firmware file. */
    public record FirmwareFile(String path, String status, long size, String sha256,
                               int uid, int gid, int mode, String elfHeaderHex) { }

    private final String appVersion;
    private final String collectedAtUtc;
    private final String os;
    private final String release;
    private final String machine;
    private final List<FirmwareFile> firmware;
    private final Map<String, String> states;
    private final List<String> issues;
    private final boolean collectionComplete;
    private final String fingerprint;

    public HuDiagnosticReport(String appVersion, String collectedAtUtc, String os,
                              String release, String machine, List<FirmwareFile> firmware,
                              Map<String, String> states, List<String> issues,
                              boolean collectionComplete) {
        this.appVersion = appVersion;
        this.collectedAtUtc = collectedAtUtc;
        this.os = os;
        this.release = release;
        this.machine = machine;
        this.firmware = immutableList(firmware);
        this.states = immutableMap(states);
        this.issues = immutableList(issues);
        this.collectionComplete = collectionComplete;
        this.fingerprint = computeFingerprint(this.firmware);
    }

    public String json() {
        StringBuilder out = new StringBuilder(1024);
        out.append('{');
        field(out, "schema", SCHEMA).append(',');
        field(out, "target_node", "hu-omap").append(',');
        out.append("\"read_only_collection\":true,");
        out.append("\"writes_performed_by_collector\":false,");
        field(out, "app_version", appVersion).append(',');
        field(out, "collected_at_utc", collectedAtUtc).append(',');
        field(out, "os", os).append(',');
        field(out, "release", release).append(',');
        field(out, "machine", machine).append(',');
        out.append("\"collection_complete\":").append(collectionComplete).append(',');
        out.append("\"native_compatibility_verified\":false,");
        out.append("\"recovery_verified\":false,");
        out.append("\"fingerprint\":");
        appendString(out, fingerprint);
        out.append(',').append("\"firmware\":[");
        for (int i = 0; i < firmware.size(); i++) {
            if (i != 0) out.append(',');
            FirmwareFile file = firmware.get(i);
            out.append('{');
            field(out, "path", file.path()).append(',');
            field(out, "status", file.status()).append(',');
            out.append("\"size\":").append(file.size()).append(',');
            field(out, "sha256", file.sha256()).append(',');
            out.append("\"uid\":").append(file.uid()).append(',');
            out.append("\"gid\":").append(file.gid()).append(',');
            out.append("\"mode\":").append(file.mode()).append(',');
            field(out, "elf_header_hex", file.elfHeaderHex());
            out.append('}');
        }
        out.append("],\"states\":{");
        int index = 0;
        for (Map.Entry<String, String> entry : states.entrySet()) {
            if (index++ != 0) out.append(',');
            appendString(out, entry.getKey()).append(':');
            appendString(out, entry.getValue());
        }
        out.append("},\"issues\":[");
        for (int i = 0; i < issues.size(); i++) {
            if (i != 0) out.append(',');
            appendString(out, issues.get(i));
        }
        return out.append("]}").toString();
    }

    public byte[] jsonBytes() {
        return json().getBytes(StandardCharsets.UTF_8);
    }

    public String fingerprint() {
        return fingerprint;
    }

    private int successfulFirmwareFiles(){
        int count=0;for(FirmwareFile file:firmware)if(file!=null && "ok".equals(file.status()))count++;return count;
    }

    /** Human-readable collection summary; it makes no compatibility or safety claim. */
    public String summary() {
        StringBuilder result = new StringBuilder();
        result.append("HU diagnostic report: ")
                .append(collectionComplete ? "collection complete" : "collection incomplete")
                .append("; ").append(successfulFirmwareFiles()).append(" of 3 firmware files hashed.");
        if (fingerprint != null) result.append(" Fingerprint: ").append(fingerprint).append('.');
        if (!issues.isEmpty()) {
            result.append(" Issues: ");
            for (int i = 0; i < issues.size(); i++) {
                if (i > 0) result.append("; ");
                result.append(issues.get(i));
            }
        }
        return result.toString();
    }

    private static String computeFingerprint(List<FirmwareFile> files) {
        if (files.size() != EXPECTED_PATHS.length) return null;
        StringBuilder material = new StringBuilder(195);
        for (int i = 0; i < EXPECTED_PATHS.length; i++) {
            FirmwareFile file = files.get(i);
            if (file == null || !EXPECTED_PATHS[i].equals(file.path())
                    || !"ok".equals(file.status()) || !isLowerSha256(file.sha256())) return null;
            material.append(file.sha256()).append('\n');
        }
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(material.toString().getBytes(StandardCharsets.US_ASCII));
            StringBuilder hex = new StringBuilder(64);
            for (byte value : digest) {
                int unsigned = value & 0xff;
                hex.append(HEX[unsigned >>> 4]).append(HEX[unsigned & 0x0f]);
            }
            return hex.toString();
        } catch (NoSuchAlgorithmException impossible) {
            throw new AssertionError("SHA-256 is required by the Java platform", impossible);
        }
    }

    private static final char[] HEX = "0123456789abcdef".toCharArray();

    private static boolean isLowerSha256(String value) {
        if (value == null || value.length() != 64) return false;
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (!((c >= '0' && c <= '9') || (c >= 'a' && c <= 'f'))) return false;
        }
        return true;
    }

    private static <T> List<T> immutableList(List<T> source) {
        if (source == null || source.isEmpty()) return Collections.emptyList();
        return Collections.unmodifiableList(new ArrayList<T>(source));
    }

    private static <K, V> Map<K, V> immutableMap(Map<K, V> source) {
        if (source == null || source.isEmpty()) return Collections.emptyMap();
        return Collections.unmodifiableMap(new LinkedHashMap<K, V>(source));
    }

    private static StringBuilder field(StringBuilder out, String name, String value) {
        appendString(out, name).append(':');
        return appendString(out, value);
    }

    /** JSON string escaping for quotes, controls, and UTF-16 surrogate edge cases. */
    private static StringBuilder appendString(StringBuilder out, String value) {
        if (value == null) return out.append("null");
        out.append('"');
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            switch (c) {
                case '"' -> out.append("\\\"");
                case '\\' -> out.append("\\\\");
                case '\b' -> out.append("\\b");
                case '\f' -> out.append("\\f");
                case '\n' -> out.append("\\n");
                case '\r' -> out.append("\\r");
                case '\t' -> out.append("\\t");
                default -> {
                    if (c < 0x20) {
                        appendUnicodeEscape(out, c);
                    } else if (Character.isHighSurrogate(c)) {
                        if (i + 1 < value.length() && Character.isLowSurrogate(value.charAt(i + 1))) {
                            out.append(c).append(value.charAt(++i));
                        } else {
                            appendUnicodeEscape(out, c);
                        }
                    } else if (Character.isLowSurrogate(c)) {
                        appendUnicodeEscape(out, c);
                    } else {
                        out.append(c);
                    }
                }
            }
        }
        return out.append('"');
    }

    private static void appendUnicodeEscape(StringBuilder out, char c) {
        out.append("\\u");
        for (int shift = 12; shift >= 0; shift -= 4) out.append(HEX[(c >>> shift) & 0x0f]);
    }
}
