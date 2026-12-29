package io.framework.core.plugin;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.MessageDigest;
import java.security.PublicKey;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;

/** 文件系统一等插件 release 注册表：不可变发布 + index + current 指针（ADR-0091）。 */
public final class PluginReleaseRegistry {
    public static final String INDEX_FILE = "index.json";
    public static final String CURRENT_FILE = "current";
    public static final String RELEASES_DIR = "releases";
    public static final String PUBLISH_LOCK_FILE = ".publish.lock";
    public static final String STAGING_SUFFIX = ".staging";
    public static final String PREVIOUS_SUFFIX = ".previous";
    public static final int INDEX_SCHEMA_VERSION = 1;

    private static final DateTimeFormatter RELEASE_ID_CLOCK =
            DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'").withZone(ZoneOffset.UTC);

    private PluginReleaseRegistry() {}

    public record IndexDocument(int schemaVersion, String current, List<ReleaseEntry> releases) {
        public IndexDocument {
            if (schemaVersion != INDEX_SCHEMA_VERSION)
                throw new IllegalArgumentException(
                        "Unsupported registry index schemaVersion: " + schemaVersion);
            releases = List.copyOf(Objects.requireNonNull(releases, "releases"));
        }
    }

    public record ReleaseEntry(
            String releaseId,
            String frameworkApiVersion,
            String manifestSha256,
            int pluginCount,
            String publishedAt,
            boolean signed) {
        public ReleaseEntry {
            Objects.requireNonNull(releaseId, "releaseId");
            Objects.requireNonNull(frameworkApiVersion, "frameworkApiVersion");
            Objects.requireNonNull(manifestSha256, "manifestSha256");
            Objects.requireNonNull(publishedAt, "publishedAt");
            if (releaseId.isBlank() || frameworkApiVersion.isBlank() || manifestSha256.isBlank())
                throw new IllegalArgumentException("registry release fields must be non-blank");
            if (pluginCount < 0) throw new IllegalArgumentException("pluginCount must be >= 0");
        }
    }

    public record PublishResult(
            String releaseId, Path releasePath, ReleaseEntry entry, boolean currentUpdated) {}

    public static String newReleaseId() {
        return RELEASE_ID_CLOCK.format(OffsetDateTime.now(ZoneOffset.UTC));
    }

    public static String requireReleaseId(String releaseId) {
        if (releaseId == null || releaseId.isBlank() || releaseId.length() > 64)
            throw new IllegalArgumentException("releaseId is required (max 64)");
        String id = releaseId.trim();
        if (!id.matches("^[A-Za-z0-9][A-Za-z0-9._-]{0,63}$"))
            throw new IllegalArgumentException("releaseId format is invalid");
        return id;
    }

    public static Path releasesDir(Path registryRoot) {
        return Objects.requireNonNull(registryRoot, "registryRoot").resolve(RELEASES_DIR);
    }

    public static Path releasePath(Path registryRoot, String releaseId) {
        return releasesDir(registryRoot).resolve(requireReleaseId(releaseId));
    }

    public static Path indexPath(Path registryRoot) {
        return Objects.requireNonNull(registryRoot, "registryRoot").resolve(INDEX_FILE);
    }

    public static Path currentPath(Path registryRoot) {
        return Objects.requireNonNull(registryRoot, "registryRoot").resolve(CURRENT_FILE);
    }

    public static IndexDocument readIndex(Path registryRoot, ObjectMapper mapper)
            throws IOException {
        Path file = indexPath(registryRoot);
        if (!Files.isRegularFile(file))
            return new IndexDocument(INDEX_SCHEMA_VERSION, null, List.of());
        return mapper.readValue(file.toFile(), IndexDocument.class);
    }

    public static PublishResult publish(
            Path sourceReleaseRoot,
            Path registryRoot,
            String releaseId,
            String frameworkApiVersion,
            List<PublicKey> trustedPublicKeys,
            boolean requireSignature,
            boolean setCurrent,
            ObjectMapper mapper)
            throws IOException {
        Objects.requireNonNull(sourceReleaseRoot, "sourceReleaseRoot");
        Objects.requireNonNull(registryRoot, "registryRoot");
        Objects.requireNonNull(frameworkApiVersion, "frameworkApiVersion");
        Objects.requireNonNull(mapper, "mapper");
        Path root = registryRoot.toAbsolutePath().normalize();
        Files.createDirectories(root);
        try (FileChannel channel =
                        FileChannel.open(
                                root.resolve(PUBLISH_LOCK_FILE),
                                StandardOpenOption.CREATE,
                                StandardOpenOption.WRITE);
                FileLock lock = channel.tryLock()) {
            if (lock == null)
                throw new PluginScanException(
                        "Another registry publish is in progress under " + root);
            return publishLocked(
                    sourceReleaseRoot,
                    root,
                    releaseId,
                    frameworkApiVersion,
                    trustedPublicKeys,
                    requireSignature,
                    setCurrent,
                    mapper);
        }
    }

