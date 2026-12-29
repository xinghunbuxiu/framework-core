package io.framework.core.plugin;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/** release-root 出处清单（ADR-0075 / PLUG-02 slice）。 文件缺席时兼容旧布局；存在则 fail-closed 校验扫描结果。 */
public final class PluginReleaseManifest {
    public static final String FILE_NAME = "release-manifest.json";
    public static final int SCHEMA_VERSION = 1;
    static final int MAX_FILE_BYTES = 4 * 1024 * 1024;

    private PluginReleaseManifest() {}

    public record Document(
            int schemaVersion, String frameworkApiVersion, List<PluginEntry> plugins) {
        public Document {
            if (schemaVersion != SCHEMA_VERSION)
                throw new IllegalArgumentException(
                        "Unsupported release-manifest schemaVersion: " + schemaVersion);
            if (frameworkApiVersion == null || frameworkApiVersion.isBlank())
                throw new IllegalArgumentException("frameworkApiVersion is required");
            plugins = List.copyOf(Objects.requireNonNull(plugins, "plugins"));
        }
    }

    public record PluginEntry(
            String pluginId, String pluginVersion, String artifactFileName, String artifactSha256) {
        public PluginEntry {
            Objects.requireNonNull(pluginId, "pluginId");
            Objects.requireNonNull(pluginVersion, "pluginVersion");
            Objects.requireNonNull(artifactFileName, "artifactFileName");
            Objects.requireNonNull(artifactSha256, "artifactSha256");
            if (pluginId.isBlank()
                    || pluginVersion.isBlank()
                    || artifactFileName.isBlank()
                    || artifactSha256.isBlank())
                throw new IllegalArgumentException(
                        "release-manifest plugin fields must be non-blank");
        }
    }

    public static Document fromArtifacts(
            String frameworkApiVersion, List<PluginArtifact> artifacts) {
        Objects.requireNonNull(artifacts, "artifacts");
        List<PluginEntry> entries = new ArrayList<>(artifacts.size());
        for (PluginArtifact artifact : artifacts) {
            entries.add(
                    new PluginEntry(
                            artifact.manifest().pluginId(),
                            artifact.manifest().pluginVersion(),
                            artifactFileName(artifact.path()),
                            artifact.sha256()));
        }
        return new Document(SCHEMA_VERSION, frameworkApiVersion, entries);
    }

    public static Path pathIn(Path releaseRoot) {
        return Objects.requireNonNull(releaseRoot, "releaseRoot").resolve(FILE_NAME);
    }

    public static void write(Path releaseRoot, Document document, ObjectMapper mapper)
            throws IOException {
        Objects.requireNonNull(document, "document");
        Objects.requireNonNull(mapper, "mapper");
        Path root = Objects.requireNonNull(releaseRoot, "releaseRoot").toAbsolutePath().normalize();
        Files.createDirectories(root);
        Path target = pathIn(root);
        Path temp = root.resolve(FILE_NAME + ".tmp");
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

    public static Document read(Path releaseRoot, ObjectMapper mapper) throws IOException {
        Objects.requireNonNull(mapper, "mapper");
        Path file = pathIn(Objects.requireNonNull(releaseRoot, "releaseRoot"));
        try {
            return mapper.readValue(readBytes(file), Document.class);
        } catch (IOException | RuntimeException ex) {
            throw new PluginScanException("Invalid " + FILE_NAME + ": " + ex.getMessage(), ex);
        }
    }

    static byte[] readBytes(Path file) throws IOException {
        if (Files.isSymbolicLink(file) || !Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS))
            throw new PluginScanException("Missing regular " + FILE_NAME + " at " + file);
        if (Files.size(file) > MAX_FILE_BYTES)
            throw new PluginScanException(FILE_NAME + " exceeds " + MAX_FILE_BYTES + " bytes");
        try (InputStream input = Files.newInputStream(file)) {
            byte[] bytes = input.readNBytes(MAX_FILE_BYTES + 1);
            if (bytes.length > MAX_FILE_BYTES)
                throw new PluginScanException(FILE_NAME + " exceeds " + MAX_FILE_BYTES + " bytes");
            return bytes;
        }
    }

    /** 若 release-root 含 {@link #FILE_NAME}，则与扫描结果严格对齐；否则 no-op。 */
    public static void verifyIfPresent(
            Path releaseRoot,
            String frameworkApiVersion,
            List<PluginArtifact> scanned,
            ObjectMapper mapper) {
        Objects.requireNonNull(scanned, "scanned");
        Objects.requireNonNull(mapper, "mapper");
        if (frameworkApiVersion == null || frameworkApiVersion.isBlank())
            throw new IllegalArgumentException("frameworkApiVersion is required");
        Path file = pathIn(Objects.requireNonNull(releaseRoot, "releaseRoot"));
        if (Files.isSymbolicLink(file) || !Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS))
            return;
        Document document;
        try {
            document = read(releaseRoot, mapper);
        } catch (IOException ex) {
            throw new PluginScanException("Invalid " + FILE_NAME + ": " + ex.getMessage(), ex);
        }
        if (!frameworkApiVersion.equals(document.frameworkApiVersion()))
            throw new PluginScanException(
                    FILE_NAME
                            + " frameworkApiVersion mismatch; expected="
                            + frameworkApiVersion
                            + " actual="
                            + document.frameworkApiVersion());
        if (document.plugins().size() != scanned.size())
            throw new PluginScanException(
                    FILE_NAME
                            + " plugin count mismatch; expected="
                            + scanned.size()
                            + " actual="
                            + document.plugins().size());
        for (int i = 0; i < scanned.size(); i++) {
            PluginArtifact artifact = scanned.get(i);
            PluginEntry entry = document.plugins().get(i);
            String fileName = artifactFileName(artifact.path());
            if (!entry.pluginId().equals(artifact.manifest().pluginId())
                    || !entry.pluginVersion().equals(artifact.manifest().pluginVersion())
                    || !entry.artifactFileName().equals(fileName)
                    || !entry.artifactSha256().equals(artifact.sha256())) {
                throw new PluginScanException(
                        FILE_NAME
                                + " entry mismatch at index "
                                + i
                                + "; scanned="
                                + artifact.manifest().pluginId()
                                + "@"
                                + artifact.manifest().pluginVersion()
                                + "/"
                                + fileName
                                + "/"
                                + artifact.sha256()
                                + " manifest="
                                + entry.pluginId()
                                + "@"
                                + entry.pluginVersion()
                                + "/"
                                + entry.artifactFileName()
                                + "/"
                                + entry.artifactSha256());
            }
        }
    }

    private static String artifactFileName(Path path) {
        Path fileName = Objects.requireNonNull(path, "artifact path").getFileName();
        if (fileName == null)
            throw new PluginScanException("Plugin artifact path must identify a file");
        return fileName.toString();
    }
}
