package io.framework.core.plugin;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.Path;
import java.security.PublicKey;
import java.util.Arrays;
import java.util.List;

/**
 * CLI：将已组装的 release-root 发布到文件系统注册表（ADR-0091）。
 *
 * <pre>
 * java ... PluginReleaseRegistryPublishMain \
 *   &lt;sourceReleaseRoot&gt; &lt;registryRoot&gt; &lt;frameworkApiVersion&gt; \
 *   [releaseId] [trustedPublicKeyBase64,...] [requireSignature=true|false] [setCurrent=true|false]
 * </pre>
 *
 * {@code releaseId} 缺省时使用 UTC 时间戳。
 */
public final class PluginReleaseRegistryPublishMain {
    private PluginReleaseRegistryPublishMain() {}

    public static void main(String[] args) throws Exception {
        if (args.length < 3 || args.length > 7)
            throw new IllegalArgumentException(
                    "Usage: PluginReleaseRegistryPublishMain <sourceReleaseRoot> <registryRoot>"
                            + " <frameworkApiVersion> [releaseId] [trustedPublicKeyBase64,...]"
                            + " [requireSignature=true|false] [setCurrent=true|false]");
        Path source = Path.of(args[0]);
        Path registry = Path.of(args[1]);
        String apiVersion = args[2];
        String releaseId =
                args.length >= 4 && !args[3].isBlank()
                        ? args[3]
                        : PluginReleaseRegistry.newReleaseId();
        List<PublicKey> keys =
                args.length >= 5
                        ? PluginReleaseManifestSignature.parsePublicKeys(
                                Arrays.stream(args[4].split(","))
                                        .map(String::trim)
                                        .filter(s -> !s.isEmpty())
                                        .toList())
                        : List.of();
        boolean requireSignature = args.length >= 6 && Boolean.parseBoolean(args[5]);
        boolean setCurrent = args.length < 7 || Boolean.parseBoolean(args[6]);
        var result =
                PluginReleaseRegistry.publish(
                        source,
                        registry,
                        releaseId,
                        apiVersion,
                        keys,
                        requireSignature,
                        setCurrent,
                        new ObjectMapper());
        System.out.println(
                "Published releaseId="
                        + result.releaseId()
                        + " path="
                        + result.releasePath().toAbsolutePath()
                        + " plugins="
                        + result.entry().pluginCount()
                        + " signed="
                        + result.entry().signed()
                        + " currentUpdated="
                        + result.currentUpdated());
    }
}
