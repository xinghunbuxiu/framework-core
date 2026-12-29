package io.framework.core.node;

import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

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

    @Transactional
    public NodeRelationDtos.RelationView createAndHold(NodeRelationDtos.CreateRequest request,
                                                       CountDownLatch created, CountDownLatch release)
        throws InterruptedException {
        if (!TransactionSynchronizationManager.isActualTransactionActive())
            throw new IllegalStateException("Platform relation mutation requires an active transaction");
        NodeRelationDtos.RelationView relation = relations.createPlatformManaged(request);
        created.countDown();
        if (!release.await(10, TimeUnit.SECONDS))
            throw new IllegalStateException("Timed out waiting to release the relation transaction");
        return relation;
    }

    @Transactional
    public NodeRelationDtos.RelationView createAndSignalStart(NodeRelationDtos.CreateRequest request,
                                                              CountDownLatch entered) {
        if (!TransactionSynchronizationManager.isActualTransactionActive())
            throw new IllegalStateException("Platform relation mutation requires an active transaction");
        entered.countDown();
        return relations.createPlatformManaged(request);
    }
}
