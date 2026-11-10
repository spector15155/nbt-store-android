package dev.nbt.workbench;

import java.nio.charset.StandardCharsets;

/** Dependency-free parser checks; run main() with the app classes and Android API stub on the classpath. */
public final class VehicleDiscoveryTest {
    private static final String VIN = "WBA12345678901234";
    private static final String MAC = "AABBCCDDEEFF";

    public static void main(String[] args) {
        acceptsDelimitedFieldsAndNormalizesNetworkIdentity();
        acceptsFixedWidthConcatenatedFields();
        rejectsConflictingDuplicates();
        rejectsInvalidCharactersAndOverlongValues();
        rejectsIncorrectFrameLength();
    }

    private static void acceptsDelimitedFieldsAndNormalizesNetworkIdentity() {
        VehicleDiscovery.Vehicle v = parse("DIAGADR:0a\nBMWMAC=aabbccddeeff\nBMWVIN=" + VIN + "\n");
        equal("0A", v.diag());
        equal("AABBCCDDEEFF", v.mac());
        equal(VIN, v.vin());
        equal("192.0.2.1", v.gateway());
    }

    private static void acceptsFixedWidthConcatenatedFields() {
        VehicleDiscovery.Vehicle v = parse("BMWVIN" + VIN + "BMWMAC" + MAC + "DIAGADR0A");
        equal("0A", v.diag());
        equal(MAC, v.mac());
        equal(VIN, v.vin());
    }

    private static void rejectsConflictingDuplicates() {
        rejects("BMWVIN" + VIN + " BMWVINWBA12345678901235 BMWMAC" + MAC + "DIAGADR0A");
    }

    private static void rejectsInvalidCharactersAndOverlongValues() {
        rejects("BMWVINI" + VIN.substring(1) + "BMWMAC" + MAC + "DIAGADR0A");
        rejects("BMWVIN" + VIN + "BMWMAC" + MAC + "F DIAGADR0A");
        rejects("BMWVIN" + VIN + "BMWMAC" + MAC + "DIAGADR0G");
    }

    private static void rejectsIncorrectFrameLength() {
        byte[] frame = frame("BMWVIN" + VIN + "BMWMAC" + MAC + "DIAGADR0A");
        frame[3]++;
        try {
            VehicleDiscovery.parseReply("192.0.2.1", frame, 0, frame.length);
            throw new AssertionError("expected malformed HSFZ length rejection");
        } catch (IllegalArgumentException expected) { }
    }

    private static VehicleDiscovery.Vehicle parse(String payload) {
        byte[] frame = frame(payload);
        return VehicleDiscovery.parseReply("192.0.2.1", frame, 0, frame.length);
    }

    private static void rejects(String payload) {
        try {
            parse(payload);
            throw new AssertionError("expected invalid identity rejection: " + payload);
        } catch (IllegalArgumentException expected) { }
    }

    private static byte[] frame(String payload) {
        byte[] body = payload.getBytes(StandardCharsets.US_ASCII);
        byte[] bytes = new byte[6 + body.length];
        bytes[3] = (byte) body.length;
        bytes[4] = 0;
        bytes[5] = 0x12;
        System.arraycopy(body, 0, bytes, 6, body.length);
        return bytes;
    }

    private static void equal(String expected, String actual) {
        if (!expected.equals(actual)) throw new AssertionError("expected " + expected + " but got " + actual);
    }
}
