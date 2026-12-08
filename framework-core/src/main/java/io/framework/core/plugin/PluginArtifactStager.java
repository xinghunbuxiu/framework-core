package io.framework.core.plugin;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.PosixFilePermission;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.EnumSet;
import java.util.HexFormat;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;

/** Copies plugin packages into a private staging directory. */
public final class PluginArtifactStager {
    private static final long MAX_ARTIFACT_BYTES = 256L * 1024 * 1024;
    private final Path stagingRoot;

    public PluginArtifactStager(Path stagingRoot) {
        if (stagingRoot == null) throw new IllegalArgumentException("Staging root is required");
        this.stagingRoot = stagingRoot.toAbsolutePath().normalize();
    }

    public StagedPluginSet stage(Path sourceDirectory) {
        if (sourceDirectory == null || !Files.isDirectory(sourceDirectory, LinkOption.NOFOLLOW_LINKS)
            || Files.isSymbolicLink(sourceDirectory)) {
            throw new PluginScanException("Plugin source must be a regular directory");
        }
        Path stagedDirectory = null;
        try {
            Files.createDirectories(stagingRoot);
            stagedDirectory = Files.createDirectory(stagingRoot.resolve(UUID.randomUUID().toString()));
            restrictDirectory(stagedDirectory);
            try (Stream<Path> files = Files.list(sourceDirectory)) {
                for (Path source : files.filter(path -> path.getFileName().toString().endsWith(".jar")).toList()) {
                    stageArtifact(source, stagedDirectory);
                }
            }
            return new StagedPluginSet(stagedDirectory);
        } catch (PluginScanException e) {
            cleanup(stagedDirectory, e);
            throw e;
        } catch (IOException | RuntimeException e) {
            PluginScanException failure = new PluginScanException("Cannot stage plugin artifacts", e);
            cleanup(stagedDirectory, failure);
            throw failure;
        }
    }

    private void stageArtifact(Path source, Path destinationDirectory) throws IOException {
        if (Files.isSymbolicLink(source) || !Files.isRegularFile(source, LinkOption.NOFOLLOW_LINKS))
            throw new PluginScanException("Plugin artifact must be a regular non-symbolic file: " + source.getFileName());
        long size = Files.size(source);
        if (size <= 0 || size > MAX_ARTIFACT_BYTES)
            throw new PluginScanException("Plugin artifact size is outside the permitted range: " + source.getFileName());
        Path sidecar = source.resolveSibling(source.getFileName() + ".sha256");
        if (Files.isSymbolicLink(sidecar) || !Files.isRegularFile(sidecar, LinkOption.NOFOLLOW_LINKS))
            throw new PluginScanException("Missing regular SHA-256 sidecar for " + source.getFileName());

        Path staged = destinationDirectory.resolve(source.getFileName().toString());
        Files.copy(source, staged, StandardCopyOption.COPY_ATTRIBUTES);
        String actual = sha256(staged);
        String expected = Files.readString(sidecar).trim().toLowerCase();
        if (!expected.matches("[0-9a-f]{64}") || !MessageDigest.isEqual(
            expected.getBytes(java.nio.charset.StandardCharsets.US_ASCII),
            actual.getBytes(java.nio.charset.StandardCharsets.US_ASCII)))
            throw new PluginScanException("Source artifact checksum does not match staged bytes: " + source.getFileName());

        Files.writeString(destinationDirectory.resolve(source.getFileName() + ".sha256"), actual);
        staged.toFile().setReadable(true, true);
        staged.toFile().setWritable(false, false);
        staged.toFile().setExecutable(false, false);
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
            throw new PluginScanException("Cannot calculate staged artifact checksum", e);
        }
    }

    private void restrictDirectory(Path directory) throws IOException {
        try {
            Set<PosixFilePermission> permissions = EnumSet.of(PosixFilePermission.OWNER_READ,
                PosixFilePermission.OWNER_WRITE, PosixFilePermission.OWNER_EXECUTE);
            Files.setPosixFilePermissions(directory, permissions);
        } catch (UnsupportedOperationException ignored) {
            if (!directory.toFile().setReadable(false, false) || !directory.toFile().setReadable(true, true)
                || !directory.toFile().setWritable(false, false) || !directory.toFile().setWritable(true, true)
                || !directory.toFile().setExecutable(false, false) || !directory.toFile().setExecutable(true, true))
                throw new IOException("Cannot restrict plugin staging directory permissions");
        }
    }

    private void cleanup(Path directory, RuntimeException failure) {
        if (directory == null) return;
        try { deleteTree(directory); } catch (IOException cleanupFailure) { failure.addSuppressed(cleanupFailure); }
    }

    private static void deleteTree(Path directory) throws IOException {
        if (!Files.exists(directory, LinkOption.NOFOLLOW_LINKS)) return;
        try (Stream<Path> paths = Files.walk(directory)) {
            for (Path path : paths.sorted(java.util.Comparator.reverseOrder()).toList()) {
                path.toFile().setWritable(true, true);
                Files.deleteIfExists(path);
            }
        }
    }

    public static final class StagedPluginSet implements AutoCloseable {
        private final Path directory;
        private int leases;
        private boolean closeRequested;
        private boolean deleted;

        private StagedPluginSet(Path directory) { this.directory = directory; }

        public synchronized Path directory() {
            if (deleted) throw new IllegalStateException("Staged plugin artifacts have been deleted");
            return directory;
        }

        public synchronized Lease retain() {
            if (closeRequested || deleted) throw new IllegalStateException("Staged plugin set is closing");
            leases++;
            return new Lease();
        }

        @Override
        public synchronized void close() {
            if (closeRequested) return;
            closeRequested = true;
            deleteWhenUnused();
        }

        private void release() {
            synchronized (this) {
                if (leases <= 0) throw new IllegalStateException("Staged artifact lease underflow");
                leases--;
                deleteWhenUnused();
            }
        }

        private void deleteWhenUnused() {
            if (!closeRequested || leases != 0 || deleted) return;
            try {
                deleteTree(directory);
                deleted = true;
            } catch (IOException e) {
                throw new PluginLoadException("Cannot remove staged plugin artifacts", e);
            }
        }

        public final class Lease implements AutoCloseable {
            private boolean released;
            private Lease() { }
            @Override public void close() {
                synchronized (this) {
                    if (released) return;
                    released = true;
                }
                release();
            }
        }
    }
}
