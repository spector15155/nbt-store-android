package dev.nbt.workbench;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Bounded streaming validator for HSFZ diagnostic requests received over a relay.
 * It only returns complete, explicitly allowlisted frames. This allowlist is a
 * conservative protocol filter, not proof that an allowed request is safe or
 * compatible with a particular head unit.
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

    private void validate(byte[] frame) throws IOException {
        // HSFZ control word 0x0001 is the supported diagnostic request type.
        if ((frame[4] & 0xff) != 0 || (frame[5] & 0xff) != 1) {
            reject("Unsupported HSFZ control word");
        }
        // HSFZ request data starts with source and target addresses.
        int dataLength = frame.length - HEADER_SIZE;
        if (dataLength < 3) reject("HSFZ request is too short");
        int source = frame[6] & 0xff;
        int target = frame[7] & 0xff;
        if (source != 0xf4) reject("Unsupported HSFZ source address");
        if (target == 0xff) reject("Broadcast HSFZ targets are not allowed");

        int service = frame[8] & 0xff;
        int serviceDataLength = dataLength - 2;
        int serviceOffset = 8;
        switch (service) {
            case 0x10: // DiagnosticSessionControl: default or extended session only.
                if (serviceDataLength != 2
                        || ((frame[serviceOffset + 1] & 0xff) != 0x01
                        && (frame[serviceOffset + 1] & 0xff) != 0x03)) {
                    reject("Unsupported diagnostic session request");
                }
                break;
            case 0x22: // ReadDataByIdentifier: at least one complete DID.
                if (serviceDataLength < 3 || ((serviceDataLength - 1) % 2) != 0) {
                    reject("Incomplete read-DID request");
                }
                break;
            case 0x27: // SecurityAccess: subfunction required.
                if (serviceDataLength < 2) reject("Incomplete security-access request");
                break;
            case 0x3e: // TesterPresent, with or without suppressed response.
                if (serviceDataLength != 2
                        || ((frame[serviceOffset + 1] & 0xff) != 0x00
                        && (frame[serviceOffset + 1] & 0xff) != 0x80)) {
                    reject("Unsupported tester-present request");
                }
                break;
            case 0x31: // Only the two routines observed in documented captures.
                if (serviceDataLength != 4 || frame[serviceOffset + 1] != 0x01) {
                    reject("Unsupported routine-control request");
                }
                int routine = ((frame[serviceOffset + 2] & 0xff) << 8)
                        | (frame[serviceOffset + 3] & 0xff);
                if (routine != 0x100e && routine != 0xfdac) {
                    reject(String.format(java.util.Locale.ROOT,"Routine 0x%04X is not allowlisted",routine));
                }
                break;
            default:
                // Includes reset, download, upload, write, and unknown services.
                reject(String.format(java.util.Locale.ROOT,"Unsupported UDS service 0x%02X",service));
        }
    }

    private void reject(String message) throws IOException {
        pendingSize = 0;
        expectedSize = -1;
        failed = true;
        throw new IOException(message);
    }
}
