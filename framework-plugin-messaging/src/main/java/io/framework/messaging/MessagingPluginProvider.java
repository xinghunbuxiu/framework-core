package io.framework.messaging;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.framework.api.app.CallerApps;
import io.framework.api.messaging.MessagingChannelAccess;
import io.framework.api.plugin.FrameworkPluginProvider;
import io.framework.api.plugin.NodeContribution;
import io.framework.api.plugin.PluginContext;
import io.framework.api.security.AuthenticatedContext;

import io.framework.api.node.NodeHandler;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * 消息中心：通道目录 + 发送受理 + 死信重放（ADR-0046/0052/0078/0149）。
 */
public final class MessagingPluginProvider implements FrameworkPluginProvider {
    public static final String PLUGIN_ID = "io.framework.messaging";

    public static final String CHANNEL_CONTRIBUTION_KEY = "channel";
    public static final String CHANNEL_NODE_TYPE = "APP.io.framework.messaging/CHANNEL";
    public static final String ACTION_CHANNEL_LIST = "messaging.channel.list";
    public static final String ACTION_CHANNEL_GET = "messaging.channel.get";
    public static final String ACTION_CHANNEL_CREATE = "messaging.channel.create";
    public static final String ACTION_CHANNEL_UPDATE = "messaging.channel.update";
    public static final String ACTION_CHANNEL_DISABLE = "messaging.channel.disable";
    public static final String ACTION_MESSAGE_SEND = "messaging.message.send";
    public static final String ACTION_MESSAGE_GET = "messaging.message.get";
    public static final String ACTION_MESSAGE_LIST_FAILED = "messaging.message.list-failed";
    public static final String ACTION_MESSAGE_REPLAY = "messaging.message.replay";
    public static final String ACTION_MESSAGE_RECEIPTS = "messaging.message.receipts";
    public static final String ACTION_INBOX_LIST = "messaging.inbox.list";

    public static final String SERVICE_CHANNEL = "framework.messaging.channel";

    private final ObjectMapper mapper = new ObjectMapper();
    private PluginContext pluginContext;

    @Override
    public String pluginId() {
        return PLUGIN_ID;
    }

    @Override
    public Collection<NodeContribution> contribute(PluginContext context) {
        this.pluginContext = Objects.requireNonNull(context, "context");
        Map<String, NodeHandler> handlers = new LinkedHashMap<>();
        handlers.put(ACTION_CHANNEL_LIST, this::listChannels);
        handlers.put(ACTION_CHANNEL_GET, this::getChannel);
        handlers.put(ACTION_CHANNEL_CREATE, this::createChannel);
        handlers.put(ACTION_CHANNEL_UPDATE, this::updateChannel);
        handlers.put(ACTION_CHANNEL_DISABLE, this::disableChannel);
        handlers.put(ACTION_MESSAGE_SEND, this::sendMessage);
        handlers.put(ACTION_MESSAGE_GET, this::getMessage);
        handlers.put(ACTION_MESSAGE_LIST_FAILED, this::listFailedMessages);
        handlers.put(ACTION_MESSAGE_REPLAY, this::replayMessage);
        handlers.put(ACTION_MESSAGE_RECEIPTS, this::listReceipts);
        handlers.put(ACTION_INBOX_LIST, this::listInbox);
        return List.of(new NodeContribution(CHANNEL_CONTRIBUTION_KEY, Map.copyOf(handlers)));
    }

    private JsonNode listChannels(JsonNode input, AuthenticatedContext context) {
        String owner = CallerApps.require(context).ownerAppCode();
        List<ChannelView> items = channels().listActive(owner).stream().map(ChannelView::from).toList();
        return mapper.valueToTree(new ChannelListResponse(items));
    }

    private JsonNode getChannel(JsonNode input, AuthenticatedContext context) {
        String owner = CallerApps.require(context).ownerAppCode();
        ChannelGetRequest request = read(input, ChannelGetRequest.class);
        return channels().find(request.channelId(), owner)
            .<JsonNode>map(channel -> mapper.valueToTree(ChannelGetResponse.found(channel)))
            .orElseGet(() -> mapper.valueToTree(ChannelGetResponse.missing()));
    }

