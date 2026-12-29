package io.framework.organization.internal;

import java.util.Locale;
import java.util.Set;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/** 组织目录 Host store 协议编码（层级规则在组织插件内）。 */
public final class OrganizationCodes {
    public static final String KIND_MERCHANT = "MERCHANT";
    public static final String KIND_ORGANIZATION = "ORGANIZATION";
    public static final String KIND_STORE = "STORE";
    public static final String KIND_CENTRAL_WAREHOUSE = "CENTRAL_WAREHOUSE";
    public static final String KIND_CENTRAL_KITCHEN = "CENTRAL_KITCHEN";
    public static final String STATUS_ACTIVE = "ACTIVE";
    public static final String STATUS_DISABLED = "DISABLED";

    public static final String SCOPE_SELF_UNIT = "SELF_UNIT";
    public static final String SCOPE_UNIT_SUBTREE = "UNIT_SUBTREE";
    public static final String SCOPE_UNIT_LIST = "UNIT_LIST";

    /** Core {@code fw_node_relation} type for org parent materialization (ADR-0074). */
    public static final String RELATION_CONTAINS = "CONTAINS";

    public static final Set<String> KINDS =
            Set.of(
                    KIND_MERCHANT,
                    KIND_ORGANIZATION,
                    KIND_STORE,
                    KIND_CENTRAL_WAREHOUSE,
                    KIND_CENTRAL_KITCHEN);

    public static final Set<String> SCOPE_KINDS =
            Set.of(SCOPE_SELF_UNIT, SCOPE_UNIT_SUBTREE, SCOPE_UNIT_LIST);

    private OrganizationCodes() {}

    public static String requireKind(String unitKind) {
        if (unitKind == null || unitKind.isBlank())
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "unitKind is required");
        String kind = unitKind.trim().toUpperCase(Locale.ROOT);
        if (!KINDS.contains(kind))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "unitKind is invalid");
        return kind;
    }

    public static String requireScopeKind(String scopeKind) {
        if (scopeKind == null || scopeKind.isBlank())
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "scopeKind is required");
        String kind = scopeKind.trim().toUpperCase(Locale.ROOT);
        if (!SCOPE_KINDS.contains(kind))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "scopeKind is invalid");
        return kind;
    }
}
