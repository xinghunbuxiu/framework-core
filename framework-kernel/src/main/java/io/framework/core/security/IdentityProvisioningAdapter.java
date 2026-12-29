package io.framework.core.security;

import io.framework.api.security.IdentityProvisioning;
import io.framework.core.node.NodeDtos;
import io.framework.core.node.NodeService;
import io.framework.core.node.PlatformBootstrap;
import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
public class IdentityProvisioningAdapter implements IdentityProvisioning {
    private final NodeService nodes;

    public IdentityProvisioningAdapter(NodeService nodes) {
        this.nodes = nodes;
    }

    @Override
    @Transactional
    public UUID createHumanIdentity(String displayName) {
        var pending =
                nodes.create(
                        new NodeDtos.CreateRequest(
                                PlatformBootstrap.HUMAN_IDENTITY_TYPE_ID,
                                PlatformBootstrap.PLATFORM_NODE_ID,
                                PlatformBootstrap.PLATFORM_NODE_ID,
                                displayName,
                                "Framework human identity"));
        return nodes.activatePending(pending.id(), pending.revision()).id();
    }
}
