package io.framework.core.plugin;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.Path;

/**
 * CLI：对 release-root 做 JAR 扫描 + {@code release-manifest.json} verify-if-present
 * （ADR-0075/0077），以及可选 {@code release-manifest.sig} 验签（ADR-0085）。
 *
 * <pre>
 * java ... PluginReleaseManifestVerifyMain &lt;releaseRoot&gt; &lt;frameworkApiVersion&gt;
 *   [trustedPublicKeyBase64,...] [requireSignature=true|false]
 * </pre>
 */
public final class PluginReleaseManifestVerifyMain {
    private PluginReleaseManifestVerifyMain() {}

    public static void main(String[] args) throws Exception {
        if (args.length < 2 || args.length > 4)
            throw new IllegalArgumentException(
                    "Usage: PluginReleaseManifestVerifyMain <releaseRoot> <frameworkApiVersion>"
                            + " [trustedPublicKeyBase64,...] [requireSignature=true|false]");
        Path root = Path.of(args[0]);
        String apiVersion = args[1];
        ObjectMapper mapper = new ObjectMapper();
        PluginScanResult scanned = new PluginScanner(mapper).scan(root, apiVersion);
        PluginReleaseManifest.verifyIfPresent(root, apiVersion, scanned.plugins(), mapper);
        if (!PluginReleaseManifest.pathIn(root).toFile().isFile())
            throw new PluginScanException(
                    PluginReleaseManifest.FILE_NAME + " is required for CI/release verify");
        var keys =
                args.length >= 3
                        ? PluginReleaseManifestSignature.parsePublicKeys(
                                java.util.Arrays.stream(args[2].split(","))
                                        .map(String::trim)
                                        .filter(s -> !s.isEmpty())
                                        .toList())
                        : java.util.List.<java.security.PublicKey>of();
        boolean requireSignature = args.length >= 4 && Boolean.parseBoolean(args[3]);
        PluginReleaseManifestSignature.verifyIfPresent(root, keys, requireSignature);
        System.out.println(
                "Verified "
                        + scanned.plugins().size()
                        + " plugin(s) under "
                        + root.toAbsolutePath());
        for (PluginArtifact artifact : scanned.plugins())
            System.out.println(
                    "  "
                            + artifact.manifest().pluginId()
                            + "@"
                            + artifact.manifest().pluginVersion()
                            + " "
                            + artifact.sha256());
    }
}
