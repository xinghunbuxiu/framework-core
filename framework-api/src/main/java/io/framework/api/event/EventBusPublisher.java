package io.framework.api.event;

/**
 * Outbox 投递后端：将已接受事件发布到外部总线（Kafka API / Redpanda）或 no-op。
 * Host 实现；事件插件不直接依赖 broker 客户端。
 */
public interface EventBusPublisher {

    /**
     * @throws RuntimeException 发布失败时由 runner 标记 FAILED
     */
    void publish(EventOutboxAccess.OutboxEvent event);
}
