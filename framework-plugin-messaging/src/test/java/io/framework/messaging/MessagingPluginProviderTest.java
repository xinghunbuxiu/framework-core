package io.framework.messaging;

import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import io.framework.api.messaging.MessagingChannelAccess;
import io.framework.api.plugin.NodeContribution;
import io.framework.api.plugin.PluginContext;
import io.framework.api.security.AuthenticatedContext;
import org.junit.jupiter.api.Test;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MessagingPluginProviderTest {
    private final MessagingPluginProvider provider = new MessagingPluginProvider();
    private final InMemoryChannels channels = new InMemoryChannels();
    private final PluginContext context = new PluginContext() {
        @Override
        @SuppressWarnings("unchecked")
        public <T> T service(String serviceId, Class<T> serviceContract) {
            if (MessagingPluginProvider.SERVICE_CHANNEL.equals(serviceId))
                return (T) channels;
            throw new IllegalStateException("unexpected " + serviceId);
        }

        @Override public Map<String, String> configuration() { return Map.of(); }
    };
    private final AuthenticatedContext auth = new AuthenticatedContext(null, null, null, Map.of());

    @Test
    void contributesChannelNode() {
        Map<String, NodeContribution> byKey = provider.contribute(context).stream()
            .collect(Collectors.toMap(NodeContribution::contributionKey, Function.identity()));
        assertEquals(1, byKey.size());
        Map<String, ?> handlers = byKey.get(MessagingPluginProvider.CHANNEL_CONTRIBUTION_KEY).handlers();
        assertTrue(handlers.containsKey(MessagingPluginProvider.ACTION_CHANNEL_CREATE));
        assertTrue(handlers.containsKey(MessagingPluginProvider.ACTION_CHANNEL_UPDATE));
        assertTrue(handlers.containsKey(MessagingPluginProvider.ACTION_MESSAGE_SEND));
        assertTrue(handlers.containsKey(MessagingPluginProvider.ACTION_MESSAGE_GET));
    }

    @Test
    void createsListsUpdatesAndDisablesChannels() {
        var handlers = provider.contribute(context).iterator().next().handlers();
        var created = handlers.get(MessagingPluginProvider.ACTION_CHANNEL_CREATE)
            .handle(JsonNodeFactory.instance.objectNode()
                .put("channelId", "demo.email")
                .put("channelKind", "EMAIL")
                .put("displayName", "Demo email"), auth);
        assertEquals("ACTIVE", created.path("status").asText());
        assertEquals("EMAIL", created.path("channelKind").asText());

        var listed = handlers.get(MessagingPluginProvider.ACTION_CHANNEL_LIST)
            .handle(JsonNodeFactory.instance.objectNode(), auth);
        assertEquals(1, listed.path("items").size());

        var updated = handlers.get(MessagingPluginProvider.ACTION_CHANNEL_UPDATE)
            .handle(JsonNodeFactory.instance.objectNode()
                .put("channelId", "demo.email")
                .put("displayName", "Demo email v2")
                .put("expectedRevision", 1), auth);
        assertEquals("Demo email v2", updated.path("displayName").asText());
        assertEquals("EMAIL", updated.path("channelKind").asText());
        assertEquals(2, updated.path("revision").asLong());

        var disabled = handlers.get(MessagingPluginProvider.ACTION_CHANNEL_DISABLE)
            .handle(JsonNodeFactory.instance.objectNode()
                .put("channelId", "demo.email")
                .put("expectedRevision", 2), auth);
        assertEquals("DISABLED", disabled.path("status").asText());
        assertEquals(0, handlers.get(MessagingPluginProvider.ACTION_CHANNEL_LIST)
            .handle(JsonNodeFactory.instance.objectNode(), auth).path("items").size());
        assertFalse(handlers.get(MessagingPluginProvider.ACTION_CHANNEL_GET)
            .handle(JsonNodeFactory.instance.objectNode().put("channelId", "missing"), auth)
            .path("found").asBoolean());
    }

    @Test
    void sendsAndGetsAcceptedMessages() {
        var handlers = provider.contribute(context).iterator().next().handlers();
        handlers.get(MessagingPluginProvider.ACTION_CHANNEL_CREATE)
            .handle(JsonNodeFactory.instance.objectNode()
                .put("channelId", "demo.email")
                .put("channelKind", "EMAIL")
                .put("displayName", "Demo email"), auth);

        var sent = handlers.get(MessagingPluginProvider.ACTION_MESSAGE_SEND)
            .handle(JsonNodeFactory.instance.objectNode()
                .put("messageId", "msg_001")
                .put("channelId", "demo.email")
                .put("recipientRef", "user:42")
                .put("subject", "Hello")
                .set("body", JsonNodeFactory.instance.objectNode().put("text", "hi")), auth);
        assertTrue(sent.path("accepted").asBoolean());
        assertEquals("msg_001", sent.path("messageId").asText());
        assertEquals("ACCEPTED", sent.path("status").asText());

        var got = handlers.get(MessagingPluginProvider.ACTION_MESSAGE_GET)
            .handle(JsonNodeFactory.instance.objectNode().put("messageId", "msg_001"), auth);
        assertTrue(got.path("found").asBoolean());
        assertEquals("user:42", got.path("recipientRef").asText());
        assertEquals("Hello", got.path("subject").asText());
        assertTrue(got.path("bodyJson").asText().contains("\"text\""));

        assertFalse(handlers.get(MessagingPluginProvider.ACTION_MESSAGE_GET)
            .handle(JsonNodeFactory.instance.objectNode().put("messageId", "missing"), auth)
            .path("found").asBoolean());
    }

    @Test
    void rejectsSendOnInactiveChannel() {
        var handlers = provider.contribute(context).iterator().next().handlers();
        handlers.get(MessagingPluginProvider.ACTION_CHANNEL_CREATE)
            .handle(JsonNodeFactory.instance.objectNode()
                .put("channelId", "demo.sms")
                .put("channelKind", "SMS")
                .put("displayName", "Demo SMS"), auth);
        handlers.get(MessagingPluginProvider.ACTION_CHANNEL_DISABLE)
            .handle(JsonNodeFactory.instance.objectNode()
                .put("channelId", "demo.sms")
                .put("expectedRevision", 1), auth);

        assertThrows(IllegalArgumentException.class, () ->
            handlers.get(MessagingPluginProvider.ACTION_MESSAGE_SEND)
                .handle(JsonNodeFactory.instance.objectNode()
                    .put("channelId", "demo.sms")
                    .put("recipientRef", "user:1"), auth));
    }

    private static final class InMemoryChannels implements MessagingChannelAccess {
        private final ConcurrentHashMap<String, Channel> rows = new ConcurrentHashMap<>();
        private final ConcurrentHashMap<String, Message> messages = new ConcurrentHashMap<>();

        @Override
        public Channel create(String channelId, String channelKind, String displayName) {
            Channel channel = new Channel(channelId, channelKind, displayName, "ACTIVE", 1L,
                OffsetDateTime.now(), OffsetDateTime.now());
            rows.put(channelId, channel);
            return channel;
        }

        @Override
        public Channel update(String channelId, String displayName, long expectedRevision) {
            Channel current = rows.get(channelId);
            if (current == null || current.revision() != expectedRevision
                || !"ACTIVE".equals(current.status()))
                throw new IllegalStateException("Channel revision conflict");
            Channel next = new Channel(current.channelId(), current.channelKind(), displayName,
                "ACTIVE", expectedRevision + 1, current.createdAt(), OffsetDateTime.now());
            rows.put(channelId, next);
            return next;
        }

        @Override
        public Channel disable(String channelId, long expectedRevision) {
            Channel current = rows.get(channelId);
            Channel next = new Channel(current.channelId(), current.channelKind(), current.displayName(),
                "DISABLED", expectedRevision + 1, current.createdAt(), OffsetDateTime.now());
            rows.put(channelId, next);
            return next;
        }

        @Override
        public List<Channel> listActive() {
            return rows.values().stream().filter(channel -> "ACTIVE".equals(channel.status())).toList();
        }

        @Override
        public Optional<Channel> find(String channelId) {
            return Optional.ofNullable(rows.get(channelId));
        }

        @Override
        public Optional<Channel> findActive(String channelId) {
            return find(channelId).filter(channel -> "ACTIVE".equals(channel.status()));
        }

        @Override
        public Message appendAccepted(
            String messageId,
            String channelId,
            String recipientRef,
            String subject,
            String bodyJson
        ) {
            Message message = new Message(
                messageId, channelId, recipientRef, subject, bodyJson, "ACCEPTED", 1L,
                OffsetDateTime.now(), OffsetDateTime.now());
            messages.put(messageId, message);
            return message;
        }

        @Override
        public Optional<Message> findMessage(String messageId) {
            return Optional.ofNullable(messages.get(messageId));
        }

        @Override
        public List<Message> listAccepted(int limit) {
            return messages.values().stream()
                .filter(message -> "ACCEPTED".equals(message.status()))
                .limit(limit)
                .toList();
        }

        @Override
        public Message markDelivered(String messageId, long expectedRevision) {
            return transition(messageId, expectedRevision, "DELIVERED");
        }

        @Override
        public Message markFailed(String messageId, long expectedRevision) {
            return transition(messageId, expectedRevision, "FAILED");
        }

        private Message transition(String messageId, long expectedRevision, String status) {
            Message current = messages.get(messageId);
            Message next = new Message(current.messageId(), current.channelId(), current.recipientRef(),
                current.subject(), current.bodyJson(), status, expectedRevision + 1,
                current.createdAt(), OffsetDateTime.now());
            messages.put(messageId, next);
            return next;
        }
    }
}
