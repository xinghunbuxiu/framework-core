package io.framework.core.plugin;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.networknt.schema.JsonSchema;
import com.networknt.schema.JsonSchemaFactory;
import com.networknt.schema.SpecVersion;
import com.networknt.schema.ValidationMessage;
import io.framework.api.node.NodeManifest;
import io.framework.api.plugin.PluginManifest;
import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.stream.Stream;

public final class PluginScanner {
    public static final String MANIFEST_ENTRY = "META-INF/framework/plugin.json";
    public static final String README_ENTRY = "META-INF/framework/README.md";
    public static final String AI_CONTRACT_ENTRY = "META-INF/framework/AI_CONTRACT.md";
    public static final String PROVIDER_ENTRY =
            "META-INF/services/io.framework.api.plugin.FrameworkPluginProvider";
    static final int MAX_MANIFEST_BYTES = 256 * 1024;
    static final int MAX_PACKAGED_DOC_BYTES = 256 * 1024;
    static final int MAX_PROVIDER_DECLARATION_BYTES = 16 * 1024;
    private static final int MAX_CHECKSUM_BYTES = 128;

    private final ObjectMapper mapper;
    private final JsonSchema manifestSchema;

    public PluginScanner(ObjectMapper mapper) {
        this.mapper = mapper;
        this.manifestSchema = loadManifestSchema(mapper);
    }

    /**
     * Scans package metadata only. It never loads or instantiates a plugin class. The returned list
     * is ordered with dependencies before their dependents.
     */
    public PluginScanResult scan(Path pluginDirectory, String frameworkApiVersion) {
        if (pluginDirectory == null
                || Files.isSymbolicLink(pluginDirectory)
                || !Files.isDirectory(pluginDirectory, LinkOption.NOFOLLOW_LINKS))
            throw new PluginScanException("Plugin directory does not exist or is not a directory");

        SemanticVersion currentApi = SemanticVersion.parse(frameworkApiVersion);
        List<Path> artifacts;
        try (Stream<Path> paths = Files.list(pluginDirectory)) {
            artifacts =
                    paths.filter(PluginScanner::isJarArtifact)
                            .sorted(Comparator.comparing(PluginScanner::fileName))
                            .toList();
        } catch (IOException e) {
            throw new PluginScanException("Cannot enumerate plugin directory", e);
        }

        List<PluginArtifact> discovered = new ArrayList<>();
        for (Path artifact : artifacts) discovered.add(scanArtifact(artifact, currentApi));

        Map<String, PluginArtifact> byPluginId = new LinkedHashMap<>();
        for (PluginArtifact artifact : discovered) {
            String pluginId = artifact.manifest().pluginId();
            if (byPluginId.putIfAbsent(pluginId, artifact) != null)
                throw new PluginScanException("Duplicate pluginId: " + pluginId);
        }

        validateGlobalContributions(discovered);
        validateDependencies(byPluginId);
        return new PluginScanResult(dependencyOrder(byPluginId));
    }

    private PluginArtifact scanArtifact(Path path, SemanticVersion currentApi) {
        String actualHash = sha256(path);
        verifySidecar(path, actualHash);

        try (JarFile jar = new JarFile(path.toFile(), false)) {
            JarEntry manifestEntry = jar.getJarEntry(MANIFEST_ENTRY);
            if (manifestEntry == null || manifestEntry.isDirectory())
                throw new PluginScanException(
                        "Missing " + MANIFEST_ENTRY + " in " + path.getFileName());

            PluginManifest manifest;
            byte[] manifestBytes =
                    readEntryBytes(jar, manifestEntry, MAX_MANIFEST_BYTES, "plugin manifest", path);
            JsonNode json = mapper.readTree(manifestBytes);
            Set<ValidationMessage> errors = manifestSchema.validate(json);
            if (!errors.isEmpty()) {
                String detail =
                        errors.stream()
                                .map(ValidationMessage::getMessage)
                                .sorted()
                                .limit(12)
                                .reduce((left, right) -> left + "; " + right)
                                .orElse("invalid manifest");
                throw new PluginScanException(
                        "Invalid plugin manifest in " + path.getFileName() + ": " + detail);
            }
            manifest = mapper.treeToValue(json, PluginManifest.class);

            validateManifest(manifest, currentApi, path);
            requirePackagedDoc(jar, README_ENTRY, path);
            requirePackagedDoc(jar, AI_CONTRACT_ENTRY, path);
            String providerClass = readProviderClass(jar, path);
            return new PluginArtifact(
                    path.toAbsolutePath().normalize(), actualHash, manifest, providerClass);
        } catch (PluginScanException e) {
            throw e;
        } catch (Exception e) {
            throw new PluginScanException(
                    "Cannot inspect plugin artifact " + path.getFileName(), e);
        }
    }

