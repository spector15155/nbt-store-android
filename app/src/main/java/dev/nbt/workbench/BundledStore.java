package dev.nbt.workbench;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.List;

/** Loads the store manager shipped inside this APK. This class has no network dependency. */
public final class BundledStore {
    private static final long MAX_ARCHIVE_BYTES = 65L * 1024 * 1024;
    private static final String[] PAYLOAD = {
            "nbtpm-inspect", "nbtpm", "nbtpm-boot-guard", "libNpmManager.so",
            "NpmManager.manifest", "NpmManager.xml", "NpmManager_ALL_Texts.zip",
            "NpmManager_ALL_Images.zip", "bootstrap.npm"
    };

    private BundledStore() {}

    public record Loaded(ManagerBundle.ImportedBundle bundle, String version, String digest) {}

    /** Verifies the APK-pinned archive, then imports or revalidates its private cached copy. */
    public static Loaded load(InputStream archive, InputStream metadata, File cacheDirectory) throws IOException {
        if (archive == null || metadata == null || cacheDirectory == null)
            throw new IOException("Missing bundled store input or cache directory");
        Path cache = cacheDirectory.toPath().toAbsolutePath().normalize();
        if (Files.isSymbolicLink(cache) || !Files.isDirectory(cache, LinkOption.NOFOLLOW_LINKS))
            throw new IOException("Store cache directory must already exist and be private");

        Metadata pinned = readMetadata(metadata);
        Path archiveCopy = Files.createTempFile(cache, ".store-", ".zip");
        Path destination = cache.resolve("bundled-store-" + pinned.manifestDigest);
        ManagerBundle.ImportedBundle imported = null;
        boolean createdDestination = false;
        try {
            MessageDigest digest = newDigest();
            long size = 0;
            byte[] buffer = new byte[8192];
            try (InputStream in = archive; OutputStream out = Files.newOutputStream(archiveCopy)) {
                int count;
                while ((count = in.read(buffer)) != -1) {
                    if (Thread.currentThread().isInterrupted()) throw new IOException("Store import interrupted");
                    if (size > MAX_ARCHIVE_BYTES - count) throw new IOException("Store archive exceeds size limit");
                    out.write(buffer, 0, count);
                    digest.update(buffer, 0, count);
                    size += count;
                }
            }
            if (size == 0 || !hex(digest.digest()).equals(pinned.archiveDigest))
                throw new IOException("Bundled store archive digest mismatch");

            if (Files.exists(destination, LinkOption.NOFOLLOW_LINKS)) {
                imported = importedBundle(destination.toFile(), pinned.manifestDigest);
                ManagerBundle.revalidate(imported);
            } else {
                try (InputStream in = Files.newInputStream(archiveCopy)) {
                    imported = ManagerBundle.importZip(in, destination.toFile());
                }
                createdDestination = true;
            }
            if (!pinned.manifestDigest.equals(imported.digest()))
                throw new IOException("Bundled store manifest digest mismatch");
            return new Loaded(imported, pinned.version, pinned.archiveDigest);
        } catch (IOException | RuntimeException e) {
            if (createdDestination && imported != null) removeOwnedImport(imported);
            if (e instanceof IOException io) throw io;
            throw new IOException("Invalid bundled store", e);
        } finally {
            try { Files.deleteIfExists(archiveCopy); } catch (IOException ignored) { }
        }
    }

    private record Metadata(String version, String archiveDigest, String manifestDigest) {}

    private static Metadata readMetadata(InputStream input) throws IOException {
        byte[] data;
        try (InputStream in = input) {
            byte[] buffer = new byte[1024];
            int used = 0;
            int count;
            while ((count = in.read(buffer, used, buffer.length - used)) != -1) {
                used += count;
                if (used == buffer.length) {
                    if (in.read() != -1) throw new IOException("Store metadata exceeds size limit");
                    break;
                }
            }
            data = new byte[used];
            System.arraycopy(buffer, 0, data, 0, used);
        }
        String text = new String(data, StandardCharsets.US_ASCII);
        if (!text.matches("version=[A-Za-z0-9][A-Za-z0-9._+-]{0,63}\\narchive\\.sha256=[0-9a-f]{64}\\nmanifest\\.sha256=[0-9a-f]{64}\\n"))
            throw new IOException("Invalid store metadata format");
        String[] lines = text.split("\\n");
        String version = lines[0].substring("version=".length());
        String archiveDigest = lines[1].substring("archive.sha256=".length());
        String manifestDigest = lines[2].substring("manifest.sha256=".length());
        return new Metadata(version, archiveDigest, manifestDigest);
    }

    private static ManagerBundle.ImportedBundle importedBundle(File directory, String digest) {
        List<File> files = new ArrayList<>();
        for (String name : PAYLOAD) files.add(new File(directory, name));
        return new ManagerBundle.ImportedBundle(digest, files,
                "Bundled store " + digest.substring(0, 12) + " validated locally; nothing sent to HU", directory);
    }

    private static void removeOwnedImport(ManagerBundle.ImportedBundle bundle) {
        for (File file : bundle.files()) {
            try { Files.deleteIfExists(file.toPath()); } catch (IOException ignored) { }
        }
        try { Files.deleteIfExists(bundle.directory().toPath()); } catch (IOException ignored) { }
    }

    private static MessageDigest newDigest() throws IOException {
        try { return MessageDigest.getInstance("SHA-256"); }
        catch (NoSuchAlgorithmException e) { throw new IOException("SHA-256 unavailable", e); }
    }

    private static String hex(byte[] bytes) {
        char[] chars = new char[bytes.length * 2];
        final char[] alphabet = "0123456789abcdef".toCharArray();
        for (int i = 0; i < bytes.length; i++) {
            chars[i * 2] = alphabet[(bytes[i] >>> 4) & 15];
            chars[i * 2 + 1] = alphabet[bytes[i] & 15];
        }
        return new String(chars);
    }
}
