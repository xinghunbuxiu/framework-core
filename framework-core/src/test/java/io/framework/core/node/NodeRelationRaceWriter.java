package io.framework.core.node;

import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Supplies the outer transaction used by trusted platform-managed relation mutation callers. */
public class NodeRelationRaceWriter {
    private final NodeRelationService relations;

    public NodeRelationRaceWriter(NodeRelationService relations) {
        this.relations = relations;
    }

    @Transactional
    public NodeRelationDtos.RelationView create(NodeRelationDtos.CreateRequest request) {
        if (!TransactionSynchronizationManager.isActualTransactionActive())
            throw new IllegalStateException("Platform relation mutation requires an active transaction");
        return relations.createPlatformManaged(request);
    }
}
