package io.framework.messaging.internal;

import static org.jooq.impl.DSL.currentOffsetDateTime;

import io.framework.api.app.AppScope;
import io.framework.api.messaging.MessagingChannelAccess;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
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

/** 消息通道、发送受理与 Provider 投递 Host 薄存储（ADR-0046/0052/0059/0078/0132/0149/0166）。 */
@Service
public class MessagingChannelService implements MessagingChannelAccess {
    private static final Pattern CHANNEL_ID =
            Pattern.compile("^[a-z][a-z0-9]*([.][a-z0-9][a-z0-9_-]*)*$");
    private static final Pattern RECIPIENT_REF_PATTERN =
            Pattern.compile("^[a-z][a-z0-9_]*:[^\\s]{1,180}$");
    private static final Set<String> KINDS = Set.of(KIND_EMAIL, KIND_SMS, KIND_IN_APP, KIND_PUSH);
    private static final Set<String> RECEIPT_OUTCOMES =
            Set.of(
                    MessagingCodes.RECEIPT_SENT,
                    MessagingCodes.RECEIPT_DELIVERED,
                    MessagingCodes.RECEIPT_FAILED,
                    MessagingCodes.RECEIPT_UNKNOWN,
                    MessagingCodes.RECEIPT_BOUNCED);

    private static final Table<?> CHANNEL = DSL.table(DSL.name("fw_plugin_messaging_channel"));
    private static final Field<String> CHANNEL_ID_COL =
            DSL.field(DSL.name("channel_id"), String.class);
    private static final Field<String> OWNER_APP_CODE =
            DSL.field(DSL.name("owner_app_code"), String.class);
    private static final Field<String> CHANNEL_KIND =
            DSL.field(DSL.name("channel_kind"), String.class);
    private static final Field<String> DISPLAY_NAME =
            DSL.field(DSL.name("display_name"), String.class);
    private static final Field<String> STATUS = DSL.field(DSL.name("status"), String.class);
    private static final Field<Long> REVISION = DSL.field(DSL.name("revision"), Long.class);
    private static final Field<OffsetDateTime> CREATED_AT =
            DSL.field(DSL.name("created_at"), OffsetDateTime.class);
    private static final Field<OffsetDateTime> UPDATED_AT =
            DSL.field(DSL.name("updated_at"), OffsetDateTime.class);

    private static final Table<?> MESSAGE = DSL.table(DSL.name("fw_plugin_messaging_message"));
    private static final Field<String> MESSAGE_ID = DSL.field(DSL.name("message_id"), String.class);
    private static final Field<String> RECIPIENT_REF =
            DSL.field(DSL.name("recipient_ref"), String.class);
    private static final Field<String> SUBJECT = DSL.field(DSL.name("subject"), String.class);
    private static final Field<JSONB> BODY_JSON = DSL.field(DSL.name("body_json"), JSONB.class);
    private static final Field<String> PROVIDER_REF =
            DSL.field(DSL.name("provider_ref"), String.class);
    private static final Field<String> PROVIDER_MESSAGE_ID =
            DSL.field(DSL.name("provider_message_id"), String.class);
    private static final Field<String> LAST_ERROR = DSL.field(DSL.name("last_error"), String.class);
    private static final Field<OffsetDateTime> LOCKED_UNTIL =
            DSL.field(DSL.name("locked_until"), OffsetDateTime.class);

    private static final Table<?> INBOX = DSL.table(DSL.name("fw_plugin_messaging_inbox"));
    private static final Field<String> INBOX_ID = DSL.field(DSL.name("inbox_id"), String.class);

    private static final Table<?> RECEIPT = DSL.table(DSL.name("fw_plugin_messaging_receipt"));
    private static final Field<String> RECEIPT_ID = DSL.field(DSL.name("receipt_id"), String.class);
    private static final Field<String> OUTCOME = DSL.field(DSL.name("outcome"), String.class);
    private static final Field<JSONB> RAW_PAYLOAD_JSON =
            DSL.field(DSL.name("raw_payload_json"), JSONB.class);

    private final DSLContext dsl;

    public MessagingChannelService(DSLContext dsl) {
        this.dsl = dsl;
    }