    private static PublishResult publishLocked(
            Path sourceReleaseRoot,
            Path registryRoot,
            String releaseId,
            String frameworkApiVersion,
            List<PublicKey> trustedPublicKeys,
            boolean requireSignature,
            boolean setCurrent,
            ObjectMapper mapper)
            throws IOException {
        String id = requireReleaseId(releaseId);
        Path source = sourceReleaseRoot.toAbsolutePath().normalize();
        if (Files.isSymbolicLink(source) || !Files.isDirectory(source))
            throw new IllegalArgumentException(
                    "source release-root must be a directory: " + source);

        PluginScanResult scanned = new PluginScanner(mapper).scan(source, frameworkApiVersion);
        PluginReleaseManifest.verifyIfPresent(
                source, frameworkApiVersion, scanned.plugins(), mapper);
        if (!Files.isRegularFile(PluginReleaseManifest.pathIn(source)))
            throw new PluginScanException(
                    PluginReleaseManifest.FILE_NAME + " is required before registry publish");
        PluginReleaseManifestSignature.verifyIfPresent(
                source,
                trustedPublicKeys == null ? List.of() : trustedPublicKeys,
                requireSignature);
        boolean signed = Files.isRegularFile(PluginReleaseManifestSignature.pathIn(source));

        Path dest = releasePath(registryRoot, id);
        if (Files.exists(dest)) throw new PluginScanException("releaseId already published: " + id);

        Path staging = dest.resolveSibling(id + STAGING_SUFFIX);
        if (Files.exists(staging)) deleteRecursively(staging);
        Files.createDirectories(releasesDir(registryRoot));
        try {
            copyDirectory(source, staging);
            try {
                Files.move(staging, dest, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException ex) {
                Files.move(staging, dest);
            }
        } catch (IOException | RuntimeException exception) {
            deleteRecursivelyQuietly(staging);
            throw exception;
        }

        String manifestSha = sha256Hex(PluginReleaseManifest.pathIn(dest));
        ReleaseEntry entry =
                new ReleaseEntry(
                        id,
                        frameworkApiVersion,
                        manifestSha,
                        scanned.plugins().size(),
                        OffsetDateTime.now(ZoneOffset.UTC).toString(),
                        signed);

        IndexDocument previous = readIndex(registryRoot, mapper);
        for (ReleaseEntry existing : previous.releases()) {
            if (id.equals(existing.releaseId()))
                throw new PluginScanException("releaseId already in index: " + id);
        }
        List<ReleaseEntry> nextReleases = new ArrayList<>(previous.releases());
        nextReleases.add(entry);
        String current = setCurrent ? id : previous.current();
        writeIndex(
                registryRoot,
                new IndexDocument(INDEX_SCHEMA_VERSION, current, nextReleases),
                mapper);
        boolean currentUpdated = false;
        if (setCurrent) {
            writeCurrent(registryRoot, id);
            currentUpdated = true;
        }
        return new PublishResult(id, dest, entry, currentUpdated);
    }

    public static String resolveCurrent(Path registryRoot) throws IOException {
        Path file = currentPath(registryRoot);
        if (!Files.isRegularFile(file))
            throw new PluginScanException("Missing " + CURRENT_FILE + " under " + registryRoot);
        String id = Files.readString(file, StandardCharsets.UTF_8).trim();
        return requireReleaseId(id);
    }

    /**
     * 将注册表中的 release 原子切换到目标 release-root： 先写入 sibling staging，再把旧目录挪到 {@code .previous}，最后把
     * staging rename 为 target。 失败时尽量恢复原活动目录并清理未激活 staging。
     */
    public static void syncToReleaseRoot(
            Path registryRoot, Path targetReleaseRoot, String releaseIdOrNullForCurrent)
            throws IOException {
        String id =
                releaseIdOrNullForCurrent == null || releaseIdOrNullForCurrent.isBlank()
                        ? resolveCurrent(registryRoot)
                        : requireReleaseId(releaseIdOrNullForCurrent);
        Path source = releasePath(registryRoot, id);
        if (!Files.isDirectory(source))
            throw new PluginScanException("Published release not found: " + id);
        Path target =
                Objects.requireNonNull(targetReleaseRoot, "targetReleaseRoot")
                        .toAbsolutePath()
                        .normalize();
        Path targetFileName = target.getFileName();
        if (targetFileName == null)
            throw new IllegalArgumentException("targetReleaseRoot must not be a filesystem root");
        Path parent = target.getParent();
        if (parent == null) parent = target;
        Files.createDirectories(parent);
        Path staging = target.resolveSibling(targetFileName + STAGING_SUFFIX);
        Path previous = target.resolveSibling(targetFileName + PREVIOUS_SUFFIX);
        deleteRecursivelyQuietly(staging);
        deleteRecursivelyQuietly(previous);
        try {
            copyDirectory(source, staging);
            if (!Files.isRegularFile(PluginReleaseManifest.pathIn(staging)))
                throw new PluginScanException(
                        PluginReleaseManifest.FILE_NAME + " missing in staged sync for " + id);
            if (Files.exists(target)) moveReplace(target, previous);
            try {
                moveReplace(staging, target);
            } catch (IOException | RuntimeException switchFailure) {
                if (Files.exists(previous) && !Files.exists(target)) {
                    try {
                        moveReplace(previous, target);
                    } catch (IOException restoreFailure) {
                        switchFailure.addSuppressed(restoreFailure);
                    }
                }
                throw switchFailure;
            }
            deleteRecursivelyQuietly(previous);
        } catch (IOException | RuntimeException exception) {
            deleteRecursivelyQuietly(staging);
            throw exception;
        }
    }

    static void moveReplace(Path source, Path target) throws IOException {
        try {
            Files.move(source, target, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException ex) {
            Files.move(source, target);
        }
    }

    static void deleteRecursivelyQuietly(Path root) {
        try {
            deleteRecursively(root);
        } catch (IOException ignored) {
            // best-effort cleanup of leftover staging/previous
        }
    }

    static void writeIndex(Path registryRoot, IndexDocument document, ObjectMapper mapper)
            throws IOException {
        Path root = registryRoot.toAbsolutePath().normalize();
        Files.createDirectories(root);
        Path target = indexPath(root);
        Path temp = root.resolve(INDEX_FILE + ".tmp");
        mapper.writerWithDefaultPrettyPrinter().writeValue(temp.toFile(), document);
        try {
            Files.move(
                    temp,
                    target,
                    StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException ex) {
            Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    static void writeCurrent(Path registryRoot, String releaseId) throws IOException {
        Path root = registryRoot.toAbsolutePath().normalize();
        Files.createDirectories(root);
        Path target = currentPath(root);
        Path temp = root.resolve(CURRENT_FILE + ".tmp");
        Files.writeString(temp, requireReleaseId(releaseId) + "\n", StandardCharsets.UTF_8);
        try {
            Files.move(
                    temp,
                    target,
                    StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException ex) {
            Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    static String sha256Hex(Path file) throws IOException {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            try (InputStream in = Files.newInputStream(file)) {
                byte[] buffer = new byte[8192];
                int read;
                while ((read = in.read(buffer)) >= 0) digest.update(buffer, 0, read);
            }
            return HexFormat.of().withLowerCase().formatHex(digest.digest());
        } catch (java.security.NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }

    static void copyDirectory(Path source, Path target) throws IOException {
        Files.walkFileTree(
                source,
                new SimpleFileVisitor<>() {
                    @Override
                    public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs)
                            throws IOException {
                        Path relative = source.relativize(dir);
                        Path dest =
                                relative.toString().isEmpty() ? target : target.resolve(relative);
                        Files.createDirectories(dest);
                        return FileVisitResult.CONTINUE;
                    }

                    @Override
                    public FileVisitResult visitFile(Path file, BasicFileAttributes attrs)
                            throws IOException {
                        if (attrs.isSymbolicLink())
                            throw new PluginScanException(
                                    "Plugin release must not contain symbolic links: "
                                            + source.relativize(file));
                        Path dest = target.resolve(source.relativize(file));
                        Path destParent = dest.getParent();
                        if (destParent == null)
                            throw new IOException("Copied plugin path has no parent: " + dest);
                        Files.createDirectories(destParent);
                        try (InputStream in = Files.newInputStream(file);
                                OutputStream out = Files.newOutputStream(dest)) {
                            in.transferTo(out);
                        }
                        return FileVisitResult.CONTINUE;
                    }
                });
    }

    static void deleteRecursively(Path root) throws IOException {
        if (!Files.exists(root)) return;
        Files.walkFileTree(
                root,
                new SimpleFileVisitor<>() {
                    @Override
                    public FileVisitResult visitFile(Path file, BasicFileAttributes attrs)
                            throws IOException {
                        Files.deleteIfExists(file);
                        return FileVisitResult.CONTINUE;
                    }

                    @Override
                    public FileVisitResult postVisitDirectory(Path dir, IOException exc)
                            throws IOException {
                        Files.deleteIfExists(dir);
                        return FileVisitResult.CONTINUE;
                    }
                });
    }
}
