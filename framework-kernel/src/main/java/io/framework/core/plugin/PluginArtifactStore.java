package io.framework.core.plugin;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.PosixFilePermission;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.EnumSet;
import java.util.HexFormat;

/**
 * Immutable, content-addressed storage for verified plugin JARs.
 *
 * <p>Artifacts are never overwritten or deleted by this class. Lifecycle-aware garbage collection
 * must first prove that no durable installation references the artifact.
 */
public final class PluginArtifactStore {
    private static final long MAX_ARTIFACT_BYTES = 256L * 1024 * 1024;
    private static final Object JVM_STORE_LOCK = new Object();
    private final Path root;

    public PluginArtifactStore(Path root) {
        if (root == null) throw new IllegalArgumentException("Artifact store root is required");
        this.root = root.toAbsolutePath().normalize();
    }

    public StoredArtifact put(Path source, String expectedSha256) {
        synchronized (JVM_STORE_LOCK) {
            return putLocked(source, expectedSha256);
        }
    }

    private StoredArtifact putLocked(Path source, String expectedSha256) {
        validateDigest(expectedSha256);
        if (source == null
                || Files.isSymbolicLink(source)
                || !Files.isRegularFile(source, LinkOption.NOFOLLOW_LINKS)) {
            throw new PluginLoadException(
                    "Plugin artifact source must be a regular non-symbolic file");
        }
        try {
            long size = Files.size(source);
            if (size <= 0 || size > MAX_ARTIFACT_BYTES)
                throw new PluginLoadException(
                        "Plugin artifact size is outside the permitted range");
            String actual = sha256(source);
            if (!MessageDigest.isEqual(
                    expectedSha256.getBytes(java.nio.charset.StandardCharsets.US_ASCII),
                    actual.getBytes(java.nio.charset.StandardCharsets.US_ASCII))) {
                throw new PluginLoadException(
                        "Plugin artifact checksum does not match expected SHA-256");
            }

            Files.createDirectories(root);
            if (Files.isSymbolicLink(root) || !Files.isDirectory(root, LinkOption.NOFOLLOW_LINKS))
                throw new PluginLoadException("Artifact store root must be a regular directory");
            restrictDirectory(root);

            String key = expectedSha256 + ".jar";
            Path target = root.resolve(key);
            Path lockPath = root.resolve(expectedSha256 + ".lock");
            if (Files.isSymbolicLink(lockPath))
                throw new PluginLoadException("Artifact store lock must not be a symbolic link");
            try (FileChannel channel =
                            FileChannel.open(
                                    lockPath,
                                    StandardOpenOption.CREATE,
                                    StandardOpenOption.WRITE,
                                    LinkOption.NOFOLLOW_LINKS);
                    FileLock ignored = channel.lock()) {
                if (Files.exists(target, LinkOption.NOFOLLOW_LINKS)) {
                    verifyStoredFile(target, expectedSha256);
                    return new StoredArtifact(key, target, size, expectedSha256);
                }

                Path temporary = Files.createTempFile(root, expectedSha256 + "-", ".tmp");
                try {
                    Files.copy(source, temporary, StandardCopyOption.REPLACE_EXISTING);
                    if (Files.size(temporary) != size || !sha256(temporary).equals(expectedSha256))
                        throw new PluginLoadException("Plugin artifact changed while being stored");
                    moveWithoutReplacement(temporary, target);
                    restrictArtifact(target);
                    verifyStoredFile(target, expectedSha256);
                    return new StoredArtifact(key, target, size, expectedSha256);
                } finally {
                    Files.deleteIfExists(temporary);
                }
            }
        } catch (PluginLoadException e) {
            throw e;
        } catch (IOException e) {
            throw new PluginLoadException("Cannot store immutable plugin artifact", e);
        }
    }

    public StoredArtifact verify(String artifactKey) {
        if (artifactKey == null || !artifactKey.matches("[0-9a-f]{64}\\.jar"))
            throw new PluginLoadException("Invalid content-addressed artifact key");
        String digest = artifactKey.substring(0, 64);
        Path artifact = root.resolve(artifactKey);
        try {
            if (Files.isSymbolicLink(root) || !Files.isDirectory(root, LinkOption.NOFOLLOW_LINKS))
                throw new PluginLoadException("Artifact store root must be a regular directory");
            verifyStoredFile(artifact, digest);
            return new StoredArtifact(artifactKey, artifact, Files.size(artifact), digest);
        } catch (IOException e) {
            throw new PluginLoadException("Cannot verify stored plugin artifact", e);
        }
    }

    private void verifyStoredFile(Path path, String expectedDigest) throws IOException {
        if (Files.isSymbolicLink(path) || !Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS))
            throw new PluginLoadException(
                    "Stored plugin artifact is missing or not a regular file");
        long size = Files.size(path);
        if (size <= 0 || size > MAX_ARTIFACT_BYTES)
            throw new PluginLoadException("Stored plugin artifact size is invalid");
        if (!sha256(path).equals(expectedDigest))
            throw new PluginLoadException("Content-addressed plugin artifact is corrupted");
    }

    private void moveWithoutReplacement(Path source, Path target) throws IOException {
        try {
            Files.move(source, target, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(source, target);
        }
    }

    private void restrictDirectory(Path directory) throws IOException {
        try {
            Files.setPosixFilePermissions(
                    directory,
                    EnumSet.of(
                            PosixFilePermission.OWNER_READ,
                            PosixFilePermission.OWNER_WRITE,
                            PosixFilePermission.OWNER_EXECUTE));
        } catch (UnsupportedOperationException e) {
            if (!directory.toFile().setReadable(false, false)
                    || !directory.toFile().setReadable(true, true)
                    || !directory.toFile().setWritable(false, false)
                    || !directory.toFile().setWritable(true, true)
                    || !directory.toFile().setExecutable(false, false)
                    || !directory.toFile().setExecutable(true, true))
                throw new IOException("Cannot restrict artifact store directory permissions");
        }
    }

    private void restrictArtifact(Path artifact) throws IOException {
        try {
            Files.setPosixFilePermissions(artifact, EnumSet.of(PosixFilePermission.OWNER_READ));
        } catch (UnsupportedOperationException e) {
            if (!artifact.toFile().setReadable(false, false)
                    || !artifact.toFile().setReadable(true, true)
                    || !artifact.toFile().setWritable(false, false)
                    || !artifact.toFile().setExecutable(false, false))
                throw new IOException("Cannot make stored plugin artifact read-only");
        }
    }

    private String sha256(Path path) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            try (var input = Files.newInputStream(path)) {
                byte[] buffer = new byte[8192];
                int count;
                while ((count = input.read(buffer)) != -1) digest.update(buffer, 0, count);
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (IOException | NoSuchAlgorithmException e) {
            throw new PluginLoadException("Cannot calculate plugin artifact SHA-256", e);
        }
    }

    private void validateDigest(String digest) {
        if (digest == null || !digest.matches("[0-9a-f]{64}"))
            throw new IllegalArgumentException("Expected lowercase SHA-256 is required");
    }

    public record StoredArtifact(String key, Path path, long size, String sha256) {}
}
