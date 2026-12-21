package io.framework.core.messaging;

import io.framework.api.messaging.MessagingChannelAccess;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.JSONB;
import org.jooq.Record;
import org.jooq.Table;
import org.jooq.impl.DSL;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

import static org.jooq.impl.DSL.currentOffsetDateTime;

/**
 * 消息通道、发送受理与 LOCAL 投递 Host 薄存储（ADR-0046/0052/0059/0078）。
 */
@Service
public class MessagingChannelService implements MessagingChannelAccess {
    private static final Pattern CHANNEL_ID =
        Pattern.compile("^[a-z][a-z0-9]*([.][a-z0-9][a-z0-9_-]*)*$");
    private static final Set<String> KINDS = Set.of(KIND_EMAIL, KIND_SMS, KIND_IN_APP, KIND_PUSH);

    private static final Table<?> CHANNEL = DSL.table(DSL.name("fw_plugin_messaging_channel"));
    private static final Field<String> CHANNEL_ID_COL = DSL.field(DSL.name("channel_id"), String.class);
    private static final Field<String> CHANNEL_KIND = DSL.field(DSL.name("channel_kind"), String.class);
    private static final Field<String> DISPLAY_NAME = DSL.field(DSL.name("display_name"), String.class);
    private static final Field<String> STATUS = DSL.field(DSL.name("status"), String.class);
    private static final Field<Long> REVISION = DSL.field(DSL.name("revision"), Long.class);
    private static final Field<OffsetDateTime> CREATED_AT =
        DSL.field(DSL.name("created_at"), OffsetDateTime.class);
    private static final Field<OffsetDateTime> UPDATED_AT =
        DSL.field(DSL.name("updated_at"), OffsetDateTime.class);

    private static final Table<?> MESSAGE = DSL.table(DSL.name("fw_plugin_messaging_message"));
    private static final Field<String> MESSAGE_ID = DSL.field(DSL.name("message_id"), String.class);
    private static final Field<String> RECIPIENT_REF = DSL.field(DSL.name("recipient_ref"), String.class);
    private static final Field<String> SUBJECT = DSL.field(DSL.name("subject"), String.class);
    private static final Field<JSONB> BODY_JSON = DSL.field(DSL.name("body_json"), JSONB.class);

    private final DSLContext dsl;

    public MessagingChannelService(DSLContext dsl) {
        this.dsl = dsl;
    }

    @Override
    @Transactional
    public Channel create(String channelId, String channelKind, String displayName) {
        String id = requireId(channelId);
        String kind = requireKind(channelKind);
        String name = requireDisplayName(displayName);
        if (dsl.fetchExists(dsl.selectOne().from(CHANNEL).where(CHANNEL_ID_COL.eq(id))))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Channel already exists");
        OffsetDateTime now = OffsetDateTime.now();
        dsl.insertInto(CHANNEL)
            .set(CHANNEL_ID_COL, id)
            .set(CHANNEL_KIND, kind)
            .set(DISPLAY_NAME, name)
            .set(STATUS, MessagingCodes.STATUS_ACTIVE)
            .set(REVISION, 1L)
            .set(CREATED_AT, now)
            .set(UPDATED_AT, now)
            .execute();
        return find(id).orElseThrow();
    }

    @Override
    @Transactional
    public Channel update(String channelId, String displayName, long expectedRevision) {
        String id = requireId(channelId);
        if (expectedRevision < 1)
            throw new IllegalArgumentException("expectedRevision must be positive");
        String name = requireDisplayName(displayName);
        int updated = dsl.update(CHANNEL)
            .set(DISPLAY_NAME, name)
            .set(REVISION, expectedRevision + 1)
            .set(UPDATED_AT, currentOffsetDateTime())
            .where(CHANNEL_ID_COL.eq(id)
                .and(STATUS.eq(MessagingCodes.STATUS_ACTIVE))
                .and(REVISION.eq(expectedRevision)))
            .execute();
        if (updated != 1)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Channel revision conflict");
        return find(id).orElseThrow();
    }

    @Override
    @Transactional
    public Channel disable(String channelId, long expectedRevision) {
        String id = requireId(channelId);
        if (expectedRevision < 1)
            throw new IllegalArgumentException("expectedRevision must be positive");
        int updated = dsl.update(CHANNEL)
            .set(STATUS, MessagingCodes.STATUS_DISABLED)
            .set(REVISION, expectedRevision + 1)
            .set(UPDATED_AT, currentOffsetDateTime())
            .where(CHANNEL_ID_COL.eq(id)
                .and(STATUS.eq(MessagingCodes.STATUS_ACTIVE))
                .and(REVISION.eq(expectedRevision)))
            .execute();
        if (updated != 1)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Channel revision conflict");
        return find(id).orElseThrow();
    }

