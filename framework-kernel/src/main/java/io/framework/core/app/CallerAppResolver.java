package io.framework.core.app;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.framework.api.app.CallerApp;
import io.framework.api.node.NodeStatus;
import io.framework.core.jooq.Tables;
import io.framework.core.node.PlatformBootstrap;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;
import org.jooq.DSLContext;
import org.jooq.JSONB;
import org.jooq.Record;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

/** 从 ACTIVE SYS/APP Node attributes.appCode 解析可信 CallerApp（ADR-0161）。 */
@Component
public class CallerAppResolver implements io.framework.api.app.CallerAppLookup {
    private static final Pattern APP_CODE =
            Pattern.compile("^[a-z][a-z0-9]*([.][a-z0-9][a-z0-9_-]*)*$");

    private final DSLContext dsl;
    private final ObjectMapper mapper;

    public CallerAppResolver(DSLContext dsl, ObjectMapper mapper) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
        this.mapper = Objects.requireNonNull(mapper, "mapper");
    }

    public CallerApp require(UUID appNodeId) {
        return find(appNodeId)
                .orElseThrow(
                        () ->
                                new ResponseStatusException(
                                        HttpStatus.FORBIDDEN,
                                        "APP Node is missing required attributes.appCode"));
    }

    public Optional<CallerApp> find(UUID appNodeId) {
        if (appNodeId == null) return Optional.empty();
        Record row =
                dsl.select(
                                Tables.FW_NODE.ID,
                                Tables.FW_NODE.TYPE_ID,
                                Tables.FW_NODE.STATUS,
                                Tables.FW_NODE_ATTR.ATTRIBUTES)
                        .from(Tables.FW_NODE)
                        .leftJoin(Tables.FW_NODE_ATTR)
                        .on(Tables.FW_NODE_ATTR.NODE_ID.eq(Tables.FW_NODE.ID))
                        .where(Tables.FW_NODE.ID.eq(appNodeId))
                        .fetchOne();
        if (row == null) return Optional.empty();
        if (!PlatformBootstrap.APP_TYPE_ID.equals(row.get(Tables.FW_NODE.TYPE_ID)))
            return Optional.empty();
        if (!NodeStatus.ACTIVE.code().equals(row.get(Tables.FW_NODE.STATUS)))
            return Optional.empty();
        String appCode = readAppCode(row.get(Tables.FW_NODE_ATTR.ATTRIBUTES));
        if (appCode == null) return Optional.empty();
        return Optional.of(new CallerApp(appNodeId, appCode));
    }

    private String readAppCode(JSONB attributes) {
        if (attributes == null) return null;
        try {
            JsonNode root = mapper.readTree(attributes.data());
            JsonNode code = root.get("appCode");
            if (code == null || !code.isTextual()) return null;
            String value = code.asText().trim();
            if (value.isEmpty() || !APP_CODE.matcher(value).matches()) return null;
            return value;
        } catch (JsonProcessingException exception) {
            return null;
        }
    }
}
