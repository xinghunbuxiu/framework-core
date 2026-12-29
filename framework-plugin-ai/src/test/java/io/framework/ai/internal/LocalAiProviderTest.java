package io.framework.ai.internal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.framework.api.ai.AiModelAccess;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class LocalAiProviderTest {

    @Test
    void echoesPromptForLocalProviderRef() throws Exception {
        AiModelService models = mock(AiModelService.class);
        ObjectMapper mapper = new ObjectMapper();
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        when(models.findActive("demo.echo", "demo.app"))
                .thenReturn(
                        Optional.of(
                                new AiModelAccess.Model(
                                        "demo.echo",
                                        "Echo",
                                        "local:echo",
                                        "demo.app",
                                        "ACTIVE",
                                        1L,
                                        now,
                                        now)));
        LocalAiProvider provider = new LocalAiProvider(models, mapper);
        AiModelAccess.Invocation invocation =
                new AiModelAccess.Invocation(
                        "inv_1",
                        "demo.echo",
                        "demo.app",
                        "{\"prompt\":\"hello\"}",
                        "ACCEPTED",
                        null,
                        null,
                        1L,
                        now,
                        now);

        JsonNode output = mapper.readTree(provider.complete(invocation));
        assertEquals("local", output.path("backend").asText());
        assertEquals("local:echo", output.path("providerRef").asText());
        assertEquals("hello", output.path("echo").asText());
        assertTrue(output.path("text").asText().contains("hello"));
    }

    @Test
    void blocksNonLocalProviderRef() {
        AiModelService models = mock(AiModelService.class);
        ObjectMapper mapper = new ObjectMapper();
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        when(models.findActive("demo.gpt", "demo.app"))
                .thenReturn(
                        Optional.of(
                                new AiModelAccess.Model(
                                        "demo.gpt",
                                        "GPT",
                                        "openai.gpt-4o",
                                        "demo.app",
                                        "ACTIVE",
                                        1L,
                                        now,
                                        now)));
        LocalAiProvider provider = new LocalAiProvider(models, mapper);
        AiModelAccess.Invocation invocation =
                new AiModelAccess.Invocation(
                        "inv_2",
                        "demo.gpt",
                        "demo.app",
                        "{\"prompt\":\"hi\"}",
                        "ACCEPTED",
                        null,
                        null,
                        1L,
                        now,
                        now);

        IllegalStateException error =
                assertThrows(IllegalStateException.class, () -> provider.complete(invocation));
        assertTrue(error.getMessage().contains("BLOCKED"));
    }
}
