package dev.nbt.workbench;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/** Validates and privately stages an NBTPM bootstrap bundle. Staged programs are never executed here. */
public final class ManagerBundle {
    public static final int MAX_FILE_BYTES = 32 * 1024 * 1024;
    public static final int MAX_TOTAL_BYTES = 64 * 1024 * 1024;
    public static final int MAX_MANIFEST_BYTES = 8 * 1024;
    private static final String MANIFEST = "bootstrap.npm";
    private static final List<String> PAYLOAD = Collections.unmodifiableList(Arrays.asList(
            "nbtpm-inspect", "nbtpm", "nbtpm-boot-guard", "libNpmManager.so",
            "NpmManager.manifest", "NpmManager.xml", "NpmManager_ALL_Texts.zip",
            "NpmManager_ALL_Images.zip"));

    private ManagerBundle() {}

    public record ImportedBundle(String digest, List<File> files, String summary, File directory) {
        public ImportedBundle { files = Collections.unmodifiableList(new ArrayList<>(files)); }
    }

    /**
     * Imports an exact nine-entry bootstrap ZIP into a directory that does not yet exist.
     * The returned files are the eight payloads followed by bootstrap.npm.
     */
    public static ImportedBundle importZip(InputStream input, File destination) throws IOException {
        if (input == null || destination == null) throw new IOException("Missing bundle input or destination");
        Path dir = destination.toPath().toAbsolutePath().normalize();
        if (Files.exists(dir, LinkOption.NOFOLLOW_LINKS)) throw new IOException("Destination already exists");
        Path parent = dir.getParent();
        if (parent == null || !Files.isDirectory(parent)) throw new IOException("Destination parent must exist");
        Files.createDirectory(dir);
        List<Path> created = new ArrayList<>();
        try {
            byte[] manifestBytes = null;
            Set<String> seen = new HashSet<>();
            Map<String, String> hashes = new HashMap<>();
            int total = 0;
            try (ZipInputStream zip = new ZipInputStream(input, StandardCharsets.UTF_8)) {
                ZipEntry entry;
                byte[] buffer = new byte[8192];
                while ((entry = zip.getNextEntry()) != null) {
                    String name = entry.getName();
                    if (entry.isDirectory() || !allowedName(name) || !seen.add(name))
                        throw new IOException("Unexpected, duplicate, or directory ZIP entry");
                    int cap = MANIFEST.equals(name) ? MAX_MANIFEST_BYTES : MAX_FILE_BYTES;
                    Path file = dir.resolve(name);
                    MessageDigest digest = newDigest();
                    byte[] header = new byte[52];
                    int headerBytes = 0;
                    long size = 0;
                    try (OutputStream out = Files.newOutputStream(file, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)) {
                        created.add(file);
                        int count;
                        while ((count = zip.read(buffer)) != -1) {
                            if (Thread.currentThread().isInterrupted()) throw new IOException("Bundle import interrupted");
                            if (size > cap - (long) count || total > MAX_TOTAL_BYTES - count)
                                throw new IOException("Bundle exceeds size limit");
                            out.write(buffer, 0, count);
                            digest.update(buffer, 0, count);
                            if (headerBytes < header.length) {
                                int copy = Math.min(count, header.length - headerBytes);
                                System.arraycopy(buffer, 0, header, headerBytes, copy);
                                headerBytes += copy;
                            }
                            size += count;
                            total += count;
                        }
                    }
                    zip.closeEntry(); // also checks the ZIP CRC
                    hashes.put(name, hex(digest.digest()));
                    if (MANIFEST.equals(name)) {
                        manifestBytes = Files.readAllBytes(file);
                    } else if (name.equals("nbtpm-inspect") || name.equals("nbtpm") ||
                            name.equals("nbtpm-boot-guard")) checkElf(header, headerBytes, 2, name);
                    else if (name.equals("libNpmManager.so")) checkElf(header, headerBytes, 3, name);
                }
            }
            if (seen.size() != 9 || !seen.contains(MANIFEST) || !seen.containsAll(PAYLOAD))
                throw new IOException("Bundle must contain the manifest and exactly eight payload files");
            if (manifestBytes == null) throw new IOException("Missing bootstrap manifest");
            List<ManifestRow> rows = parseManifest(manifestBytes);
            for (ManifestRow row : rows) {
                Path file = dir.resolve(row.name());
                long size = Files.size(file);
                if (size != row.size()) throw new IOException("Payload size mismatch: " + row.name());
                if (!hashes.get(row.name()).equals(row.sha256()))
                    throw new IOException("Payload hash mismatch: " + row.name());
            }
            String digest = sha256(manifestBytes);
            List<File> files = new ArrayList<>();
            for (String name : PAYLOAD) files.add(dir.resolve(name).toFile());
            files.add(dir.resolve(MANIFEST).toFile());
            return new ImportedBundle(digest, files,
                    "NBTPM bootstrap bundle " + digest.substring(0, 12) + " validated locally; nothing sent to HU",
                    dir.toFile());
        } catch (IOException | RuntimeException e) {
            // Remove only the files created directly by this import; never recurse or follow links.
            for (Path file : created) {
                try { Files.deleteIfExists(file); } catch (IOException ignored) { }
            }
            try { Files.deleteIfExists(dir); } catch (IOException ignored) { }
            if (e instanceof IOException io) throw io;
            throw new IOException("Invalid manager bundle", e);
        }
    }

