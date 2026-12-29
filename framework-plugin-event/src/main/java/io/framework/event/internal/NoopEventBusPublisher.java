package io.framework.event.internal;

import io.framework.api.event.EventBusPublisher;
import io.framework.api.event.EventOutboxAccess;

/** 默认投递：不连接外部总线（ADR-0040 mode=noop）。 */
public final class NoopEventBusPublisher implements EventBusPublisher {
    @Override
    public void publish(EventOutboxAccess.OutboxEvent event) {
        // intentional no-op
    }
}
