package io.framework.core.plugin;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * 将选择性部署计划复制到目标 release-root，并 fail-closed 复扫（ADR-0071）； 写入 {@code release-manifest.json}
 * 出处清单（ADR-0075）。
 */
public final class SelectiveReleaseAssembler {
    private final ObjectMapper mapper;
    private final PluginScanner scanner;
    private final SelectiveReleasePlanner planner;

    public SelectiveReleaseAssembler(ObjectMapper mapper) {
        this.mapper = Objects.requireNonNull(mapper, "mapper");
        this.scanner = new PluginScanner(this.mapper);
        this.planner = new SelectiveReleasePlanner();
    }

    public SelectiveReleasePlanner.Plan assemble(
            Path catalogRoot,
            Path targetReleaseRoot,
            Collection<String> selectedPluginIds,
            String frameworkApiVersion)
            throws IOException {
        Objects.requireNonNull(catalogRoot, "catalogRoot");
        Objects.requireNonNull(targetReleaseRoot, "targetReleaseRoot");
        Objects.requireNonNull(selectedPluginIds, "selectedPluginIds");
        if (frameworkApiVersion == null || frameworkApiVersion.isBlank())
            throw new IllegalArgumentException("frameworkApiVersion is required");

        Path catalog = catalogRoot.toAbsolutePath().normalize();
        Path target = targetReleaseRoot.toAbsolutePath().normalize();
        if (!Files.isDirectory(catalog))
            throw new IllegalArgumentException(
                    "Catalog root must be an existing directory: " + catalog);
        if (catalog.equals(target))
            throw new IllegalArgumentException("Catalog root and target release-root must differ");

        PluginScanResult catalogScan = scanner.scan(catalog, frameworkApiVersion);
        SelectiveReleasePlanner.Plan plan = planner.plan(catalogScan.plugins(), selectedPluginIds);

        Files.createDirectories(target);
        clearPluginArtifacts(target);
        for (PluginArtifact artifact : plan.artifacts()) {
            Path sourceJar = artifact.path();
            String sourceJarName = fileName(sourceJar);
            Path sourceSidecar = sourceJar.resolveSibling(sourceJarName + ".sha256");
            if (!Files.isRegularFile(sourceJar) || !Files.isRegularFile(sourceSidecar))
                throw new PluginScanException(
                        "Catalog artifact or sidecar missing for "
                                + artifact.manifest().pluginId());
            Path destJar = target.resolve(sourceJarName);
            Path destSidecar = target.resolve(fileName(sourceSidecar));
            Files.copy(sourceJar, destJar, StandardCopyOption.REPLACE_EXISTING);
            Files.copy(sourceSidecar, destSidecar, StandardCopyOption.REPLACE_EXISTING);
        }

        PluginScanResult verified = scanner.scan(target, frameworkApiVersion);
        // Planner order follows selection/topo; scanner order is filename/topo. Compare as a set
        // with digests (ADR-0071); manifest records scanner order (ADR-0075).
        Set<String> plannedIds = new LinkedHashSet<>(plan.pluginIds());
        Set<String> scannedIds = new LinkedHashSet<>();
        Map<String, String> scannedDigests = new LinkedHashMap<>();
        for (PluginArtifact artifact : verified.plugins()) {
            String pluginId = artifact.manifest().pluginId();
            scannedIds.add(pluginId);
            scannedDigests.put(pluginId, artifact.sha256());
        }
        if (!plannedIds.equals(scannedIds))
            throw new PluginScanException(
                    "Assembled release-root plugin set mismatch; planned="
                            + plan.pluginIds()
                            + " scanned="
                            + scannedIds);
        for (PluginArtifact planned : plan.artifacts()) {
            String pluginId = planned.manifest().pluginId();
            String scannedDigest = scannedDigests.get(pluginId);
            if (scannedDigest == null || !scannedDigest.equals(planned.sha256()))
                throw new PluginScanException("Assembled artifact digest mismatch for " + pluginId);
        }

        PluginReleaseManifest.Document document =
                PluginReleaseManifest.fromArtifacts(frameworkApiVersion, verified.plugins());
        PluginReleaseManifest.write(target, document, mapper);
        PluginReleaseManifest.verifyIfPresent(
                target, frameworkApiVersion, verified.plugins(), mapper);
        return plan;
    }

    private static void clearPluginArtifacts(Path target) throws IOException {
        try (var stream = Files.list(target)) {
            for (Path path : stream.toList()) {
                String name = fileName(path);
                if (name.endsWith(".jar")
                        || name.endsWith(".jar.sha256")
                        || PluginReleaseManifest.FILE_NAME.equals(name)
                        || (PluginReleaseManifest.FILE_NAME + ".tmp").equals(name)
                        || PluginReleaseManifestSignature.FILE_NAME.equals(name)
                        || (PluginReleaseManifestSignature.FILE_NAME + ".tmp").equals(name))
                    Files.deleteIfExists(path);
            }
        }
    }

    private static String fileName(Path path) {
        Path fileName = Objects.requireNonNull(path, "path").getFileName();
        if (fileName == null)
            throw new PluginScanException("Plugin artifact path must identify a file");
        return fileName.toString();
    }
}
