package io.framework.core.plugin;

import java.nio.file.Path;

/**
 * CLI：从文件系统注册表同步某一发布快照到 Core 的 release-root（ADR-0091）。
 *
 * <pre>
 * java ... PluginReleaseRegistrySyncMain &lt;registryRoot&gt; &lt;targetReleaseRoot&gt; [releaseId|current]
 * </pre>
 *
 * 第三参缺省或为 {@code current} 时使用 {@code current} 指针。
 */
public final class PluginReleaseRegistrySyncMain {
    private static final String CURRENT_ALIAS = "current";

    private PluginReleaseRegistrySyncMain() {}

    public static void main(String[] args) throws Exception {
        if (args.length < 2 || args.length > 3)
            throw new IllegalArgumentException(
                    "Usage: PluginReleaseRegistrySyncMain <registryRoot> <targetReleaseRoot> [releaseId|current]");
        Path registry = Path.of(args[0]);
        Path target = Path.of(args[1]);
        String releaseId = null;
        if (args.length == 3
                && !args[2].isBlank()
                && !CURRENT_ALIAS.equalsIgnoreCase(args[2].trim())) releaseId = args[2].trim();
        PluginReleaseRegistry.syncToReleaseRoot(registry, target, releaseId);
        String resolved =
                releaseId == null
                        ? PluginReleaseRegistry.resolveCurrent(registry)
                        : PluginReleaseRegistry.requireReleaseId(releaseId);
        System.out.println(
                "Synced releaseId=" + resolved + " -> " + target.toAbsolutePath().normalize());
    }
}