    @Override
    @Transactional
    public Channel create(
            String channelId, String channelKind, String displayName, String ownerAppCode) {
        String id = requireId(channelId);
        String kind = requireKind(channelKind);
        String name = requireDisplayName(displayName);
        String owner = requireOwner(ownerAppCode);
        if (dsl.fetchExists(
                dsl.selectOne()
                        .from(CHANNEL)
                        .where(OWNER_APP_CODE.eq(owner).and(CHANNEL_ID_COL.eq(id)))))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Channel already exists");
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        dsl.insertInto(CHANNEL)
                .set(CHANNEL_ID_COL, id)
                .set(OWNER_APP_CODE, owner)
                .set(CHANNEL_KIND, kind)
                .set(DISPLAY_NAME, name)
                .set(STATUS, MessagingCodes.STATUS_ACTIVE)
                .set(REVISION, 1L)
                .set(CREATED_AT, now)
                .set(UPDATED_AT, now)
                .execute();
        return findActive(id, owner).orElseThrow();
    }

    @Override
    @Transactional
    public Channel update(
            String channelId, String displayName, long expectedRevision, String ownerAppCode) {
        String id = requireId(channelId);
        String owner = requireOwner(ownerAppCode);
        if (expectedRevision < 1)
            throw new IllegalArgumentException("expectedRevision must be positive");
        String name = requireDisplayName(displayName);
        int updated =
                dsl.update(CHANNEL)
                        .set(DISPLAY_NAME, name)
                        .set(REVISION, expectedRevision + 1)
                        .set(UPDATED_AT, currentOffsetDateTime())
                        .where(
                                OWNER_APP_CODE
                                        .eq(owner)
                                        .and(CHANNEL_ID_COL.eq(id))
                                        .and(STATUS.eq(MessagingCodes.STATUS_ACTIVE))
                                        .and(REVISION.eq(expectedRevision)))
                        .execute();
        if (updated != 1)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Channel revision conflict");
        return find(id, owner).orElseThrow();
    }

    @Override
    @Transactional
    public Channel disable(String channelId, long expectedRevision, String ownerAppCode) {
        String id = requireId(channelId);
        String owner = requireOwner(ownerAppCode);
        if (expectedRevision < 1)
            throw new IllegalArgumentException("expectedRevision must be positive");
        int updated =
                dsl.update(CHANNEL)
                        .set(STATUS, MessagingCodes.STATUS_DISABLED)
                        .set(REVISION, expectedRevision + 1)
                        .set(UPDATED_AT, currentOffsetDateTime())
                        .where(
                                OWNER_APP_CODE
                                        .eq(owner)
                                        .and(CHANNEL_ID_COL.eq(id))
                                        .and(STATUS.eq(MessagingCodes.STATUS_ACTIVE))
                                        .and(REVISION.eq(expectedRevision)))
                        .execute();
        if (updated != 1)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Channel revision conflict");
        return find(id, owner).orElseThrow();
    }

