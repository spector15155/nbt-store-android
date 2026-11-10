import dev.nbt.workbench.HsfzGuard;
import dev.nbt.workbench.RelayCodec;
import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

public class UnlockProtocolTest {
    private static byte[] hsfz(int control, int target, int... request) {
        int length = 2 + request.length; // source/target + UDS bytes; control excluded
        byte[] frame = new byte[6 + length];
        frame[0] = (byte) (length >>> 24);
        frame[1] = (byte) (length >>> 16);
        frame[2] = (byte) (length >>> 8);
        frame[3] = (byte) length;
        frame[4] = (byte) (control >>> 8);
        frame[5] = (byte) control;
        frame[6] = (byte) 0xf4;
        frame[7] = (byte) target;
        for (int i = 0; i < request.length; i++) frame[8 + i] = (byte) request[i];
        return frame;
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    private static void expectRejected(byte[] bytes, String label) throws Exception {
        try {
            new HsfzGuard().accept(bytes);
            throw new AssertionError("Expected rejection: " + label);
        } catch (IOException expected) {
            // expected
        }
    }

    private static List<byte[]> concatResults(List<byte[]> left, List<byte[]> right) {
        List<byte[]> result = new ArrayList<>(left);
        result.addAll(right);
        return result;
    }

    private static void testStreaming() throws Exception {
        byte[] valid = hsfz(1, 0x63, 0x22, 0xf1, 0x90);
        // Every possible two-chunk split returns no partial frame and then one full frame.
        for (int split = 0; split <= valid.length; split++) {
            HsfzGuard guard = new HsfzGuard();
            List<byte[]> first = guard.accept(Arrays.copyOfRange(valid, 0, split));
            if (split < valid.length) check(first.isEmpty(), "partial frame escaped at split " + split);
            else check(first.size() == 1 && Arrays.equals(first.get(0), valid), "whole first chunk failed");
            check(guard.hasPending() == (split > 0 && split < valid.length), "pending mismatch at split " + split);
            List<byte[]> second = guard.accept(Arrays.copyOfRange(valid, split, valid.length));
            if (split < valid.length) check(second.size() == 1 && Arrays.equals(second.get(0), valid), "bad split frame " + split);
            else check(second.isEmpty(), "unexpected duplicate frame at split " + split);
            check(!guard.hasPending(), "completed frame remained pending");
        }

        // One-byte chunks, plus multiple complete frames in a single input chunk.
        HsfzGuard bytewise = new HsfzGuard();
        List<byte[]> bytewiseFrames = new ArrayList<>();
        for (byte value : valid) bytewiseFrames = concatResults(bytewiseFrames, bytewise.accept(new byte[]{value}));
        check(bytewiseFrames.size() == 1 && Arrays.equals(bytewiseFrames.get(0), valid), "bytewise stream failed");
        byte[] other = hsfz(1, 0x63, 0x3e, 0x00);
        List<byte[]> combined = new HsfzGuard().accept(concat(valid, other));
        check(combined.size() == 2 && Arrays.equals(combined.get(0), valid)
                && Arrays.equals(combined.get(1), other), "combined frames failed");

        HsfzGuard partial = new HsfzGuard();
        partial.accept(Arrays.copyOf(valid, valid.length - 1));
        check(partial.hasPending(), "truncated frame should remain pending");

        byte[] captured = {0, 0, 0, 6, 0, 1, (byte) 0xf4, 0x63, 0x31, 0x01, (byte) 0xfd, (byte) 0xac};
        List<byte[]> capturedResult = new HsfzGuard().accept(captured);
        check(capturedResult.size() == 1 && Arrays.equals(capturedResult.get(0), captured),
                "captured HSFZ routine frame rejected");
    }

    private static byte[] concat(byte[] a, byte[] b) {
        byte[] both = Arrays.copyOf(a, a.length + b.length);
        System.arraycopy(b, 0, both, a.length, b.length);
        return both;
    }

    private static void testAllowlistAndDenials() throws Exception {
        byte[][] allowed = {
                hsfz(1, 0x63, 0x10, 0x01), hsfz(1, 0x63, 0x10, 0x03),
                hsfz(1, 0x63, 0x22, 0xf1, 0x90), hsfz(1, 0x63, 0x27, 0x01),
                hsfz(1, 0x63, 0x3e, 0x00), hsfz(1, 0x63, 0x3e, 0x80),
                hsfz(1, 0x63, 0x31, 0x01, 0x10, 0x0e),
                hsfz(1, 0x63, 0x31, 0x01, 0xfd, 0xac)
        };
        for (byte[] frame : allowed) {
            List<byte[]> result = new HsfzGuard().accept(frame);
            check(result.size() == 1 && Arrays.equals(result.get(0), frame), "allowed frame rejected");
        }

        expectRejected(hsfz(0x11, 0x63, 0x22, 0xf1, 0x90), "ident control");
        expectRejected(hsfz(2, 0x63, 0x22, 0xf1, 0x90), "unknown control");
        expectRejected(hsfz(1, 0xff, 0x22, 0xf1, 0x90), "broadcast target");
        expectRejected(hsfz(1, 0x63, 0x10, 0x02), "programming session");
        expectRejected(hsfz(1, 0x63, 0x11, 0x01), "ECU reset");
        expectRejected(hsfz(1, 0x63, 0x2e, 0xf1, 0x90, 0x00), "write DID");
        expectRejected(hsfz(1, 0x63, 0x34, 0x00, 0x00), "download");
        expectRejected(hsfz(1, 0x63, 0x31, 0x01, 0xfd, 0xee, 0x38), "known destructive routine");
        expectRejected(hsfz(1, 0x63, 0x31, 0x02, 0x10, 0x0e), "routine start mode");
        expectRejected(hsfz(1, 0x63, 0x99), "unknown service");
        expectRejected(hsfz(1, 0x63, 0x22, 0xf1), "short read DID");
        expectRejected(hsfz(1, 0x63, 0x22, 0xf1, 0x90, 0x01), "partial second read DID");

        HsfzGuard poisoned = new HsfzGuard();
        try {
            poisoned.accept(concat(hsfz(1, 0x63, 0x22, 0xf1, 0x90), hsfz(1, 0x63, 0x11, 0x01)));
            throw new AssertionError("valid prefix plus denied frame accepted");
        } catch (IOException expected) { }
        try {
            poisoned.accept(hsfz(1, 0x63, 0x22, 0xf1, 0x90));
            throw new AssertionError("rejected stream was not poisoned");
        } catch (IOException expected) { }
    }

    private static void testMalformedLengths() throws Exception {
        expectRejected(new byte[]{(byte) 0x80, 0, 0, 0}, "unsigned oversized length");
        expectRejected(new byte[]{-1, -1, -1, -1}, "negative signed length / uint32 max");
        expectRejected(new byte[]{0, 1, 0, 1}, "oversized length");
        expectRejected(new byte[]{0, 0, 0, 2}, "empty HSFZ request payload");
    }

    private static void testRelayCodecRegression() throws Exception {
        byte[] identity = RelayCodec.identity("10", "AABBCCDDEEFF", "WBA12345678901234");
        DataInputStream input = new DataInputStream(new ByteArrayInputStream(identity));
        check(input.readUnsignedByte() == 1, "identity tag");
        for (String expected : new String[]{"10", "AABBCCDDEEFF", "WBA12345678901234"}) {
            byte[] field = new byte[input.readInt()];
            input.readFully(field);
            check(expected.equals(new String(field, "US-ASCII")), "identity field mismatch");
        }
        try {
            RelayCodec.identity("10", "bad", "WBA12345678901234");
            throw new AssertionError("invalid identity accepted");
        } catch (IOException expected) { }

        byte[] replies = {(byte) 0x82, 3, 0, 0, 0, 2, 'O', 'K', (byte) 0x83, 1};
        DataInputStream relay = new DataInputStream(new ByteArrayInputStream(replies));
        RelayCodec.Event log = RelayCodec.read(relay);
        check(log.tag() == 0x82 && log.kind() == 3 && Arrays.equals(log.payload(), new byte[]{'O', 'K'}), "relay log");
        RelayCodec.Event status = RelayCodec.read(relay);
        check(status.tag() == 0x83 && status.kind() == 1 && status.payload().length == 0, "relay status");
        for (byte[] malformed : new byte[][]{
                {0}, {(byte) 0x81, -1, -1, -1, -1}, {(byte) 0x81, 0, 1, 0, 1},
                {(byte) 0x82, 3, 0, 0, 0, 2, 'O'}
        }) {
            try {
                RelayCodec.read(new ByteArrayInputStream(malformed));
                throw new AssertionError("malformed relay input accepted");
            } catch (IOException expected) { }
        }
    }

    public static void main(String[] args) throws Exception {
        testStreaming();
        testAllowlistAndDenials();
        testMalformedLengths();
        testRelayCodecRegression();
        System.out.println("HSFZ streaming guard and relay codec regression checks passed");
    }
}
