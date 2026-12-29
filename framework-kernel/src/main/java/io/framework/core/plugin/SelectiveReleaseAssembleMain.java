package io.framework.core.plugin;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;

/**
 * CLI：从 catalog 组装选择性 release-root（ADR-0071），并写入 release-manifest.json（ADR-0075）。
 *
 * <pre>
 * java ... SelectiveReleaseAssembleMain &lt;catalogDir&gt; &lt;targetReleaseRoot&gt; \
 *   &lt;frameworkApiVersion&gt; &lt;pluginId&gt;...
 * </pre>
 */
public final class SelectiveReleaseAssembleMain {
    private SelectiveReleaseAssembleMain() {}

    public static void main(String[] args) throws Exception {
        if (args.length < 3)
            throw new IllegalArgumentException(
                    "Usage: SelectiveReleaseAssembleMain <catalogDir> <targetReleaseRoot> "
                            + "<frameworkApiVersion> [pluginId...]");
        Path catalog = Path.of(args[0]);
        Path target = Path.of(args[1]);
        String apiVersion = args[2];
        List<String> selected = Arrays.asList(Arrays.copyOfRange(args, 3, args.length));
        SelectiveReleasePlanner.Plan plan =
                new SelectiveReleaseAssembler(new ObjectMapper())
                        .assemble(catalog, target, selected, apiVersion);
        System.out.println(
                "Assembled "
                        + plan.pluginIds().size()
                        + " plugin(s) into "
                        + target.toAbsolutePath());
        for (String pluginId : plan.pluginIds()) System.out.println("  " + pluginId);
    }
}
