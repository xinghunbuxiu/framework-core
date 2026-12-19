package io.framework.core.event;

import io.framework.api.event.EventBusPublisher;
import jakarta.annotation.PreDestroy;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class EventBusConfiguration {
    private EventBusPublisher publisher;

    @Bean
    EventBusPublisher eventBusPublisher(
        @Value("${framework.event.bus.mode:noop}") String mode,
        @Value("${framework.event.bus.bootstrap-servers:}") String bootstrapServers,
        @Value("${framework.event.bus.topic:framework.events}") String topic
    ) {
        String normalized = mode == null ? "noop" : mode.trim().toLowerCase();
        this.publisher = switch (normalized) {
            case "noop" -> new NoopEventBusPublisher();
            case "kafka" -> new KafkaEventBusPublisher(bootstrapServers, topic);
            default -> throw new IllegalStateException(
                "framework.event.bus.mode must be noop or kafka, got: " + mode);
        };
        return this.publisher;
    }

    @PreDestroy
    void closePublisher() {
        if (publisher instanceof AutoCloseable closeable) {
            try {
                closeable.close();
            } catch (Exception ignored) {
            }
        }
    }
}
