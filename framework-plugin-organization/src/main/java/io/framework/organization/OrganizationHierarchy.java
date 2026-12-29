package io.framework.organization;

import java.util.Locale;
import java.util.Set;

/** 组织目录层级规则（插件域能力，非 Core Host store）。ADR-0032/0073。 */
public final class OrganizationHierarchy {
    public static final String KIND_MERCHANT = "MERCHANT";
    public static final String KIND_ORGANIZATION = "ORGANIZATION";
    public static final String KIND_STORE = "STORE";
    public static final String KIND_CENTRAL_WAREHOUSE = "CENTRAL_WAREHOUSE";
    public static final String KIND_CENTRAL_KITCHEN = "CENTRAL_KITCHEN";

    private static final Set<String> KINDS =
            Set.of(
                    KIND_MERCHANT,
                    KIND_ORGANIZATION,
                    KIND_STORE,
                    KIND_CENTRAL_WAREHOUSE,
                    KIND_CENTRAL_KITCHEN);

    private OrganizationHierarchy() {}

    public static String requireKind(String unitKind) {
        if (unitKind == null || unitKind.isBlank())
            throw new IllegalArgumentException("unitKind is required");
        String kind = unitKind.trim().toUpperCase(Locale.ROOT);
        if (!KINDS.contains(kind)) throw new IllegalArgumentException("unitKind is invalid");
        return kind;
    }

    /** 根节点 {@code parentKind == null} 时子节点必须为 MERCHANT。 */
    public static void requireHostable(String parentKind, String childKind) {
        String child = requireKind(childKind);
        if (parentKind == null || parentKind.isBlank()) {
            if (!KIND_MERCHANT.equals(child))
                throw new IllegalArgumentException("Root unitKind must be MERCHANT");
            return;
        }
        String parent = requireKind(parentKind);
        boolean allowed =
                switch (parent) {
                    case KIND_MERCHANT ->
                            KIND_MERCHANT.equals(child)
                                    || KIND_ORGANIZATION.equals(child)
                                    || KIND_STORE.equals(child)
                                    || KIND_CENTRAL_WAREHOUSE.equals(child)
                                    || KIND_CENTRAL_KITCHEN.equals(child);
                    case KIND_ORGANIZATION ->
                            KIND_ORGANIZATION.equals(child)
                                    || KIND_STORE.equals(child)
                                    || KIND_CENTRAL_WAREHOUSE.equals(child)
                                    || KIND_CENTRAL_KITCHEN.equals(child);
                    case KIND_STORE, KIND_CENTRAL_WAREHOUSE, KIND_CENTRAL_KITCHEN ->
                            KIND_ORGANIZATION.equals(child);
                    default -> false;
                };
        if (!allowed) throw new IllegalArgumentException(parent + " cannot host " + child);
    }
}