    private void validateManifest(PluginManifest manifest, SemanticVersion currentApi, Path path) {
        if (manifest.schemaVersion() != 2)
            throw new PluginScanException(
                    "Unsupported plugin schemaVersion in " + path.getFileName());

        SemanticVersion.parse(manifest.pluginVersion());
        PluginManifest.ApiVersionRange range = manifest.frameworkApi();
        SemanticVersion minimum = SemanticVersion.parse(range.minimumInclusive());
        SemanticVersion maximum = SemanticVersion.parse(range.maximumExclusive());
        if (minimum.compareTo(maximum) >= 0)
            throw new PluginScanException(
                    "Invalid frameworkApi version range in " + path.getFileName());
        if (currentApi.compareTo(minimum) < 0 || currentApi.compareTo(maximum) >= 0)
            throw new PluginScanException(
                    "Plugin "
                            + manifest.pluginId()
                            + " is incompatible with framework-api "
                            + currentApi);

        Set<String> serviceIds = new HashSet<>();
        for (PluginManifest.ServiceRequirement requirement : manifest.requiredServices()) {
            if (!serviceIds.add(requirement.serviceId()))
                throw new PluginScanException(
                        "Duplicate required service in plugin "
                                + manifest.pluginId()
                                + ": "
                                + requirement.serviceId());
            SemanticVersion.parse(requirement.contractVersion());
        }

        Set<String> contributionKeys = new HashSet<>();
        Set<String> actions = new HashSet<>();
        for (PluginManifest.NodeContributionDescriptor contribution :
                manifest.nodeContributions()) {
            if (!contributionKeys.add(contribution.contributionKey()))
                throw new PluginScanException(
                        "Duplicate contributionKey in plugin " + manifest.pluginId());
            for (NodeManifest.Entry entry : contribution.entries()) {
                if (!actions.add(entry.action()))
                    throw new PluginScanException(
                            "Duplicate action in plugin "
                                    + manifest.pluginId()
                                    + ": "
                                    + entry.action());
            }
        }

        Set<String> dependencyIds = new HashSet<>();
        for (PluginManifest.PluginDependency dependency : manifest.dependencies()) {
            if (manifest.pluginId().equals(dependency.pluginId()))
                throw new PluginScanException(
                        "Plugin cannot depend on itself: " + manifest.pluginId());
            if (!dependencyIds.add(dependency.pluginId()))
                throw new PluginScanException(
                        "Duplicate dependency in plugin " + manifest.pluginId());
            SemanticVersion dependencyMinimum =
                    SemanticVersion.parse(dependency.minimumInclusive());
            SemanticVersion dependencyMaximum =
                    SemanticVersion.parse(dependency.maximumExclusive());
            if (dependencyMinimum.compareTo(dependencyMaximum) >= 0)
                throw new PluginScanException(
                        "Invalid dependency version range in plugin " + manifest.pluginId());
        }
    }

    private static String fileName(Path path) {
        Path fileName = path.getFileName();
        if (fileName == null)
            throw new PluginScanException("Plugin artifact path must identify a file");
        return fileName.toString();
    }