    /** Rechecks the imported local files immediately before use without changing them. */
    static ImportedBundle restore(File directory,String digest)throws IOException{
        List<File> files=new ArrayList<>();for(String name:PAYLOAD)files.add(new File(directory,name));files.add(new File(directory,MANIFEST));
        ImportedBundle result=new ImportedBundle(digest,files,"Restored checked private package",directory);revalidate(result);return result;
    }
    public static void revalidate(ImportedBundle bundle) throws IOException {
        if (bundle == null || bundle.digest() == null || !bundle.digest().matches("[0-9a-f]{64}") ||
                bundle.directory() == null || bundle.files() == null || bundle.files().size() != 9)
            throw new IOException("Invalid imported manager bundle");
        Path dir = bundle.directory().toPath().toAbsolutePath().normalize();
        if (Files.isSymbolicLink(dir) || !Files.isDirectory(dir, LinkOption.NOFOLLOW_LINKS))
            throw new IOException("Imported bundle directory is missing or unsafe");
        List<String> expectedNames = new ArrayList<>(PAYLOAD);
        expectedNames.add(MANIFEST);
        Set<String> actualNames = new HashSet<>();
        try (var entries = Files.newDirectoryStream(dir)) {
            for (Path entry : entries) {
                if (Files.isSymbolicLink(entry) || !actualNames.add(entry.getFileName().toString()))
                    throw new IOException("Imported bundle directory contains an unsafe entry");
            }
        }
        if (actualNames.size() != expectedNames.size() || !actualNames.containsAll(expectedNames))
            throw new IOException("Imported bundle directory contents changed");
        for (int i = 0; i < expectedNames.size(); i++) {
            File file = bundle.files().get(i);
            if (file == null) throw new IOException("Invalid imported bundle file list");
            Path path = file.toPath().toAbsolutePath().normalize();
            if (!path.getParent().equals(dir) || !path.getFileName().toString().equals(expectedNames.get(i)) ||
                    Files.isSymbolicLink(path) || !Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS))
                throw new IOException("Imported bundle file layout changed");
        }

        Path manifestPath = dir.resolve(MANIFEST);
        byte[] manifestBytes;
        try (InputStream in = Files.newInputStream(manifestPath)) {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            byte[] buffer = new byte[1024];
            int count;
            while ((count = in.read(buffer)) != -1) {
                if (Thread.currentThread().isInterrupted()) throw new IOException("Bundle revalidation interrupted");
                if (bytes.size() > MAX_MANIFEST_BYTES - count) throw new IOException("Manifest exceeds size limit");
                bytes.write(buffer, 0, count);
            }
            manifestBytes = bytes.toByteArray();
        }
        if (!sha256(manifestBytes).equals(bundle.digest())) throw new IOException("Imported manifest changed");
        List<ManifestRow> rows = parseManifest(manifestBytes);
        long total = manifestBytes.length;
        byte[] buffer = new byte[8192];
        for (ManifestRow row : rows) {
            Path file = dir.resolve(row.name());
            MessageDigest digest = newDigest();
            long size = 0;
            try (InputStream in = Files.newInputStream(file)) {
                int count;
                while ((count = in.read(buffer)) != -1) {
                    if (Thread.currentThread().isInterrupted()) throw new IOException("Bundle revalidation interrupted");
                    if (size > MAX_FILE_BYTES - (long) count || total > MAX_TOTAL_BYTES - count)
                        throw new IOException("Bundle exceeds size limit");
                    digest.update(buffer, 0, count);
                    size += count;
                    total += count;
                }
            }
            if (size != row.size() || !hex(digest.digest()).equals(row.sha256()))
                throw new IOException("Imported payload changed: " + row.name());
        }
    }

    private record ManifestRow(String name, long size, String sha256) {}

    private static List<ManifestRow> parseManifest(byte[] bytes) throws IOException {
        if (bytes.length == 0 || bytes.length > MAX_MANIFEST_BYTES) throw new IOException("Invalid manifest size");
        for (byte value : bytes) if ((value & 0x80) != 0) throw new IOException("Manifest must be ASCII");
        String text = new String(bytes, StandardCharsets.US_ASCII);
        if (!text.endsWith("\n") || text.contains("\r")) throw new IOException("Manifest must use canonical LF lines");
        String[] lines = text.split("\n", -1);
        if (lines.length != 10 || !lines[0].equals("NBTPM-BOOTSTRAP-1") || !lines[9].isEmpty())
            throw new IOException("Invalid bootstrap manifest format");
        List<ManifestRow> result = new ArrayList<>();
        for (int i = 0; i < PAYLOAD.size(); i++) {
            String[] fields = lines[i + 1].split(" ", -1);
            if (fields.length != 4 || !fields[0].equals("file") || !fields[1].equals(PAYLOAD.get(i)) ||
                    !fields[2].matches("0|[1-9][0-9]*") || !fields[3].matches("[0-9a-f]{64}"))
                throw new IOException("Invalid bootstrap manifest row");
            try {
                long size = Long.parseLong(fields[2]);
                if (size < 1 || size > MAX_FILE_BYTES) throw new IOException("Invalid payload size");
                result.add(new ManifestRow(fields[1], size, fields[3]));
            } catch (NumberFormatException e) { throw new IOException("Invalid payload size", e); }
        }
        return result;
    }

    private static boolean allowedName(String name) {
        return MANIFEST.equals(name) || PAYLOAD.contains(name);
    }

    private static void checkElf(byte[] data, int length, int expectedType, String name) throws IOException {
        if (length < 52 || data[0] != 0x7f || data[1] != 'E' || data[2] != 'L' || data[3] != 'F' ||
                data[4] != 1 || data[5] != 1 || data[6] != 1 || data[18] != 40 || data[19] != 0 ||
                (data[16] & 0xff) != expectedType || data[17] != 0)
            throw new IOException("Expected ARM32 little-endian ELF type " + expectedType + ": " + name);
    }

    private static String sha256(byte[] data) throws IOException {
        return hex(newDigest().digest(data));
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
