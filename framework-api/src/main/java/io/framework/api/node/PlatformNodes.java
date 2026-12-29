package io.framework.api.node;

import java.util.UUID;

/** Stable reserved platform Node and NodeType identities. */
public final class PlatformNodes {
    public static final UUID PLATFORM_TYPE_ID =
            UUID.fromString("00000000-0000-4000-8000-000000000001");
    public static final UUID PLATFORM_NODE_ID =
            UUID.fromString("00000000-0000-4000-8000-000000000002");
    public static final UUID APP_TYPE_ID = UUID.fromString("00000000-0000-4000-8000-000000000003");
    public static final UUID APP_INSTANCE_TYPE_ID =
            UUID.fromString("00000000-0000-4000-8000-000000000004");
    public static final UUID SERVICE_IDENTITY_TYPE_ID =
            UUID.fromString("00000000-0000-4000-8000-000000000005");
    public static final UUID HUMAN_IDENTITY_TYPE_ID =
            UUID.fromString("00000000-0000-4000-8000-000000000006");
    public static final UUID AUTH_ROLE_TYPE_ID =
            UUID.fromString("00000000-0000-4000-8000-000000000007");
    public static final UUID PLATFORM_ADMINISTRATOR_ROLE_ID =
            UUID.fromString("00000000-0000-4000-8000-000000000008");
    public static final UUID AUTH_TYPE_ID = UUID.fromString("00000000-0000-4000-8000-000000000009");
    public static final UUID AUTH_NODE_ID = UUID.fromString("00000000-0000-4000-8000-00000000000a");
    public static final UUID PLUGIN_TYPE_ID =
            UUID.fromString("00000000-0000-4000-8000-00000000000b");
    public static final UUID PLUGIN_NODE_ID =
            UUID.fromString("00000000-0000-4000-8000-00000000000c");
    public static final UUID SECRET_TYPE_ID =
            UUID.fromString("00000000-0000-4000-8000-00000000000d");
    public static final UUID SECRET_NODE_ID =
            UUID.fromString("00000000-0000-4000-8000-00000000000e");

    private PlatformNodes() {}
}
