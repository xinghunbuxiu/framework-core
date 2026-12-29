package io.framework.integration.internal;

import io.framework.api.integration.IntegrationConnectionAccess;
import io.framework.api.integration.IntegrationConnectionLookup;
import java.util.Objects;
import java.util.Optional;
import org.springframework.stereotype.Service;

/** 只读 Connection 查询实现（ADR-0160）；委托持久 Connection store。 */
@Service
public class IntegrationConnectionLookupService implements IntegrationConnectionLookup {
    private final IntegrationConnectionService connections;

    public IntegrationConnectionLookupService(IntegrationConnectionService connections) {
        this.connections = Objects.requireNonNull(connections, "connections");
    }

    @Override
    public Optional<ConnectionSnapshot> findActive(String connectionId) {
        return connections.findActive(connectionId).map(this::toSnapshot);
    }

    @Override
    public Optional<ConnectionSnapshot> findActive(String connectionId, String ownerAppCode) {
        return connections.findActive(connectionId, ownerAppCode).map(this::toSnapshot);
    }

    private ConnectionSnapshot toSnapshot(IntegrationConnectionAccess.Connection connection) {
        return new ConnectionSnapshot(
                connection.connectionId(),
                connection.connectorId(),
                connection.displayName(),
                connection.secretRef(),
                connection.ownerAppCode(),
                connection.configJson(),
                connection.status());
    }
}
