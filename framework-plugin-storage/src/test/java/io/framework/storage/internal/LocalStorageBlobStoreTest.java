package io.framework.storage.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.web.server.ResponseStatusException;

class LocalStorageBlobStoreTest {
    @TempDir Path root;

    @Test
    void writesReadsAndDeletesInsideRoot() {
        LocalStorageBlobStore store = new LocalStorageBlobStore(root.toString());
        byte[] content = "content".getBytes(StandardCharsets.UTF_8);
        store.write("apps/demo/ab/object", content);

        assertThat(store.read("apps/demo/ab/object")).isEqualTo(content);
        store.delete("apps/demo/ab/object");
        assertThatThrownBy(() -> store.read("apps/demo/ab/object"))
                .isInstanceOf(ResponseStatusException.class);
    }

    @Test
    void blocksRootTraversalAndKeepsDeleteBestEffort() {
        LocalStorageBlobStore store = new LocalStorageBlobStore(root.toString());

        assertThatThrownBy(() -> store.write("../outside", new byte[] {1}))
                .isInstanceOf(ResponseStatusException.class);
        store.delete("../outside");
    }
}