    private JsonNode createChannel(JsonNode input, AuthenticatedContext context) {
        String owner = CallerApps.require(context).ownerAppCode();
        ChannelCreateRequest request = read(input, ChannelCreateRequest.class);
        return mapper.valueToTree(ChannelView.from(channels().create(
            request.channelId(), request.channelKind(), request.displayName(), owner)));
    }

    private JsonNode updateChannel(JsonNode input, AuthenticatedContext context) {
        String owner = CallerApps.require(context).ownerAppCode();
        ChannelUpdateRequest request = read(input, ChannelUpdateRequest.class);
        return mapper.valueToTree(ChannelView.from(channels().update(
            request.channelId(), request.displayName(), request.expectedRevision(), owner)));
    }

    private JsonNode disableChannel(JsonNode input, AuthenticatedContext context) {
        String owner = CallerApps.require(context).ownerAppCode();
        ChannelDisableRequest request = read(input, ChannelDisableRequest.class);
        return mapper.valueToTree(ChannelView.from(channels().disable(
            request.channelId(), request.expectedRevision(), owner)));
    }

    private JsonNode sendMessage(JsonNode input, AuthenticatedContext context) {
        String owner = CallerApps.require(context).ownerAppCode();
        MessageSendRequest request = read(input, MessageSendRequest.class);
        if (channels().findActive(request.channelId(), owner).isEmpty())
            throw new IllegalArgumentException("channelId not found or inactive");
        String messageId = request.messageId() == null || request.messageId().isBlank()
            ? "msg_" + UUID.randomUUID()
            : request.messageId();
        String bodyJson = request.body() == null || request.body().isNull()
            ? "{}"
            : request.body().toString();
        MessagingChannelAccess.Message stored = channels().appendAccepted(
            messageId,
            request.channelId(),
            owner,
            request.recipientRef(),
            request.subject(),
            bodyJson);
        return mapper.valueToTree(new MessageSendResponse(
            true, stored.messageId(), stored.channelId(), stored.status()));
    }

    private JsonNode getMessage(JsonNode input, AuthenticatedContext context) {
        String owner = CallerApps.require(context).ownerAppCode();
        MessageGetRequest request = read(input, MessageGetRequest.class);
        return channels().findMessage(request.messageId(), owner)
            .<JsonNode>map(message -> mapper.valueToTree(MessageGetResponse.found(message)))
            .orElseGet(() -> mapper.valueToTree(MessageGetResponse.missing()));
    }

    private JsonNode listFailedMessages(JsonNode input, AuthenticatedContext context) {
        String owner = CallerApps.require(context).ownerAppCode();
        MessageListFailedRequest request = read(input, MessageListFailedRequest.class);
        int limit = request.limit() == null ? 50 : request.limit();
        List<MessageListItem> items = channels().listFailedOrUnknown(owner, limit).stream()
            .map(MessageListItem::from)
            .toList();
        return mapper.valueToTree(new MessageListResponse(items));
    }

    private JsonNode replayMessage(JsonNode input, AuthenticatedContext context) {
        String owner = CallerApps.require(context).ownerAppCode();
        MessageReplayRequest request = read(input, MessageReplayRequest.class);
        MessagingChannelAccess.Message replayed = channels().replayFailedOrUnknown(
            request.messageId(), owner, request.expectedRevision());
        return mapper.valueToTree(MessageGetResponse.found(replayed));
    }

    private JsonNode listReceipts(JsonNode input, AuthenticatedContext context) {
        String owner = CallerApps.require(context).ownerAppCode();
        MessageReceiptsRequest request = read(input, MessageReceiptsRequest.class);
        int limit = request.limit() == null ? 50 : request.limit();
        List<ReceiptView> items = channels().listReceipts(request.messageId(), owner, limit).stream()
            .map(ReceiptView::from)
            .toList();
        return mapper.valueToTree(new ReceiptListResponse(items));
    }

    private JsonNode listInbox(JsonNode input, AuthenticatedContext context) {
        String owner = CallerApps.require(context).ownerAppCode();
        InboxListRequest request = read(input, InboxListRequest.class);
        int limit = request.limit() == null ? 50 : request.limit();
        List<InboxView> items = channels().listInbox(request.recipientRef(), owner, limit).stream()
            .map(InboxView::from)
            .toList();
        return mapper.valueToTree(new InboxListResponse(items));
    }

    private MessagingChannelAccess channels() {
        return pluginContext.service(SERVICE_CHANNEL, MessagingChannelAccess.class);
    }

