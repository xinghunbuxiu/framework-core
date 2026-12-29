package io.framework.event.internal;

import io.framework.api.event.EventBusPublisher;
import jakarta.annotation.PreDestroy;
import java.util.Locale;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class EventBusConfiguration {
    private static final Logger LOG = LoggerFactory.getLogger(EventBusConfiguration.class);
    private EventBusPublisher publisher;

    @Bean
    EventBusPublisher eventBusPublisher(
            @Value("${framework.event.bus.mode:noop}") String mode,
            @Value("${framework.event.bus.bootstrap-servers:}") String bootstrapServers,
            @Value("${framework.event.bus.topic:framework.events}") String topic) {
        BusMode busMode = BusMode.parse(mode);
        this.publisher =
                switch (busMode) {
                    case NOOP -> new NoopEventBusPublisher();
                    case KAFKA -> new KafkaEventBusPublisher(bootstrapServers, topic);
                };
        return this.publisher;
    }

    @PreDestroy
    void closePublisher() {
        if (publisher instanceof AutoCloseable closeable) {
            try {
                closeable.close();
            } catch (Exception exception) {
                LOG.warn("Failed to close event bus publisher", exception);
            }
        }
    }

    private enum BusMode {
        NOOP("noop"),
        KAFKA("kafka");

        private final String wireValue;

        BusMode(String wireValue) {
            this.wireValue = wireValue;
        }

        private static BusMode parse(String value) {
            String normalized =
                    value == null ? NOOP.wireValue : value.trim().toLowerCase(Locale.ROOT);
            for (BusMode mode : values()) {
                if (mode.wireValue.equals(normalized)) return mode;
            }
            throw new IllegalStateException(
                    "framework.event.bus.mode must be noop or kafka, got: " + value);
        }
    }
}
