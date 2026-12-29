package io.framework.messaging;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import io.framework.api.app.AppScope;
import io.framework.api.app.CallerApps;
import io.framework.api.messaging.MessagingChannelAccess;
import io.framework.api.plugin.NodeContribution;
import io.framework.api.plugin.PluginContext;
import io.framework.api.security.AuthenticatedContext;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class MessagingPluginProviderTest {
    private final MessagingPluginProvider provider = new MessagingPluginProvider();
    private final InMemoryChannels channels = new InMemoryChannels();
    private final PluginContext context =
            new PluginContext() {
                @Override
                @SuppressWarnings("unchecked")
                public <T> T service(String serviceId, Class<T> serviceContract) {
                    if (MessagingPluginProvider.SERVICE_CHANNEL.equals(serviceId))
                        return (T) channels;
                    throw new IllegalStateException("unexpected " + serviceId);
                }

                @Override
                public Map<String, String> configuration() {
                    return Map.of();
                }
            };
    private static final String OWNER = "demo.app";
    private final AuthenticatedContext auth =
            new AuthenticatedContext(
                    null,
                    null,
                    null,
                    Map.of(
                            CallerApps.ATTR_APP_NODE_ID,
                            UUID.fromString("00000000-0000-4000-8000-000000000222").toString(),
                            CallerApps.ATTR_APP_CODE,
                            OWNER));

    @BeforeEach
    void enterAppScope() {
        AppScope.enter(auth);
    }

    @AfterEach
    void clearAppScope() {
        AppScope.clear();
    }

    @Test
    void contributesChannelNode() {
        Map<String, NodeContribution> byKey =
                provider.contribute(context).stream()
                        .collect(
                                Collectors.toMap(
                                        NodeContribution::contributionKey, Function.identity()));
        Map<?, ?> handlers = byKey.get(MessagingPluginProvider.CHANNEL_CONTRIBUTION_KEY).handlers();
        assertTrue(handlers.containsKey(MessagingPluginProvider.ACTION_CHANNEL_CREATE));
        assertTrue(handlers.containsKey(MessagingPluginProvider.ACTION_CHANNEL_UPDATE));
        assertTrue(handlers.containsKey(MessagingPluginProvider.ACTION_MESSAGE_SEND));
        assertTrue(handlers.containsKey(MessagingPluginProvider.ACTION_MESSAGE_GET));
        assertTrue(handlers.containsKey(MessagingPluginProvider.ACTION_MESSAGE_RECEIPTS));
        assertTrue(handlers.containsKey(MessagingPluginProvider.ACTION_INBOX_LIST));
    }

    @Test
    void createsListsUpdatesAndDisablesChannels() {
        var handlers = provider.contribute(context).iterator().next().handlers();
        var created =
                handlers.get(MessagingPluginProvider.ACTION_CHANNEL_CREATE)
                        .handle(
                                JsonNodeFactory.instance
                                        .objectNode()
                                        .put("channelId", "demo.email")
                                        .put("channelKind", "EMAIL")
                                        .put("displayName", "Email"),
                                auth);
        assertEquals("ACTIVE", created.path("status").asText());

        var listed =
                handlers.get(MessagingPluginProvider.ACTION_CHANNEL_LIST)
                        .handle(JsonNodeFactory.instance.objectNode(), auth);
        assertEquals(1, listed.path("items").size());

        var updated =
                handlers.get(MessagingPluginProvider.ACTION_CHANNEL_UPDATE)
                        .handle(
                                JsonNodeFactory.instance
                                        .objectNode()
                                        .put("channelId", "demo.email")
                                        .put("displayName", "Email v2")
                                        .put("expectedRevision", 1),
                                auth);
        assertEquals("Email v2", updated.path("displayName").asText());
        assertEquals(2, updated.path("revision").asLong());

        var disabled =
                handlers.get(MessagingPluginProvider.ACTION_CHANNEL_DISABLE)
                        .handle(
                                JsonNodeFactory.instance
                                        .objectNode()
                                        .put("channelId", "demo.email")
                                        .put("expectedRevision", 2),
                                auth);
        assertEquals("DISABLED", disabled.path("status").asText());
        assertEquals(
                0,
                handlers.get(MessagingPluginProvider.ACTION_CHANNEL_LIST)
                        .handle(JsonNodeFactory.instance.objectNode(), auth)
                        .path("items")
                        .size());
        assertFalse(
                handlers.get(MessagingPluginProvider.ACTION_CHANNEL_GET)
                        .handle(
                                JsonNodeFactory.instance.objectNode().put("channelId", "missing"),
                                auth)
                        .path("found")
                        .asBoolean());
    }

    @Test
    void acceptsMessageSendAndGet() {
        var handlers = provider.contribute(context).iterator().next().handlers();
        handlers.get(MessagingPluginProvider.ACTION_CHANNEL_CREATE)
                .handle(
                        JsonNodeFactory.instance
                                .objectNode()
                                .put("channelId", "demo.email")
                                .put("channelKind", "EMAIL")
                                .put("displayName", "Email"),
                        auth);
        var sent =
                handlers.get(MessagingPluginProvider.ACTION_MESSAGE_SEND)
                        .handle(
                                JsonNodeFactory.instance
                                        .objectNode()
                                        .put("messageId", "msg_1")
                                        .put("channelId", "demo.email")
                                        .put("recipientRef", "user:1")
                                        .put("subject", "Hello")
                                        .set(
                                                "body",
                                                JsonNodeFactory.instance
                                                        .objectNode()
                                                        .put("text", "hi")),
                                auth);
        assertTrue(sent.path("accepted").asBoolean());
        assertEquals("ACCEPTED", sent.path("status").asText());

        var got =
                handlers.get(MessagingPluginProvider.ACTION_MESSAGE_GET)
                        .handle(
                                JsonNodeFactory.instance.objectNode().put("messageId", "msg_1"),
                                auth);
        assertTrue(got.path("found").asBoolean());
        assertEquals("user:1", got.path("recipientRef").asText());
        assertFalse(
                handlers.get(MessagingPluginProvider.ACTION_MESSAGE_GET)
                        .handle(
                                JsonNodeFactory.instance.objectNode().put("messageId", "missing"),
                                auth)
                        .path("found")
                        .asBoolean());
    }

    @Test
    void listsFailedMessagesAndReplaysToAccepted() {
        var handlers = provider.contribute(context).iterator().next().handlers();
        handlers.get(MessagingPluginProvider.ACTION_CHANNEL_CREATE)
                .handle(
                        JsonNodeFactory.instance
                                .objectNode()
                                .put("channelId", "demo.inapp")
                                .put("channelKind", "IN_APP")
                                .put("displayName", "InApp"),
                        auth);
        handlers.get(MessagingPluginProvider.ACTION_MESSAGE_SEND)
                .handle(
                        JsonNodeFactory.instance
                                .objectNode()
                                .put("messageId", "msg_dead")
                                .put("channelId", "demo.inapp")
                                .put("recipientRef", "user:dead"),
                        auth);
        channels.markFailed("msg_dead", OWNER, 1L, "blocked");
        var failed =
                handlers.get(MessagingPluginProvider.ACTION_MESSAGE_LIST_FAILED)
                        .handle(JsonNodeFactory.instance.objectNode().put("limit", 10), auth);
        assertEquals(1, failed.path("items").size());
        assertEquals("FAILED", failed.path("items").get(0).path("status").asText());
        var replayed =
                handlers.get(MessagingPluginProvider.ACTION_MESSAGE_REPLAY)
                        .handle(
                                JsonNodeFactory.instance
                                        .objectNode()
                                        .put("messageId", "msg_dead")
                                        .put("expectedRevision", 2),
                                auth);
        assertTrue(replayed.path("found").asBoolean());
        assertEquals("ACCEPTED", replayed.path("status").asText());
    }

    @Test
    void rejectsSendToDisabledChannel() {
        var handlers = provider.contribute(context).iterator().next().handlers();
        handlers.get(MessagingPluginProvider.ACTION_CHANNEL_CREATE)
                .handle(
                        JsonNodeFactory.instance
                                .objectNode()
                                .put("channelId", "demo.email")
                                .put("channelKind", "EMAIL")
                                .put("displayName", "Email"),
                        auth);
        handlers.get(MessagingPluginProvider.ACTION_CHANNEL_DISABLE)
                .handle(
                        JsonNodeFactory.instance
                                .objectNode()
                                .put("channelId", "demo.email")
                                .put("expectedRevision", 1),
                        auth);
        assertThrows(
                IllegalArgumentException.class,
                () ->
                        handlers.get(MessagingPluginProvider.ACTION_MESSAGE_SEND)
                                .handle(
                                        JsonNodeFactory.instance
                                                .objectNode()
                                                .put("channelId", "demo.email")
                                                .put("recipientRef", "user:1"),
                                        auth));
    }

    @Test
    void listsInboxAndReceipts() {
        var handlers = provider.contribute(context).iterator().next().handlers();
        handlers.get(MessagingPluginProvider.ACTION_CHANNEL_CREATE)
                .handle(
                        JsonNodeFactory.instance
                                .objectNode()
                                .put("channelId", "demo.inapp")
                                .put("channelKind", "IN_APP")
                                .put("displayName", "InApp"),
                        auth);
        handlers.get(MessagingPluginProvider.ACTION_MESSAGE_SEND)
                .handle(
                        JsonNodeFactory.instance
                                .objectNode()
                                .put("messageId", "msg_inbox")
                                .put("channelId", "demo.inapp")
                                .put("recipientRef", "user:9")
                                .put("subject", "Ping"),
                        auth);
        channels.appendInbox("inbox_1", "msg_inbox", OWNER, "user:9", "Ping", "{}");
        channels.appendReceipt(
                "rcpt_1", "msg_inbox", OWNER, "in_app", "DELIVERED", "inapp_msg_inbox", null);
        var inbox =
                handlers.get(MessagingPluginProvider.ACTION_INBOX_LIST)
                        .handle(
                                JsonNodeFactory.instance
                                        .objectNode()
                                        .put("recipientRef", "user:9")
                                        .put("limit", 10),
                                auth);
        assertEquals(1, inbox.path("items").size());
        var receipts =
                handlers.get(MessagingPluginProvider.ACTION_MESSAGE_RECEIPTS)
                        .handle(
                                JsonNodeFactory.instance
                                        .objectNode()
                                        .put("messageId", "msg_inbox")
                                        .put("limit", 10),
                                auth);
        assertEquals(1, receipts.path("items").size());
        assertEquals("DELIVERED", receipts.path("items").get(0).path("outcome").asText());
    }

    private static final class InMemoryChannels implements MessagingChannelAccess {
        private final ConcurrentHashMap<String, Channel> rows = new ConcurrentHashMap<>();
        private final ConcurrentHashMap<String, Message> messages = new ConcurrentHashMap<>();
        private final List<InboxItem> inbox = new ArrayList<>();
        private final List<Receipt> receipts = new ArrayList<>();

        private static String channelKey(String ownerAppCode, String channelId) {
            return ownerAppCode + "\0" + channelId;
        }

        private static String messageKey(String ownerAppCode, String messageId) {
            return ownerAppCode + "\0" + messageId;
        }

        private static String owner(String ownerAppCode) {
            return AppScope.resolveOwnerAppCode(ownerAppCode);
        }

        private static String ownerFilter(String ownerAppCode) {
            if (AppScope.isBound()) return AppScope.resolveOwnerAppCode(ownerAppCode);
            return ownerAppCode == null || ownerAppCode.isBlank() ? null : ownerAppCode.trim();
        }

        @Override
        public Channel create(
                String channelId, String channelKind, String displayName, String ownerAppCode) {
            String resolved = owner(ownerAppCode);
            Channel channel =
                    new Channel(
                            channelId,
                            channelKind,
                            displayName,
                            resolved,
                            "ACTIVE",
                            1L,
                            OffsetDateTime.now(ZoneOffset.UTC),
                            OffsetDateTime.now(ZoneOffset.UTC));
            rows.put(channelKey(resolved, channelId), channel);
            return channel;
        }

        @Override
        public Channel update(
                String channelId, String displayName, long expectedRevision, String ownerAppCode) {
            String resolved = owner(ownerAppCode);
            Channel current = requireOwnedChannel(channelId, resolved);
            if (current.revision() != expectedRevision || !"ACTIVE".equals(current.status()))
                throw new IllegalStateException("Channel revision conflict");
            Channel next =
                    new Channel(
                            current.channelId(),
                            current.channelKind(),
                            displayName,
                            current.ownerAppCode(),
                            "ACTIVE",
                            expectedRevision + 1,
                            current.createdAt(),
                            OffsetDateTime.now(ZoneOffset.UTC));
            rows.put(channelKey(resolved, channelId), next);
            return next;
        }

        @Override
        public Channel disable(String channelId, long expectedRevision, String ownerAppCode) {
            String resolved = owner(ownerAppCode);
            Channel current = requireOwnedChannel(channelId, resolved);
            Channel next =
                    new Channel(
                            current.channelId(),
                            current.channelKind(),
                            current.displayName(),
                            current.ownerAppCode(),
                            "DISABLED",
                            expectedRevision + 1,
                            current.createdAt(),
                            OffsetDateTime.now(ZoneOffset.UTC));
            rows.put(channelKey(resolved, channelId), next);
            return next;
        }

        @Override
        public List<Channel> listActive(String ownerAppCode) {
            String filter = ownerFilter(ownerAppCode);
            return rows.values().stream()
                    .filter(channel -> "ACTIVE".equals(channel.status()))
                    .filter(channel -> filter == null || filter.equals(channel.ownerAppCode()))
                    .toList();
        }

        @Override
        public Optional<Channel> find(String channelId, String ownerAppCode) {
            return Optional.ofNullable(rows.get(channelKey(owner(ownerAppCode), channelId)));
        }

        @Override
        public Optional<Channel> findActive(String channelId, String ownerAppCode) {
            return find(channelId, ownerAppCode)
                    .filter(channel -> "ACTIVE".equals(channel.status()));
        }

        @Override
        public Optional<Channel> findActive(String channelId) {
            List<Channel> matches =
                    rows.values().stream()
                            .filter(channel -> channelId.equals(channel.channelId()))
                            .filter(channel -> "ACTIVE".equals(channel.status()))
                            .toList();
            return matches.size() == 1 ? Optional.of(matches.get(0)) : Optional.empty();
        }

        @Override
        public Message appendAccepted(
                String messageId,
                String channelId,
                String ownerAppCode,
                String recipientRef,
                String subject,
                String bodyJson) {
            if (recipientRef == null || !recipientRef.matches("^[a-z][a-z0-9_]*:[^\\s]{1,180}$"))
                throw new IllegalArgumentException(
                        "recipientRef must be scheme:value (e.g. user:alice, email:a@b.c)");
            String resolved = owner(ownerAppCode);
            Message message =
                    new Message(
                            messageId,
                            channelId,
                            resolved,
                            recipientRef,
                            subject,
                            bodyJson,
                            "ACCEPTED",
                            null,
                            null,
                            null,
                            null,
                            1L,
                            OffsetDateTime.now(ZoneOffset.UTC),
                            OffsetDateTime.now(ZoneOffset.UTC));
            messages.put(messageKey(resolved, messageId), message);
            return message;
        }

        @Override
        public Optional<Message> findMessage(String messageId, String ownerAppCode) {
            return Optional.ofNullable(messages.get(messageKey(owner(ownerAppCode), messageId)));
        }

        @Override
        public List<Message> listAccepted(int limit) {
            return messages.values().stream()
                    .filter(message -> "ACCEPTED".equals(message.status()))
                    .limit(limit)
                    .toList();
        }

        @Override
        public List<Message> listFailedOrUnknown(String ownerAppCode, int limit) {
            String resolved = owner(ownerAppCode);
            return messages.values().stream()
                    .filter(message -> resolved.equals(message.ownerAppCode()))
                    .filter(
                            message ->
                                    "FAILED".equals(message.status())
                                            || "UNKNOWN".equals(message.status()))
                    .limit(limit)
                    .toList();
        }

        @Override
        public Message replayFailedOrUnknown(
                String messageId, String ownerAppCode, long expectedRevision) {
            String resolved = owner(ownerAppCode);
            Message current = requireOwnedMessage(messageId, resolved);
            if (current.revision() != expectedRevision
                    || (!"FAILED".equals(current.status()) && !"UNKNOWN".equals(current.status())))
                throw new IllegalStateException("Message revision conflict");
            Message next =
                    new Message(
                            current.messageId(),
                            current.channelId(),
                            current.ownerAppCode(),
                            current.recipientRef(),
                            current.subject(),
                            current.bodyJson(),
                            "ACCEPTED",
                            null,
                            null,
                            null,
                            null,
                            expectedRevision + 1,
                            current.createdAt(),
                            OffsetDateTime.now(ZoneOffset.UTC));
            messages.put(messageKey(resolved, messageId), next);
            return next;
        }

        @Override
        public Optional<Message> claimSending(
                String messageId,
                String ownerAppCode,
                long expectedRevision,
                OffsetDateTime now,
                int leaseSeconds) {
            String resolved = owner(ownerAppCode);
            Message current = messages.get(messageKey(resolved, messageId));
            if (current == null
                    || current.revision() != expectedRevision
                    || !"ACCEPTED".equals(current.status())) return Optional.empty();
            Message next =
                    copy(
                            current,
                            "SENDING",
                            expectedRevision + 1,
                            now.plusSeconds(leaseSeconds),
                            current.providerRef(),
                            current.providerMessageId(),
                            current.lastError());
            messages.put(messageKey(resolved, messageId), next);
            return Optional.of(next);
        }

        @Override
        public Message markSent(
                String messageId,
                String ownerAppCode,
                long expectedRevision,
                String providerRef,
                String providerMessageId) {
            return finish(
                    messageId,
                    ownerAppCode,
                    expectedRevision,
                    "SENT",
                    providerRef,
                    providerMessageId,
                    null);
        }

        @Override
        public Message markDelivered(
                String messageId,
                String ownerAppCode,
                long expectedRevision,
                String providerRef,
                String providerMessageId) {
            return finish(
                    messageId,
                    ownerAppCode,
                    expectedRevision,
                    "DELIVERED",
                    providerRef,
                    providerMessageId,
                    null);
        }

        @Override
        public Message markFailed(
                String messageId, String ownerAppCode, long expectedRevision, String error) {
            return finish(messageId, ownerAppCode, expectedRevision, "FAILED", "none", null, error);
        }

        @Override
        public Message markUnknown(
                String messageId,
                String ownerAppCode,
                long expectedRevision,
                String providerRef,
                String providerMessageId,
                String error) {
            return finish(
                    messageId,
                    ownerAppCode,
                    expectedRevision,
                    "UNKNOWN",
                    providerRef,
                    providerMessageId,
                    error);
        }

        @Override
        public InboxItem appendInbox(
                String inboxId,
                String messageId,
                String ownerAppCode,
                String recipientRef,
                String subject,
                String bodyJson) {
            String resolved = owner(ownerAppCode);
            InboxItem item =
                    new InboxItem(
                            inboxId,
                            messageId,
                            resolved,
                            recipientRef,
                            subject,
                            bodyJson,
                            OffsetDateTime.now(ZoneOffset.UTC));
            inbox.add(item);
            return item;
        }

        @Override
        public List<InboxItem> listInbox(String recipientRef, String ownerAppCode, int limit) {
            String resolved = owner(ownerAppCode);
            return inbox.stream()
                    .filter(item -> resolved.equals(item.ownerAppCode()))
                    .filter(item -> item.recipientRef().equals(recipientRef))
                    .limit(limit)
                    .toList();
        }

        @Override
        public Receipt appendReceipt(
                String receiptId,
                String messageId,
                String ownerAppCode,
                String providerRef,
                String outcome,
                String providerMessageId,
                String rawPayloadJson) {
            String resolved = owner(ownerAppCode);
            Receipt receipt =
                    new Receipt(
                            receiptId,
                            messageId,
                            resolved,
                            providerRef,
                            outcome,
                            providerMessageId,
                            rawPayloadJson,
                            OffsetDateTime.now(ZoneOffset.UTC));
            receipts.add(receipt);
            return receipt;
        }

        @Override
        public List<Receipt> listReceipts(String messageId, String ownerAppCode, int limit) {
            String resolved = owner(ownerAppCode);
            return receipts.stream()
                    .filter(receipt -> resolved.equals(receipt.ownerAppCode()))
                    .filter(receipt -> receipt.messageId().equals(messageId))
                    .limit(limit)
                    .toList();
        }

        private Channel requireOwnedChannel(String channelId, String ownerAppCode) {
            return find(channelId, ownerAppCode)
                    .orElseThrow(() -> new IllegalStateException("channel not found"));
        }

        private Message requireOwnedMessage(String messageId, String ownerAppCode) {
            return findMessage(messageId, ownerAppCode)
                    .orElseThrow(() -> new IllegalStateException("message not found"));
        }

        private Message finish(
                String messageId,
                String ownerAppCode,
                long expectedRevision,
                String status,
                String providerRef,
                String providerMessageId,
                String error) {
            String resolved = owner(ownerAppCode);
            Message current = requireOwnedMessage(messageId, resolved);
            Message next =
                    copy(
                            current,
                            status,
                            expectedRevision + 1,
                            null,
                            providerRef,
                            providerMessageId,
                            error);
            messages.put(messageKey(resolved, messageId), next);
            return next;
        }

        private static Message copy(
                Message current,
                String status,
                long revision,
                OffsetDateTime lockedUntil,
                String providerRef,
                String providerMessageId,
                String lastError) {
            return new Message(
                    current.messageId(),
                    current.channelId(),
                    current.ownerAppCode(),
                    current.recipientRef(),
                    current.subject(),
                    current.bodyJson(),
                    status,
                    providerRef,
                    providerMessageId,
                    lastError,
                    lockedUntil,
                    revision,
                    current.createdAt(),
                    OffsetDateTime.now(ZoneOffset.UTC));
        }
    }
}
