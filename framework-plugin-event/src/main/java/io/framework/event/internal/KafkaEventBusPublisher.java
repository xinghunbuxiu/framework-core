package io.framework.event.internal;

import io.framework.api.event.EventBusPublisher;
import io.framework.api.event.EventOutboxAccess;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Properties;
import java.util.concurrent.TimeUnit;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.header.internals.RecordHeader;
import org.apache.kafka.common.serialization.ByteArraySerializer;
import org.apache.kafka.common.serialization.StringSerializer;

/**
 * Kafka API 兼容总线（含 Redpanda）<strong>仅生产者</strong>投递（ADR-0040/0129）。 不实现 consumer group / offset ack
 * / 重平衡；完整消费路径未交付。
 */
public final class KafkaEventBusPublisher implements EventBusPublisher, AutoCloseable {
    private final String topic;
    private final KafkaProducer<String, byte[]> producer;

    public KafkaEventBusPublisher(String bootstrapServers, String topic) {
        if (bootstrapServers == null || bootstrapServers.isBlank())
            throw new IllegalArgumentException("bootstrapServers is required for kafka event bus");
        if (topic == null || topic.isBlank())
            throw new IllegalArgumentException("topic is required for kafka event bus");
        this.topic = topic.trim();
        Properties properties = new Properties();
        properties.put(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, bootstrapServers.trim());
        properties.put(ProducerConfig.ACKS_CONFIG, "all");
        properties.put(
                ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class.getName());
        properties.put(
                ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, ByteArraySerializer.class.getName());
        properties.put(ProducerConfig.CLIENT_ID_CONFIG, "framework-event-outbox");
        this.producer = new KafkaProducer<>(properties);
    }

    @Override
    public void publish(EventOutboxAccess.OutboxEvent event) {
        byte[] body =
                event.payloadJson() == null
                        ? "{}".getBytes(StandardCharsets.UTF_8)
                        : event.payloadJson().getBytes(StandardCharsets.UTF_8);
        ProducerRecord<String, byte[]> record = new ProducerRecord<>(topic, event.eventId(), body);
        record.headers()
                .add(new RecordHeader("eventId", event.eventId().getBytes(StandardCharsets.UTF_8)));
        record.headers()
                .add(
                        new RecordHeader(
                                "eventTypeId",
                                event.eventTypeId().getBytes(StandardCharsets.UTF_8)));
        record.headers()
                .add(new RecordHeader("frameworkApi", "1.0.0".getBytes(StandardCharsets.UTF_8)));
        try {
            producer.send(record).get(15, TimeUnit.SECONDS);
        } catch (Exception exception) {
            throw new IllegalStateException(
                    "Kafka event bus publish failed for " + event.eventId(), exception);
        }
    }

    @Override
    public void close() {
        producer.close(Duration.ofSeconds(5));
    }
}
