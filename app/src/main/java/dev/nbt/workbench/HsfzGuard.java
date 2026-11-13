package dev.nbt.workbench;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Streaming HSFZ framer. Complete frames are forwarded as the reference installer does.
 * The only refused payload is the destructive routine sequence 31 01 FD EE 38.
 */
public final class HsfzGuard {
    /** Maximum HSFZ request payload length; the u32 length excludes the control word. */
    public static final int MAX_FRAME = 65536;
    private static final int HEADER_SIZE = 6; // u32 payload length + u16 control word
    private final byte[] pending = new byte[HEADER_SIZE + MAX_FRAME];
    private int pendingSize;
    private int expectedSize = -1;
    private boolean failed;

    /**
     * Feed an arbitrary fragment of the byte stream. Complete valid HSFZ frames
     * are returned in order; incomplete frames remain buffered.
     *
     * @throws IOException when framing or request contents are not allowlisted;
     *                     buffered bytes are cleared on rejection
     */
    public List<byte[]> accept(byte[] chunk) throws IOException {
        if (failed) throw new IOException("HSFZ stream was rejected");
        if (chunk == null) reject("Null HSFZ input");
        List<byte[]> frames = new ArrayList<>();
        for (byte value : chunk) {
            pending[pendingSize++] = value;
            if (pendingSize == 4) {
                long bodyLength = ((long) (pending[0] & 0xff) << 24)
                        | ((long) (pending[1] & 0xff) << 16)
                        | ((long) (pending[2] & 0xff) << 8)
                        | (long) (pending[3] & 0xff);
                if (bodyLength < 3 || bodyLength > MAX_FRAME) {
                    reject("Invalid HSFZ frame length");
                }
                expectedSize = HEADER_SIZE + (int) bodyLength;
            }
            if (expectedSize != -1 && pendingSize == expectedSize) {
                byte[] frame = Arrays.copyOf(pending, pendingSize);
                validate(frame);
                frames.add(frame);
                pendingSize = 0;
                expectedSize = -1;
            }
        }
        return frames;
    }

    /** Returns whether an incomplete header or frame is buffered. */
    public boolean hasPending() {
        return pendingSize != 0;
    }

    private static final byte[] BLOCKED = {0x31, 0x01, (byte) 0xfd, (byte) 0xee, 0x38};

    private void validate(byte[] frame) throws IOException {
        if (frame.length < HEADER_SIZE + 3) reject("HSFZ request is too short");
        for (int i = 0; i <= frame.length - BLOCKED.length; i++) {
            boolean match = true;
            for (int j = 0; j < BLOCKED.length; j++) if (frame[i + j] != BLOCKED[j]) { match = false; break; }
            if (match) reject("Refused: destructive routine 31 01 FD EE 38");
        }
    }

    private void reject(String message) throws IOException {
        pendingSize = 0;
        expectedSize = -1;
        failed = true;
        throw new IOException(message);
    }
}
