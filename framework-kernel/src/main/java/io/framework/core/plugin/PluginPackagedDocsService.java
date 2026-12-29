package io.framework.core.plugin;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

/** 从已安装插件的内容寻址 JAR 读取包内说明（ADR-0069）。 不暴露本地路径 / artifactKey；仅返回文档名与正文。 */
@Service
public class PluginPackagedDocsService {
    private static final Map<String, String> DOCUMENT_ENTRIES =
            Map.of(
                    "README.md", PluginScanner.README_ENTRY,
                    "AI_CONTRACT.md", PluginScanner.AI_CONTRACT_ENTRY);
    private final PluginInstallationService installations;
    private final ObjectProvider<PluginArtifactPipeline> pipelines;

    public PluginPackagedDocsService(
            PluginInstallationService installations,
            ObjectProvider<PluginArtifactPipeline> pipelines) {
        this.installations = installations;
        this.pipelines = pipelines;
    }

    public DocsIndex list(String pluginId) {
        PluginInstallationService.Installation installation = installations.findRequired(pluginId);
        try (JarFile jar = openJar(installation)) {
            List<String> docs = new ArrayList<>(2);
            if (jar.getJarEntry(PluginScanner.README_ENTRY) != null) docs.add("README.md");
            if (jar.getJarEntry(PluginScanner.AI_CONTRACT_ENTRY) != null)
                docs.add("AI_CONTRACT.md");
            return new DocsIndex(
                    installation.pluginId(),
                    installation.pluginVersion(),
                    installation.artifactSha256(),
                    List.copyOf(docs));
        } catch (IOException exception) {
            throw new ResponseStatusException(
                    HttpStatus.INTERNAL_SERVER_ERROR, "Cannot read packaged docs index", exception);
        }
    }

    public DocContent get(String pluginId, String docName) {
        String entryName = requireDocEntry(docName);
        PluginInstallationService.Installation installation = installations.findRequired(pluginId);
        try (JarFile jar = openJar(installation)) {
            JarEntry entry = jar.getJarEntry(entryName);
            if (entry == null || entry.isDirectory())
                throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Packaged doc not found");
            if (entry.getSize() > PluginScanner.MAX_PACKAGED_DOC_BYTES)
                throw new ResponseStatusException(
                        HttpStatus.PAYLOAD_TOO_LARGE, "Packaged doc exceeds limit");
            try (InputStream input = jar.getInputStream(entry)) {
                byte[] bytes = input.readNBytes(PluginScanner.MAX_PACKAGED_DOC_BYTES + 1);
                if (bytes.length > PluginScanner.MAX_PACKAGED_DOC_BYTES)
                    throw new ResponseStatusException(
                            HttpStatus.PAYLOAD_TOO_LARGE, "Packaged doc exceeds limit");
                String content = new String(bytes, StandardCharsets.UTF_8);
                return new DocContent(
                        installation.pluginId(),
                        installation.pluginVersion(),
                        installation.artifactSha256(),
                        normalizeDocName(docName),
                        content);
            }
        } catch (ResponseStatusException exception) {
            throw exception;
        } catch (IOException exception) {
            throw new ResponseStatusException(
                    HttpStatus.INTERNAL_SERVER_ERROR, "Cannot read packaged doc", exception);
        }
    }

    private JarFile openJar(PluginInstallationService.Installation installation)
            throws IOException {
        PluginArtifactPipeline pipeline = pipelines.getIfAvailable();
        if (pipeline == null)
            throw new ResponseStatusException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "Plugin artifact pipeline is not configured; set framework.plugin.enabled=true");
        PluginArtifactStore.StoredArtifact stored =
                pipeline.artifactStore().verify(installation.artifactKey());
        return new JarFile(stored.path().toFile());
    }

    private static String requireDocEntry(String docName) {
        String normalized = normalizeDocName(docName);
        String entry = DOCUMENT_ENTRIES.get(normalized);
        if (entry == null)
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "docName must be README.md or AI_CONTRACT.md");
        return entry;
    }

    private static String normalizeDocName(String docName) {
        if (docName == null || docName.isBlank())
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "docName is required");
        return docName.trim();
    }

    public record DocsIndex(
            String pluginId, String pluginVersion, String artifactSha256, List<String> docs) {
        public DocsIndex {
            docs = List.copyOf(docs);
        }
    }

    public record DocContent(
            String pluginId,
            String pluginVersion,
            String artifactSha256,
            String docName,
            String content) {}
}