    @Override
    @Transactional(readOnly = true)
    public List<Channel> listActive(String ownerAppCode) {
        var condition = STATUS.eq(MessagingCodes.STATUS_ACTIVE);
        String ownerFilter = resolveOwnerFilter(ownerAppCode);
        if (ownerFilter != null) condition = condition.and(OWNER_APP_CODE.eq(ownerFilter));
        return dsl.selectFrom(CHANNEL)
                .where(condition)
                .orderBy(OWNER_APP_CODE.asc(), CHANNEL_ID_COL.asc())
                .fetch(this::mapChannel);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Channel> find(String channelId, String ownerAppCode) {
        String id = requireId(channelId);
        String owner = requireOwner(ownerAppCode);
        return Optional.ofNullable(
                        dsl.selectFrom(CHANNEL)
                                .where(OWNER_APP_CODE.eq(owner).and(CHANNEL_ID_COL.eq(id)))
                                .fetchOne())
                .map(this::mapChannel);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Channel> findActive(String channelId, String ownerAppCode) {
        return find(channelId, ownerAppCode)
                .filter(channel -> MessagingCodes.STATUS_ACTIVE.equals(channel.status()));
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Channel> findActive(String channelId) {
        String id = requireId(channelId);
        var rows =
                dsl.selectFrom(CHANNEL)
                        .where(CHANNEL_ID_COL.eq(id).and(STATUS.eq(MessagingCodes.STATUS_ACTIVE)))
                        .fetch(this::mapChannel);
        if (rows.size() != 1) return Optional.empty();
        return Optional.of(rows.get(0));
    }

    @Override
    @Transactional
    public Message appendAccepted(
            String messageId,
            String channelId,
            String ownerAppCode,
            String recipientRef,
            String subject,
            String bodyJson) {
        String mid = requireMessageId(messageId);
        String channel = requireId(channelId);
        String owner = requireOwner(ownerAppCode);
        if (findActive(channel, owner).isEmpty())
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "channelId not found or inactive");
        String recipient = requireRecipient(recipientRef);
        String subj = optionalSubject(subject);
        String body = requireBody(bodyJson);
        if (dsl.fetchExists(
                dsl.selectOne()
                        .from(MESSAGE)
                        .where(OWNER_APP_CODE.eq(owner).and(MESSAGE_ID.eq(mid)))))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Message already exists");
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        dsl.insertInto(MESSAGE)
                .set(MESSAGE_ID, mid)
                .set(CHANNEL_ID_COL, channel)
                .set(OWNER_APP_CODE, owner)
                .set(RECIPIENT_REF, recipient)
                .set(SUBJECT, subj)
                .set(BODY_JSON, JSONB.valueOf(body))
                .set(STATUS, MessagingCodes.MESSAGE_ACCEPTED)
                .setNull(PROVIDER_REF)
                .setNull(PROVIDER_MESSAGE_ID)
                .setNull(LAST_ERROR)
                .setNull(LOCKED_UNTIL)
                .set(REVISION, 1L)
                .set(CREATED_AT, now)
                .set(UPDATED_AT, now)
                .execute();
        return findMessage(mid, owner).orElseThrow();
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Message> findMessage(String messageId, String ownerAppCode) {
        String mid = requireMessageId(messageId);
        String owner = requireOwner(ownerAppCode);
        return Optional.ofNullable(
                        dsl.selectFrom(MESSAGE)
                                .where(OWNER_APP_CODE.eq(owner).and(MESSAGE_ID.eq(mid)))
                                .fetchOne())
                .map(this::mapMessage);
    }

    @Override
    @Transactional(readOnly = true)
    public List<Message> listAccepted(int limit) {
        if (limit < 1 || limit > 500) throw new IllegalArgumentException("limit must be 1..500");
        return dsl.selectFrom(MESSAGE)
                .where(STATUS.eq(MessagingCodes.MESSAGE_ACCEPTED))
                .orderBy(CREATED_AT.asc())
                .limit(limit)
                .fetch(this::mapMessage);
    }

    @Override
    @Transactional(readOnly = true)
    public List<Message> listFailedOrUnknown(String ownerAppCode, int limit) {
        String owner = requireOwner(ownerAppCode);
        if (limit < 1 || limit > 500) throw new IllegalArgumentException("limit must be 1..500");
        return dsl.selectFrom(MESSAGE)
                .where(
                        OWNER_APP_CODE
                                .eq(owner)
                                .and(
                                        STATUS.in(
                                                MessagingCodes.MESSAGE_FAILED,
                                                MessagingCodes.MESSAGE_UNKNOWN)))
                .orderBy(UPDATED_AT.desc(), CREATED_AT.desc())
                .limit(limit)
                .fetch(this::mapMessage);
    }

    @Override
    @Transactional
    public Message replayFailedOrUnknown(
            String messageId, String ownerAppCode, long expectedRevision) {
        String mid = requireMessageId(messageId);
        String owner = requireOwner(ownerAppCode);
        if (expectedRevision < 1)
            throw new IllegalArgumentException("expectedRevision must be positive");
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        int updated =
                dsl.update(MESSAGE)
                        .set(STATUS, MessagingCodes.MESSAGE_ACCEPTED)
                        .setNull(LOCKED_UNTIL)
                        .setNull(LAST_ERROR)
                        .setNull(PROVIDER_REF)
                        .setNull(PROVIDER_MESSAGE_ID)
                        .set(REVISION, expectedRevision + 1)
                        .set(UPDATED_AT, now)
                        .where(
                                OWNER_APP_CODE
                                        .eq(owner)
                                        .and(MESSAGE_ID.eq(mid))
                                        .and(
                                                STATUS.in(
                                                        MessagingCodes.MESSAGE_FAILED,
                                                        MessagingCodes.MESSAGE_UNKNOWN))
                                        .and(REVISION.eq(expectedRevision)))
                        .execute();
        if (updated != 1)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Message revision conflict");
        return findMessage(mid, owner).orElseThrow();
    }

    @Override
    @Transactional
    public Optional<Message> claimSending(
            String messageId,
            String ownerAppCode,
            long expectedRevision,
            OffsetDateTime now,
            int leaseSeconds) {
        String mid = requireMessageId(messageId);
        String owner = requireOwner(ownerAppCode);
        if (expectedRevision < 1)
            throw new IllegalArgumentException("expectedRevision must be positive");
        if (now == null) throw new IllegalArgumentException("now is required");
        if (leaseSeconds < 5 || leaseSeconds > 600)
            throw new IllegalArgumentException("leaseSeconds must be 5..600");
        OffsetDateTime leaseUntil = now.plusSeconds(leaseSeconds);
        int updated =
                dsl.update(MESSAGE)
                        .set(STATUS, MessagingCodes.MESSAGE_SENDING)
                        .set(LOCKED_UNTIL, leaseUntil)
                        .set(REVISION, expectedRevision + 1)
                        .set(UPDATED_AT, currentOffsetDateTime())
                        .where(
                                OWNER_APP_CODE
                                        .eq(owner)
                                        .and(MESSAGE_ID.eq(mid))
                                        .and(STATUS.eq(MessagingCodes.MESSAGE_ACCEPTED))
                                        .and(REVISION.eq(expectedRevision))
                                        .and(LOCKED_UNTIL.isNull().or(LOCKED_UNTIL.lt(now))))
                        .execute();
        if (updated != 1) return Optional.empty();
        return findMessage(mid, owner);
    }

    @Override
    @Transactional
    public Message markSent(
            String messageId,
            String ownerAppCode,
            long expectedRevision,
            String providerRef,
            String providerMessageId) {
        return finishFromSending(
                messageId,
                ownerAppCode,
                expectedRevision,
                MessagingCodes.MESSAGE_SENT,
                providerRef,
                providerMessageId,
                null);
    }

    @Override
    @Transactional
    public Message markDelivered(
            String messageId,
            String ownerAppCode,
            long expectedRevision,
            String providerRef,
            String providerMessageId) {
        return finishFromSending(
                messageId,
                ownerAppCode,
                expectedRevision,
                MessagingCodes.MESSAGE_DELIVERED,
                providerRef,
                providerMessageId,
                null);
    }

    @Override
    @Transactional
    public Message markFailed(
            String messageId, String ownerAppCode, long expectedRevision, String error) {
        return finishFromSending(
                messageId,
                ownerAppCode,
                expectedRevision,
                MessagingCodes.MESSAGE_FAILED,
                MessagingCodes.PROVIDER_NONE,
                null,
                error);
    }

    @Override
    @Transactional
    public Message markUnknown(
            String messageId,
            String ownerAppCode,
            long expectedRevision,
            String providerRef,
            String providerMessageId,
            String error) {
        return finishFromSending(
                messageId,
                ownerAppCode,
                expectedRevision,
                MessagingCodes.MESSAGE_UNKNOWN,
                providerRef,
                providerMessageId,
                error);
    }

    @Override
    @Transactional
    public InboxItem appendInbox(
            String inboxId,
            String messageId,
            String ownerAppCode,
            String recipientRef,
            String subject,
            String bodyJson) {
        if (inboxId == null || inboxId.isBlank() || inboxId.length() > 64)
            throw new IllegalArgumentException("inboxId is required (max 64)");
        String mid = requireMessageId(messageId);
        String owner = requireOwner(ownerAppCode);
        String recipient = requireRecipient(recipientRef);
        String subj = optionalSubject(subject);
        String body = requireBody(bodyJson);
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        dsl.insertInto(INBOX)
                .set(INBOX_ID, inboxId.trim())
                .set(MESSAGE_ID, mid)
                .set(OWNER_APP_CODE, owner)
                .set(RECIPIENT_REF, recipient)
                .set(SUBJECT, subj)
                .set(BODY_JSON, JSONB.valueOf(body))
                .set(CREATED_AT, now)
                .execute();
        return new InboxItem(inboxId.trim(), mid, owner, recipient, subj, body, now);
    }

    @Override
    @Transactional(readOnly = true)
    public List<InboxItem> listInbox(String recipientRef, String ownerAppCode, int limit) {
        String recipient = requireRecipient(recipientRef);
        String owner = requireOwner(ownerAppCode);
        if (limit < 1 || limit > 200) throw new IllegalArgumentException("limit must be 1..200");
        return dsl.selectFrom(INBOX)
                .where(OWNER_APP_CODE.eq(owner).and(RECIPIENT_REF.eq(recipient)))
                .orderBy(CREATED_AT.desc())
                .limit(limit)
                .fetch(
                        row -> {
                            JSONB body = row.get(BODY_JSON);
                            return new InboxItem(
                                    row.get(INBOX_ID),
                                    row.get(MESSAGE_ID),
                                    row.get(OWNER_APP_CODE),
                                    row.get(RECIPIENT_REF),
                                    row.get(SUBJECT),
                                    body == null ? "{}" : body.data(),
                                    row.get(CREATED_AT));
                        });
    }

    @Override
    @Transactional
    public Receipt appendReceipt(
            String receiptId,
            String messageId,
            String ownerAppCode,
            String providerRef,
            String outcome,
            String providerMessageId,
            String rawPayloadJson) {
        if (receiptId == null || receiptId.isBlank() || receiptId.length() > 64)
            throw new IllegalArgumentException("receiptId is required (max 64)");
        String mid = requireMessageId(messageId);
        String owner = requireOwner(ownerAppCode);
        String provider = requireProviderRef(providerRef);
        if (outcome == null || !RECEIPT_OUTCOMES.contains(outcome))
            throw new IllegalArgumentException("Invalid receipt outcome");
        String providerMid = optionalProviderMessageId(providerMessageId);
        String payload = rawPayloadJson == null || rawPayloadJson.isBlank() ? null : rawPayloadJson;
        if (payload != null && payload.length() > 1_048_576)
            throw new IllegalArgumentException("rawPayloadJson exceeds 1MiB");
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        int inserted =
                dsl.insertInto(RECEIPT)
                        .set(RECEIPT_ID, receiptId.trim())
                        .set(MESSAGE_ID, mid)
                        .set(OWNER_APP_CODE, owner)
                        .set(PROVIDER_REF, provider)
                        .set(OUTCOME, outcome)
                        .set(PROVIDER_MESSAGE_ID, providerMid)
                        .set(RAW_PAYLOAD_JSON, payload == null ? null : JSONB.valueOf(payload))
                        .set(CREATED_AT, now)
                        .onConflict(OWNER_APP_CODE, MESSAGE_ID, PROVIDER_REF, OUTCOME)
                        .doNothing()
                        .execute();
        if (inserted == 0) {
            return dsl.selectFrom(RECEIPT)
                    .where(
                            OWNER_APP_CODE
                                    .eq(owner)
                                    .and(MESSAGE_ID.eq(mid))
                                    .and(PROVIDER_REF.eq(provider))
                                    .and(OUTCOME.eq(outcome)))
                    .fetchOptional(this::mapReceipt)
                    .orElseThrow();
        }
        return new Receipt(
                receiptId.trim(), mid, owner, provider, outcome, providerMid, payload, now);
    }

    @Override
    @Transactional(readOnly = true)
    public List<Receipt> listReceipts(String messageId, String ownerAppCode, int limit) {
        String mid = requireMessageId(messageId);
        String owner = requireOwner(ownerAppCode);
        if (limit < 1 || limit > 200) throw new IllegalArgumentException("limit must be 1..200");
        return dsl.selectFrom(RECEIPT)
                .where(OWNER_APP_CODE.eq(owner).and(MESSAGE_ID.eq(mid)))
                .orderBy(CREATED_AT.desc())
                .limit(limit)
                .fetch(this::mapReceipt);
    }

    private Message finishFromSending(
            String messageId,
            String ownerAppCode,
            long expectedRevision,
            String toStatus,
            String providerRef,
            String providerMessageId,
            String error) {
        String mid = requireMessageId(messageId);
        String owner = requireOwner(ownerAppCode);
        if (expectedRevision < 1)
            throw new IllegalArgumentException("expectedRevision must be positive");
        String provider = requireProviderRef(providerRef);
        String providerMid = optionalProviderMessageId(providerMessageId);
        String truncated = truncateError(error);
        int updated =
                dsl.update(MESSAGE)
                        .set(STATUS, toStatus)
                        .set(PROVIDER_REF, provider)
                        .set(PROVIDER_MESSAGE_ID, providerMid)
                        .set(LAST_ERROR, truncated)
                        .setNull(LOCKED_UNTIL)
                        .set(REVISION, expectedRevision + 1)
                        .set(UPDATED_AT, currentOffsetDateTime())
                        .where(
                                OWNER_APP_CODE
                                        .eq(owner)
                                        .and(MESSAGE_ID.eq(mid))
                                        .and(STATUS.eq(MessagingCodes.MESSAGE_SENDING))
                                        .and(REVISION.eq(expectedRevision)))
                        .execute();
        if (updated != 1)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Message revision conflict");
        return findMessage(mid, owner).orElseThrow();
    }

    private Channel mapChannel(Record row) {
        return new Channel(
                row.get(CHANNEL_ID_COL),
                row.get(CHANNEL_KIND),
                row.get(DISPLAY_NAME),
                row.get(OWNER_APP_CODE),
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
                row.get(OWNER_APP_CODE),
                row.get(RECIPIENT_REF),
                row.get(SUBJECT),
                body == null ? "{}" : body.data(),
                row.get(STATUS),
                row.get(PROVIDER_REF),
                row.get(PROVIDER_MESSAGE_ID),
                row.get(LAST_ERROR),
                row.get(LOCKED_UNTIL),
                row.get(REVISION),
                row.get(CREATED_AT),
                row.get(UPDATED_AT));
    }

    private Receipt mapReceipt(Record row) {
        JSONB raw = row.get(RAW_PAYLOAD_JSON);
        return new Receipt(
                row.get(RECEIPT_ID),
                row.get(MESSAGE_ID),
                row.get(OWNER_APP_CODE),
                row.get(PROVIDER_REF),
                row.get(OUTCOME),
                row.get(PROVIDER_MESSAGE_ID),
                raw == null ? null : raw.data(),
                row.get(CREATED_AT));
    }

    /** ADR-0167: AppScope 绑定时强制本 App；未绑定（runner）须显式 owner。 */
    private static String requireOwner(String ownerAppCode) {
        try {
            return AppScope.resolveOwnerAppCode(ownerAppCode);
        } catch (AppScope.AppScopeRequiredException exception) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, exception.getMessage());
        } catch (AppScope.AppScopeMismatchException exception) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, exception.getMessage());
        }
    }

    /** Gate 路径（AppScope 已绑定）始终按本 App 过滤；Host 内部未绑定且 owner 为空可不过滤。 */
    private static String resolveOwnerFilter(String ownerAppCode) {
        if (AppScope.isBound()) return requireOwner(ownerAppCode);
        if (ownerAppCode == null || ownerAppCode.isBlank()) return null;
        return ownerAppCode.trim();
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
        String value = recipientRef.trim();
        if (!RECIPIENT_REF_PATTERN.matcher(value).matches())
            throw new IllegalArgumentException(
                    "recipientRef must be scheme:value (e.g. user:alice, email:a@b.c)");
        return value;
    }

    private static String requireProviderRef(String providerRef) {
        if (providerRef == null || providerRef.isBlank() || providerRef.length() > 64)
            throw new IllegalArgumentException("providerRef is required (max 64)");
        return providerRef.trim();
    }

    private static String optionalProviderMessageId(String providerMessageId) {
        if (providerMessageId == null || providerMessageId.isBlank()) return null;
        String value = providerMessageId.trim();
        if (value.length() > 128) throw new IllegalArgumentException("providerMessageId max 128");
        return value;
    }

    private static String optionalSubject(String subject) {
        if (subject == null || subject.isBlank()) return null;
        String value = subject.trim();
        if (value.length() > 500) throw new IllegalArgumentException("subject max 500");
        return value;
    }

    private static String requireBody(String bodyJson) {
        if (bodyJson == null || bodyJson.isBlank()) return "{}";
        if (bodyJson.length() > 1_048_576)
            throw new IllegalArgumentException("bodyJson exceeds 1MiB");
        return bodyJson;
    }

    private static String truncateError(String error) {
        if (error == null || error.isBlank()) return null;
        String trimmed = error.trim();
        return trimmed.length() <= 1000 ? trimmed : trimmed.substring(0, 1000);
    }
}
