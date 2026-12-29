package io.framework.mcp.gate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class ActionCatalogImmutabilityTest {

    @Test
    void catalogAndPackCopyCallerOwnedLists() {
        List<String> capabilities = new ArrayList<>(List.of("documents.read"));
        ActionCatalog.PackDescriptor pack =
                new ActionCatalog.PackDescriptor(
                        "documents", capabilities, true, new ArrayList<>(), new ArrayList<>());
        List<ActionCatalog.PackDescriptor> packs = new ArrayList<>(List.of(pack));
        ActionCatalog catalog = new ActionCatalog(2, new ArrayList<>(), packs);

        capabilities.clear();
        packs.clear();

        assertThat(pack.capabilities()).containsExactly("documents.read");
        assertThat(catalog.packs()).containsExactly(pack);
        assertThatThrownBy(() -> catalog.packs().clear())
                .isInstanceOf(UnsupportedOperationException.class);
    }
}