    private <T> T read(JsonNode input, Class<T> type) {
        try {
            return mapper.treeToValue(input, type);
        } catch (Exception exception) {
            throw new IllegalArgumentException("Invalid input for " + type.getSimpleName(), exception);
        }
    }

    private record ChannelView(
        String channelId,
        String channelKind,
        String displayName,
        String status,
        long revision
    ) {
        static ChannelView from(MessagingChannelAccess.Channel channel) {
            return new ChannelView(
                channel.channelId(),
                channel.channelKind(),
                channel.displayName(),
                channel.status(),
                channel.revision());
        }
    }

    private record ChannelListResponse(List<ChannelView> items) {}
    private record ChannelGetRequest(String channelId) {}
    private record ChannelGetResponse(
        boolean found,
        String channelId,
        String channelKind,
        String displayName,
        String status,
        Long revision
    ) {
        static ChannelGetResponse found(MessagingChannelAccess.Channel channel) {
            return new ChannelGetResponse(true, channel.channelId(), channel.channelKind(),
                channel.displayName(), channel.status(), channel.revision());
        }

        static ChannelGetResponse missing() {
            return new ChannelGetResponse(false, null, null, null, null, null);
        }
    }

    private record ChannelCreateRequest(String channelId, String channelKind, String displayName) {}
    private record ChannelUpdateRequest(String channelId, String displayName, long expectedRevision) {}
    private record ChannelDisableRequest(String channelId, long expectedRevision) {}

    private record MessageSendRequest(
        String messageId,
        String channelId,
        String recipientRef,
        String subject,
        JsonNode body
    ) {}
    private record MessageSendResponse(
        boolean accepted, String messageId, String channelId, String status
    ) {}
    private record MessageGetRequest(String messageId) {}
    private record MessageListFailedRequest(Integer limit) {}
    private record MessageReplayRequest(String messageId, long expectedRevision) {}
    private record MessageReceiptsRequest(String messageId, Integer limit) {}
    private record InboxListRequest(String recipientRef, Integer limit) {}
    private record MessageListItem(
        String messageId,
        String channelId,
        String recipientRef,
        String subject,
        String status,
        String lastError,
        long revision
    ) {
        static MessageListItem from(MessagingChannelAccess.Message message) {
            return new MessageListItem(
                message.messageId(),
                message.channelId(),
                message.recipientRef(),
                message.subject(),
                message.status(),
                message.lastError(),
                message.revision());
        }
    }
    private record MessageListResponse(List<MessageListItem> items) {}
    private record MessageGetResponse(
        boolean found,
        String messageId,
        String channelId,
        String recipientRef,
        String subject,
        String bodyJson,
        String status,
        String providerRef,
        String providerMessageId,
        String lastError,
        Long revision
    ) {
        static MessageGetResponse found(MessagingChannelAccess.Message message) {
            return new MessageGetResponse(true, message.messageId(), message.channelId(),
                message.recipientRef(), message.subject(), message.bodyJson(),
                message.status(), message.providerRef(), message.providerMessageId(),
                message.lastError(), message.revision());
        }

        static MessageGetResponse missing() {
            return new MessageGetResponse(
                false, null, null, null, null, null, null, null, null, null, null);
        }
    }

    private record ReceiptView(
        String receiptId,
        String messageId,
        String providerRef,
        String outcome,
        String providerMessageId,
        String createdAt
    ) {
        static ReceiptView from(MessagingChannelAccess.Receipt receipt) {
            return new ReceiptView(
                receipt.receiptId(),
                receipt.messageId(),
                receipt.providerRef(),
                receipt.outcome(),
                receipt.providerMessageId(),
                receipt.createdAt() == null ? null : receipt.createdAt().toString());
        }
    }

    private record InboxView(
        String inboxId,
        String messageId,
        String recipientRef,
        String subject,
        String bodyJson,
        String createdAt
    ) {
        static InboxView from(MessagingChannelAccess.InboxItem item) {
            return new InboxView(
                item.inboxId(),
                item.messageId(),
                item.recipientRef(),
                item.subject(),
                item.bodyJson(),
                item.createdAt() == null ? null : item.createdAt().toString());
        }
    }

    private record ReceiptListResponse(List<ReceiptView> items) {}
    private record InboxListResponse(List<InboxView> items) {}
}
