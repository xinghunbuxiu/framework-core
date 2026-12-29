package io.framework.api.security;

import java.util.Set;
import java.util.UUID;

/** Framework 自带基础服务的稳定身份，不属于 Studio 普通业务 App。 */
public final class FrameworkBuiltInServices {
    public static final String MCP_APP_CODE = "framework.mcp";
    public static final UUID MCP_APP_NODE_ID =
            UUID.fromString("00000000-0000-4000-8000-00000000000f");
    public static final UUID MCP_INSTANCE_NODE_ID =
            UUID.fromString("00000000-0000-4000-8000-000000000010");
    public static final UUID MCP_SERVICE_IDENTITY_NODE_ID =
            UUID.fromString("00000000-0000-4000-8000-000000000011");

    private static final Set<UUID> RESERVED_NODE_IDS =
            Set.of(MCP_APP_NODE_ID, MCP_INSTANCE_NODE_ID, MCP_SERVICE_IDENTITY_NODE_ID);

    private FrameworkBuiltInServices() {}

    public static boolean isReservedNode(UUID nodeId) {
        return nodeId != null && RESERVED_NODE_IDS.contains(nodeId);
    }
}