    private static boolean isJarArtifact(Path path) {
        if (!fileName(path).endsWith(".jar")) return false;
        if (Files.isSymbolicLink(path) || !Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS))
            throw new PluginScanException(
                    "Plugin artifact must be a regular non-symbolic file: " + fileName(path));
        return true;
    }

    private void requirePackagedDoc(JarFile jar, String entryName, Path path) throws IOException {
        JarEntry entry = jar.getJarEntry(entryName);
        if (entry == null || entry.isDirectory())
            throw new PluginScanException(
                    "Missing required packaged doc " + entryName + " in " + path.getFileName());
        String text =
                new String(
                                readEntryBytes(
                                        jar,
                                        entry,
                                        MAX_PACKAGED_DOC_BYTES,
                                        "packaged doc " + entryName,
                                        path),
                                StandardCharsets.UTF_8)
                        .trim();
        if (text.isEmpty())
            throw new PluginScanException(
                    "Empty packaged doc " + entryName + " in " + path.getFileName());
    }

    private String readProviderClass(JarFile jar, Path path) throws IOException {
        JarEntry providerEntry = jar.getJarEntry(PROVIDER_ENTRY);
        if (providerEntry == null || providerEntry.isDirectory())
            throw new PluginScanException(
                    "Missing ServiceLoader provider declaration in " + path.getFileName());

        List<String> providers = new ArrayList<>();
        try (BufferedReader reader =
                new BufferedReader(
                        new InputStreamReader(
                                new ByteArrayInputStream(
                                        readEntryBytes(
                                                jar,
                                                providerEntry,
                                                MAX_PROVIDER_DECLARATION_BYTES,
                                                "ServiceLoader provider declaration",
                                                path)),
                                StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                int comment = line.indexOf('#');
                String provider = (comment >= 0 ? line.substring(0, comment) : line).trim();
                if (!provider.isEmpty()) providers.add(provider);
            }
        }
        if (providers.size() != 1
                || !providers
                        .get(0)
                        .matches("[A-Za-z_$][A-Za-z0-9_$]*(\\.[A-Za-z_$][A-Za-z0-9_$]*)+")) {
            throw new PluginScanException(
                    "Exactly one valid FrameworkPluginProvider is required in "
                            + path.getFileName());
        }
        return providers.get(0);
    }

    private byte[] readEntryBytes(
            JarFile jar, JarEntry entry, int maximumBytes, String label, Path artifact)
            throws IOException {
        long declaredSize = entry.getSize();
        if (declaredSize > maximumBytes)
            throw new PluginScanException(
                    label + " exceeds " + maximumBytes + " bytes in " + artifact.getFileName());
        try (InputStream input = jar.getInputStream(entry)) {
            byte[] bytes = input.readNBytes(maximumBytes + 1);
            if (bytes.length > maximumBytes)
                throw new PluginScanException(
                        label + " exceeds " + maximumBytes + " bytes in " + artifact.getFileName());
            return bytes;
        }
    }

    private void validateGlobalContributions(List<PluginArtifact> plugins) {
        Set<String> actions = new HashSet<>();
        for (PluginArtifact plugin : plugins) {
            for (PluginManifest.NodeContributionDescriptor contribution :
                    plugin.manifest().nodeContributions()) {
                for (NodeManifest.Entry entry : contribution.entries()) {
                    if (!actions.add(entry.action()))
                        throw new PluginScanException(
                                "Action is declared by more than one plugin: " + entry.action());
                }
            }
        }
    }

    private void validateDependencies(Map<String, PluginArtifact> plugins) {
        for (PluginArtifact plugin : plugins.values()) {
            for (PluginManifest.PluginDependency dependency : plugin.manifest().dependencies()) {
                PluginArtifact target = plugins.get(dependency.pluginId());
                if (target == null)
                    throw new PluginScanException(
                            "Missing plugin dependency "
                                    + dependency.pluginId()
                                    + " required by "
                                    + plugin.manifest().pluginId());
                SemanticVersion version = SemanticVersion.parse(target.manifest().pluginVersion());
                SemanticVersion minimum = SemanticVersion.parse(dependency.minimumInclusive());
                SemanticVersion maximum = SemanticVersion.parse(dependency.maximumExclusive());
                if (version.compareTo(minimum) < 0 || version.compareTo(maximum) >= 0)
                    throw new PluginScanException(
                            "Plugin dependency version is incompatible: "
                                    + dependency.pluginId()
                                    + " required by "
                                    + plugin.manifest().pluginId());
            }
        }
    }

    private List<PluginArtifact> dependencyOrder(Map<String, PluginArtifact> plugins) {
        List<PluginArtifact> ordered = new ArrayList<>();
        Set<String> visited = new HashSet<>();
        Set<String> visiting = new LinkedHashSet<>();
        for (String pluginId : plugins.keySet())
            visit(pluginId, plugins, visited, visiting, ordered);
        return List.copyOf(ordered);
    }

    private void visit(
            String pluginId,
            Map<String, PluginArtifact> plugins,
            Set<String> visited,
            Set<String> visiting,
            List<PluginArtifact> ordered) {
        if (visited.contains(pluginId)) return;
        if (!visiting.add(pluginId))
            throw new PluginScanException(
                    "Plugin dependency cycle: "
                            + String.join(" -> ", visiting)
                            + " -> "
                            + pluginId);
        PluginArtifact plugin = plugins.get(pluginId);
        for (PluginManifest.PluginDependency dependency : plugin.manifest().dependencies())
            visit(dependency.pluginId(), plugins, visited, visiting, ordered);
        visiting.remove(pluginId);
        visited.add(pluginId);
        ordered.add(plugin);
    }

    private void verifySidecar(Path artifact, String actualHash) {
        Path sidecar = artifact.resolveSibling(artifact.getFileName() + ".sha256");
        if (Files.isSymbolicLink(sidecar) || !Files.isRegularFile(sidecar))
            throw new PluginScanException("Missing SHA-256 sidecar for " + artifact.getFileName());
        try {
            if (Files.size(sidecar) > MAX_CHECKSUM_BYTES)
                throw new PluginScanException(
                        "SHA-256 sidecar exceeds limit for " + artifact.getFileName());
            String expected;
            try (InputStream input = Files.newInputStream(sidecar)) {
                expected =
                        new String(
                                        input.readNBytes(MAX_CHECKSUM_BYTES + 1),
                                        StandardCharsets.US_ASCII)
                                .trim();
            }
            if (!expected.matches("[0-9a-fA-F]{64}")
                    || !MessageDigest.isEqual(
                            expected.toLowerCase(Locale.ROOT).getBytes(StandardCharsets.US_ASCII),
                            actualHash.getBytes(StandardCharsets.US_ASCII))) {
                throw new PluginScanException("SHA-256 mismatch for " + artifact.getFileName());
            }
        } catch (IOException e) {
            throw new PluginScanException(
                    "Cannot read SHA-256 sidecar for " + artifact.getFileName(), e);
        }
    }

    private String sha256(Path artifact) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            try (InputStream input = Files.newInputStream(artifact)) {
                byte[] buffer = new byte[8192];
                int read;
                while ((read = input.read(buffer)) != -1) digest.update(buffer, 0, read);
            }
            return java.util.HexFormat.of().formatHex(digest.digest());
        } catch (IOException | NoSuchAlgorithmException e) {
            throw new PluginScanException(
                    "Cannot calculate SHA-256 for " + artifact.getFileName(), e);
        }
    }

    private JsonSchema loadManifestSchema(ObjectMapper mapper) {
        try (InputStream input =
                PluginScanner.class.getResourceAsStream("/META-INF/framework/plugin.schema.json")) {
            if (input == null)
                throw new PluginScanException(
                        "Plugin manifest schema is missing from framework-api");
            return JsonSchemaFactory.getInstance(SpecVersion.VersionFlag.V202012)
                    .getSchema(mapper.readTree(input));
        } catch (IOException e) {
            throw new PluginScanException("Cannot load plugin manifest schema", e);
        }
    }
}
