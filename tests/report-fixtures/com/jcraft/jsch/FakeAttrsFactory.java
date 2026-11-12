package com.jcraft.jsch;

/** Creates real JSch SftpATTRS values using its package-private decoder. */
public final class FakeAttrsFactory {
    private FakeAttrsFactory() { }

    public static SftpATTRS create(long size, int uid, int gid, int permissions, int mtime) {
        Buffer buffer = new Buffer(64);
        buffer.putInt(SftpATTRS.SSH_FILEXFER_ATTR_SIZE
                | SftpATTRS.SSH_FILEXFER_ATTR_UIDGID
                | SftpATTRS.SSH_FILEXFER_ATTR_PERMISSIONS
                | SftpATTRS.SSH_FILEXFER_ATTR_ACMODTIME);
        buffer.putLong(size);
        buffer.putInt(uid);
        buffer.putInt(gid);
        buffer.putInt(permissions);
        buffer.putInt(1);
        buffer.putInt(mtime);
        buffer.setOffSet(0);
        return SftpATTRS.getATTR(buffer);
    }
}
