package io.framework.ai.internal;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.framework.api.ai.AiModelAccess;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import org.springframework.stereotype.Component;

/**
 * 本地 AI Provider：仅当 {@code providerRef} 以 {@code local:} 开头时生成可验证输出（ADR-0136）。 不是外部 LLM；非 local 引用
 * fail-closed BLOCKED。
 */
@Component
public class LocalAiProvider {
    public static final String LOCAL_PREFIX = "local:";

    private final AiModelAccess models;
    private final ObjectMapper mapper;

    public LocalAiProvider(AiModelService models, ObjectMapper mapper) {
        this.models = models;
        this.mapper = mapper;
    }

    public String complete(AiModelAccess.Invocation invocation) {
        if (invocation == null) throw new IllegalArgumentException("invocation is required");
        AiModelAccess.Model model =
                models.findActive(invocation.modelId(), invocation.ownerAppCode())
                        .orElseThrow(
                                () ->
                                        new IllegalStateException(
                                                "model inactive: " + invocation.modelId()));
        String providerRef = model.providerRef() == null ? "" : model.providerRef().trim();
        if (!providerRef.startsWith(LOCAL_PREFIX)) {
            throw new IllegalStateException(
                    "No external AI provider configured for providerRef="
                            + providerRef
                            + " (BLOCKED until adapter/credentials exist)");
        }
        JsonNode input;
        try {
            input =
                    mapper.readTree(
                            invocation.inputJson() == null || invocation.inputJson().isBlank()
                                    ? "{}"
                                    : invocation.inputJson());
        } catch (Exception exception) {
            throw new IllegalArgumentException("Invalid inputJson", exception);
        }
        String prompt = firstText(input, "prompt", "text", "q", "message");
        if (prompt == null) prompt = "";
        if (prompt.length() > 4_000) prompt = prompt.substring(0, 4_000);
        ObjectNode output = mapper.createObjectNode();
        output.put("backend", "local");
        output.put("providerRef", providerRef);
        output.put("modelId", model.modelId());
        output.put("generatedAt", OffsetDateTime.now(ZoneOffset.UTC).toString());
        output.put("echo", prompt);
        output.put("text", "local-echo: " + prompt);
        ObjectNode usage = output.putObject("usage");
        usage.put("promptChars", prompt.length());
        usage.put("completionChars", ("local-echo: " + prompt).length());
        return output.toString();
    }

    private static String firstText(JsonNode node, String... fields) {
        for (String field : fields) {
            JsonNode value = node.get(field);
            if (value != null && value.isTextual() && !value.asText().isBlank())
                return value.asText();
        }
        return null;
    }
}
