package io.framework.core.node;

import org.springframework.scheduling.annotation.Scheduled;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
public class NodeRelationExpiryScheduler {
    private final NodeRelationService relations;

    public NodeRelationExpiryScheduler(NodeRelationService relations) {
        this.relations = relations;
    }

    @Scheduled(fixedDelayString = "${framework.relations.expiry-scan-interval:60000}")
    @Transactional
    public void expireDueRelations() {
        relations.expireDueRelations();
    }
}
