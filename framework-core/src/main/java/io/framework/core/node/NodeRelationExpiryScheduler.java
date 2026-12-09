package io.framework.core.node;

import org.springframework.scheduling.annotation.Scheduled;

import java.time.Clock;
import java.time.OffsetDateTime;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
public class NodeRelationExpiryScheduler {
    private final NodeRelationRepository relations;
    private final Clock clock;

    public NodeRelationExpiryScheduler(NodeRelationRepository relations, Clock clock) {
        this.relations = relations;
        this.clock = clock;
    }

    @Scheduled(fixedDelayString = "${framework.relations.expiry-scan-interval:60000}")
    @Transactional
    public void expireDueRelations() {
        relations.expireDue(OffsetDateTime.now(clock));
    }
}
