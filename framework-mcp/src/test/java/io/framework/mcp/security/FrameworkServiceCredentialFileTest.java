package io.framework.mcp.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.framework.api.security.FrameworkServiceCredentialFile;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class FrameworkServiceCredentialFileTest {
    @TempDir Path directory;

    @Test
    void writesAndReadsTheSingleCredentialFileContractWithoutLeakingToString() throws Exception {
        Path file = directory.resolve("framework-mcp-service.properties").toAbsolutePath();
        var credential =
                new FrameworkServiceCredentialFile.Credential("fwc_test-client", "fws_test-secret");

        FrameworkServiceCredentialFile.writeNew(file, credential);

        assertThat(FrameworkServiceCredentialFile.read(file)).isEqualTo(credential);
        assertThat(credential.toString()).doesNotContain("test-client", "test-secret");
        assertThat(Files.readString(file)).contains("schemaVersion=1");
        assertThatThrownBy(() -> FrameworkServiceCredentialFile.writeNew(file, credential))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void rejectsRelativeAndIncompleteCredentialFiles() throws Exception {
        assertThatThrownBy(
                        () -> FrameworkServiceCredentialFile.read(Path.of("relative.properties")))
                .isInstanceOf(IllegalArgumentException.class);

        Path incomplete = directory.resolve("incomplete.properties").toAbsolutePath();
        Files.writeString(incomplete, "schemaVersion=1\nclientId=fwc_only\n");
        assertThatThrownBy(() -> FrameworkServiceCredentialFile.read(incomplete))
                .isInstanceOf(IllegalStateException.class);
    }
}