    @Override
    @Transactional(readOnly = true)
    public List<Channel> listActive() {
        return dsl.selectFrom(CHANNEL)
            .where(STATUS.eq(MessagingCodes.STATUS_ACTIVE))
            .orderBy(CHANNEL_ID_COL.asc())
            .fetch(this::mapChannel);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Channel> find(String channelId) {
        String id = requireId(channelId);
        return Optional.ofNullable(dsl.selectFrom(CHANNEL).where(CHANNEL_ID_COL.eq(id)).fetchOne())
            .map(this::mapChannel);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Channel> findActive(String channelId) {
        return find(channelId).filter(channel -> MessagingCodes.STATUS_ACTIVE.equals(channel.status()));
    }

    @Override
    @Transactional
    public Message appendAccepted(
        String messageId,
        String channelId,
        String recipientRef,
        String subject,
        String bodyJson
    ) {
        String mid = requireMessageId(messageId);
        String channel = requireId(channelId);
        if (findActive(channel).isEmpty())
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "channelId not found or inactive");
        String recipient = requireRecipient(recipientRef);
        String subj = optionalSubject(subject);
        String body = requireBody(bodyJson);
        if (dsl.fetchExists(dsl.selectOne().from(MESSAGE).where(MESSAGE_ID.eq(mid))))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Message already exists");
        OffsetDateTime now = OffsetDateTime.now();
        dsl.insertInto(MESSAGE)
            .set(MESSAGE_ID, mid)
            .set(CHANNEL_ID_COL, channel)
            .set(RECIPIENT_REF, recipient)
            .set(SUBJECT, subj)
            .set(BODY_JSON, JSONB.valueOf(body))
            .set(STATUS, MessagingCodes.MESSAGE_ACCEPTED)
            .set(REVISION, 1L)
            .set(CREATED_AT, now)
            .set(UPDATED_AT, now)
            .execute();
        return findMessage(mid).orElseThrow();
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Message> findMessage(String messageId) {
        String mid = requireMessageId(messageId);
        return Optional.ofNullable(dsl.selectFrom(MESSAGE).where(MESSAGE_ID.eq(mid)).fetchOne())
            .map(this::mapMessage);
    }

    @Override
    @Transactional(readOnly = true)
    public List<Message> listAccepted(int limit) {
        if (limit < 1 || limit > 500)
            throw new IllegalArgumentException("limit must be 1..500");
        return dsl.selectFrom(MESSAGE)
            .where(STATUS.eq(MessagingCodes.MESSAGE_ACCEPTED))
            .orderBy(CREATED_AT.asc())
            .limit(limit)
            .fetch(this::mapMessage);
    }

    @Override
    @Transactional
    public Message markDelivered(String messageId, long expectedRevision) {
        return transitionMessage(messageId, expectedRevision,
            MessagingCodes.MESSAGE_ACCEPTED, MessagingCodes.MESSAGE_DELIVERED);
    }

    @Override
    @Transactional
    public Message markFailed(String messageId, long expectedRevision) {
        return transitionMessage(messageId, expectedRevision,
            MessagingCodes.MESSAGE_ACCEPTED, MessagingCodes.MESSAGE_FAILED);
    }

    private Message transitionMessage(
        String messageId,
        long expectedRevision,
        String fromStatus,
        String toStatus
    ) {
        String mid = requireMessageId(messageId);
        if (expectedRevision < 1)
            throw new IllegalArgumentException("expectedRevision must be positive");
        int updated = dsl.update(MESSAGE)
            .set(STATUS, toStatus)
            .set(REVISION, expectedRevision + 1)
            .set(UPDATED_AT, currentOffsetDateTime())
            .where(MESSAGE_ID.eq(mid)
                .and(STATUS.eq(fromStatus))
                .and(REVISION.eq(expectedRevision)))
            .execute();
        if (updated != 1)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Message revision conflict");
        return findMessage(mid).orElseThrow();
    }

    private Channel mapChannel(Record row) {
        return new Channel(
            row.get(CHANNEL_ID_COL),
            row.get(CHANNEL_KIND),
            row.get(DISPLAY_NAME),
            row.get(STATUS),
            row.get(REVISION),
            row.get(CREATED_AT),
            row.get(UPDATED_AT));
    }

    private Message mapMessage(Record row) {
        JSONB body = row.get(BODY_JSON);
        return new Message(
            row.get(MESSAGE_ID),
            row.get(CHANNEL_ID_COL),
            row.get(RECIPIENT_REF),
            row.get(SUBJECT),
            body == null ? "{}" : body.data(),
            row.get(STATUS),
            row.get(REVISION),
            row.get(CREATED_AT),
            row.get(UPDATED_AT));
    }

    private static String requireId(String channelId) {
        if (channelId == null || !CHANNEL_ID.matcher(channelId).matches())
            throw new IllegalArgumentException("Invalid channelId");
        return channelId;
    }

    private static String requireKind(String channelKind) {
        if (channelKind == null || !KINDS.contains(channelKind))
            throw new IllegalArgumentException("channelKind must be EMAIL, SMS, IN_APP, or PUSH");
        return channelKind;
    }

    private static String requireDisplayName(String displayName) {
        if (displayName == null || displayName.isBlank() || displayName.length() > 200)
            throw new IllegalArgumentException("displayName is required (max 200)");
        return displayName.trim();
    }

    private static String requireMessageId(String messageId) {
        if (messageId == null || messageId.isBlank() || messageId.length() > 64)
            throw new IllegalArgumentException("messageId is required (max 64)");
        return messageId.trim();
    }

    private static String requireRecipient(String recipientRef) {
        if (recipientRef == null || recipientRef.isBlank() || recipientRef.length() > 200)
            throw new IllegalArgumentException("recipientRef is required (max 200)");
        return recipientRef.trim();
    }

    private static String optionalSubject(String subject) {
        if (subject == null || subject.isBlank())
            return null;
        String value = subject.trim();
        if (value.length() > 500)
            throw new IllegalArgumentException("subject max 500");
        return value;
    }

    private static String requireBody(String bodyJson) {
        if (bodyJson == null || bodyJson.isBlank())
            return "{}";
        if (bodyJson.length() > 1_048_576)
            throw new IllegalArgumentException("bodyJson exceeds 1MiB");
        return bodyJson;
    }
}
