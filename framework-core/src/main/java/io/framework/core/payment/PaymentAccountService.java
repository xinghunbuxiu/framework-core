package io.framework.core.payment;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.framework.api.app.AppScope;
import io.framework.api.payment.PaymentAccountAccess;
import io.framework.core.node.NodeRelationDtos;
import io.framework.core.node.NodeRelationService;
import io.framework.core.node.PlatformBootstrap;
import io.framework.core.secret.SecretRefs;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.JSONB;
import org.jooq.Record;
import org.jooq.Table;
import org.jooq.impl.DSL;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;

import static org.jooq.impl.DSL.currentOffsetDateTime;

/**
 * 收款账户、下单/退款受理与渠道完成 Host 薄存储（ADR-0038/0051/0057/0064…0067/0087/0165）。
 */
@Service
public class PaymentAccountService implements PaymentAccountAccess {
    private static final Pattern ACCOUNT_ID =
        Pattern.compile("^[a-z][a-z0-9]*([.][a-z0-9][a-z0-9_-]*)*$");
    private static final Pattern SCOPE_REF_DOTTED =
        Pattern.compile("^[a-z][a-z0-9]*([.][a-z0-9][a-z0-9_-]*)*$");
    private static final Pattern SCOPE_REF_UUID =
        Pattern.compile("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$");

    private static final Table<?> ACCOUNT = DSL.table(DSL.name("fw_plugin_payment_account"));
    private static final Table<?> USE = DSL.table(DSL.name("fw_plugin_payment_account_use"));
    private static final Field<String> ACCOUNT_ID_COL = DSL.field(DSL.name("account_id"), String.class);
    private static final Field<String> USE_SCOPE_REF = DSL.field(DSL.name("scope_ref"), String.class);
    private static final Field<String> USE_ACCOUNT_ID = DSL.field(DSL.name("account_id"), String.class);
    private static final Field<String> USE_OWNER_APP_CODE =
        DSL.field(DSL.name("owner_app_code"), String.class);
    private static final Field<String> USE_SOURCE_NODE_ID =
        DSL.field(DSL.name("source_node_id"), String.class);
    private static final Field<String> USE_TARGET_NODE_ID =
        DSL.field(DSL.name("target_node_id"), String.class);
    private static final Field<UUID> USE_RELATION_ID =
        DSL.field(DSL.name("relation_id"), UUID.class);
    private static final Field<String> USE_STATUS = DSL.field(DSL.name("status"), String.class);
    private static final Field<Long> USE_REVISION = DSL.field(DSL.name("revision"), Long.class);
    private static final Field<OffsetDateTime> USE_CREATED_AT =
        DSL.field(DSL.name("created_at"), OffsetDateTime.class);
    private static final Field<OffsetDateTime> USE_UPDATED_AT =
        DSL.field(DSL.name("updated_at"), OffsetDateTime.class);
    private static final Field<String> DISPLAY_NAME = DSL.field(DSL.name("display_name"), String.class);
    private static final Field<String> CHANNEL = DSL.field(DSL.name("channel"), String.class);
    private static final Field<String> MERCHANT_NO = DSL.field(DSL.name("merchant_no"), String.class);
    private static final Field<String> CHANNEL_APP_ID = DSL.field(DSL.name("channel_app_id"), String.class);
    private static final Field<String> NOTIFY_URL = DSL.field(DSL.name("notify_url"), String.class);
    private static final Field<String> API_SECRET_REF = DSL.field(DSL.name("api_secret_ref"), String.class);
    private static final Field<String> CERTIFICATE_SECRET_REF =
        DSL.field(DSL.name("certificate_secret_ref"), String.class);
    private static final Field<String> OWNER_APP_CODE = DSL.field(DSL.name("owner_app_code"), String.class);
    private static final Field<String> FRAMEWORK_NODE_ID =
        DSL.field(DSL.name("framework_node_id"), String.class);
    private static final Field<String> STATUS = DSL.field(DSL.name("status"), String.class);
    private static final Field<Long> REVISION = DSL.field(DSL.name("revision"), Long.class);
    private static final Field<OffsetDateTime> CREATED_AT =
        DSL.field(DSL.name("created_at"), OffsetDateTime.class);
    private static final Field<OffsetDateTime> UPDATED_AT =
        DSL.field(DSL.name("updated_at"), OffsetDateTime.class);

    private static final Table<?> ORDER = DSL.table(DSL.name("fw_plugin_payment_order"));
    private static final Field<String> ORDER_ID = DSL.field(DSL.name("order_id"), String.class);
    private static final Field<Long> AMOUNT_MINOR = DSL.field(DSL.name("amount_minor"), Long.class);
    private static final Field<String> CURRENCY = DSL.field(DSL.name("currency"), String.class);
    private static final Field<String> SUBJECT = DSL.field(DSL.name("subject"), String.class);
    private static final Field<String> BIZ_REF = DSL.field(DSL.name("biz_ref"), String.class);
    private static final Field<JSONB> PAYLOAD_JSON = DSL.field(DSL.name("payload_json"), JSONB.class);
    private static final Field<String> CHANNEL_TRADE_ID =
        DSL.field(DSL.name("channel_trade_id"), String.class);

    private static final Table<?> REFUND = DSL.table(DSL.name("fw_plugin_payment_refund"));
    private static final Field<String> REFUND_ID = DSL.field(DSL.name("refund_id"), String.class);
    private static final Field<String> REASON = DSL.field(DSL.name("reason"), String.class);
    private static final Field<String> CHANNEL_REFUND_ID =
        DSL.field(DSL.name("channel_refund_id"), String.class);

    private final DSLContext dsl;
    private final NodeRelationService nodeRelations;
    private final ObjectMapper objectMapper;
    private final ObjectProvider<PaymentChannelAdapter> channels;

    public PaymentAccountService(
        DSLContext dsl,
        NodeRelationService nodeRelations,
        ObjectMapper objectMapper,
        ObjectProvider<PaymentChannelAdapter> channels
    ) {
        this.dsl = dsl;
        this.nodeRelations = nodeRelations;
        this.objectMapper = objectMapper;
        this.channels = channels;
    }

    @Override
    @Transactional
    public Account create(
        String accountId,
        String displayName,
        String channel,
        String merchantNo,
        String channelAppId,
        String notifyUrl,
        String apiSecretRef,
        String certificateSecretRef,
        String ownerAppCode
    ) {
        String id = requireAccountId(accountId);
        String name = requireDisplayName(displayName);
        String ch = PaymentCodes.requireChannel(channel);
        String owner = requireOwnerAppCode(ownerAppCode);
        String no = requireMerchantNo(merchantNo);
        String appId = optionalText(channelAppId, 128, "channelAppId");
        String notify = optionalText(notifyUrl, 500, "notifyUrl");
        String apiRef = SecretRefs.requireHandle(apiSecretRef, "apiSecretRef");
        String certRef = null;
        if (certificateSecretRef != null && !certificateSecretRef.isBlank())
            certRef = SecretRefs.requireHandle(certificateSecretRef, "certificateSecretRef");

        if (dsl.fetchExists(dsl.selectOne().from(ACCOUNT)
            .where(OWNER_APP_CODE.eq(owner).and(ACCOUNT_ID_COL.eq(id)))))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Account already exists");

        OffsetDateTime now = OffsetDateTime.now();
        dsl.insertInto(ACCOUNT)
            .set(ACCOUNT_ID_COL, id)
            .set(DISPLAY_NAME, name)
            .set(CHANNEL, ch)
            .set(MERCHANT_NO, no)
            .set(CHANNEL_APP_ID, appId)
            .set(NOTIFY_URL, notify)
            .set(API_SECRET_REF, apiRef)
            .set(CERTIFICATE_SECRET_REF, certRef)
            .set(OWNER_APP_CODE, owner)
            .setNull(FRAMEWORK_NODE_ID)
            .set(STATUS, PaymentCodes.STATUS_ACTIVE)
            .set(REVISION, 1L)
            .set(CREATED_AT, now)
            .set(UPDATED_AT, now)
            .execute();
        return findActive(id, owner).orElseThrow();
    }

    @Override
    @Transactional
    public Account update(
        String accountId,
        String displayName,
        String merchantNo,
        String channelAppId,
        String notifyUrl,
        String apiSecretRef,
        String certificateSecretRef,
        long expectedRevision,
        String ownerAppCode
    ) {
        String id = requireAccountId(accountId);
        String owner = requireOwnerAppCode(ownerAppCode);
        requireActiveForUpdate(id, owner, expectedRevision);
        String name = requireDisplayName(displayName);
        String no = requireMerchantNo(merchantNo);
        String appId = optionalText(channelAppId, 128, "channelAppId");
        String notify = optionalText(notifyUrl, 500, "notifyUrl");
        String apiRef = SecretRefs.requireHandle(apiSecretRef, "apiSecretRef");
        String certRef = null;
        if (certificateSecretRef != null && !certificateSecretRef.isBlank())
            certRef = SecretRefs.requireHandle(certificateSecretRef, "certificateSecretRef");

        int updated = dsl.update(ACCOUNT)
            .set(DISPLAY_NAME, name)
            .set(MERCHANT_NO, no)
            .set(CHANNEL_APP_ID, appId)
            .set(NOTIFY_URL, notify)
            .set(API_SECRET_REF, apiRef)
            .set(CERTIFICATE_SECRET_REF, certRef)
            .set(REVISION, expectedRevision + 1)
            .set(UPDATED_AT, currentOffsetDateTime())
            .where(OWNER_APP_CODE.eq(owner)
                .and(ACCOUNT_ID_COL.eq(id))
                .and(STATUS.eq(PaymentCodes.STATUS_ACTIVE))
                .and(REVISION.eq(expectedRevision)))
            .execute();
        if (updated != 1)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Account revision conflict");
        return findActive(id, owner).orElseThrow();
    }

    @Override
    @Transactional
    public Account disable(String accountId, long expectedRevision, String ownerAppCode) {
        String id = requireAccountId(accountId);
        String owner = requireOwnerAppCode(ownerAppCode);
        requireActiveForUpdate(id, owner, expectedRevision);
        int updated = dsl.update(ACCOUNT)
            .set(STATUS, PaymentCodes.STATUS_DISABLED)
            .set(REVISION, expectedRevision + 1)
            .set(UPDATED_AT, currentOffsetDateTime())
            .where(OWNER_APP_CODE.eq(owner)
                .and(ACCOUNT_ID_COL.eq(id))
                .and(STATUS.eq(PaymentCodes.STATUS_ACTIVE))
                .and(REVISION.eq(expectedRevision)))
            .execute();
        if (updated != 1)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Account revision conflict");
        Record row = dsl.selectFrom(ACCOUNT)
            .where(OWNER_APP_CODE.eq(owner).and(ACCOUNT_ID_COL.eq(id)))
            .fetchOne();
        if (row == null)
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Account not found");
        return toView(row);
    }

    @Override
    @Transactional
    public Account bindFrameworkNode(
        String accountId, String frameworkNodeId, long expectedRevision, String ownerAppCode
    ) {
        String id = requireAccountId(accountId);
        String owner = requireOwnerAppCode(ownerAppCode);
        String nodeId = requireNodeId(frameworkNodeId, "frameworkNodeId");
        requireActiveForUpdate(id, owner, expectedRevision);
        if (dsl.fetchExists(dsl.selectOne().from(ACCOUNT)
            .where(FRAMEWORK_NODE_ID.eq(nodeId)
                .and(DSL.not(OWNER_APP_CODE.eq(owner).and(ACCOUNT_ID_COL.eq(id)))))))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "frameworkNodeId already bound");
        int updated = dsl.update(ACCOUNT)
            .set(FRAMEWORK_NODE_ID, nodeId)
            .set(REVISION, expectedRevision + 1)
            .set(UPDATED_AT, currentOffsetDateTime())
            .where(OWNER_APP_CODE.eq(owner)
                .and(ACCOUNT_ID_COL.eq(id))
                .and(STATUS.eq(PaymentCodes.STATUS_ACTIVE))
                .and(REVISION.eq(expectedRevision)))
            .execute();
        if (updated != 1)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Account revision conflict");
        return findActive(id, owner).orElseThrow();
    }

    @Override
    @Transactional
    public Account clearFrameworkNode(String accountId, long expectedRevision, String ownerAppCode) {
        String id = requireAccountId(accountId);
        String owner = requireOwnerAppCode(ownerAppCode);
        requireActiveForUpdate(id, owner, expectedRevision);
        int updated = dsl.update(ACCOUNT)
            .setNull(FRAMEWORK_NODE_ID)
            .set(REVISION, expectedRevision + 1)
            .set(UPDATED_AT, currentOffsetDateTime())
            .where(OWNER_APP_CODE.eq(owner)
                .and(ACCOUNT_ID_COL.eq(id))
                .and(STATUS.eq(PaymentCodes.STATUS_ACTIVE))
                .and(REVISION.eq(expectedRevision)))
            .execute();
        if (updated != 1)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Account revision conflict");
        return findActive(id, owner).orElseThrow();
    }

    @Override
    @Transactional(readOnly = true)
    public List<Account> listActive(String channel, String ownerAppCode) {
        Condition condition = STATUS.eq(PaymentCodes.STATUS_ACTIVE);
        if (channel != null && !channel.isBlank())
            condition = condition.and(CHANNEL.eq(PaymentCodes.requireChannel(channel)));
        String ownerFilter = resolveOwnerFilter(ownerAppCode);
        if (ownerFilter != null)
            condition = condition.and(OWNER_APP_CODE.eq(ownerFilter));
        return dsl.selectFrom(ACCOUNT)
            .where(condition)
            .orderBy(OWNER_APP_CODE.asc(), ACCOUNT_ID_COL.asc())
            .fetch(this::toView);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Account> findActive(String accountId) {
        String id = requireAccountId(accountId);
        // ADR-0165: accountId is APP-local; id-only is ambiguous when multiple owners share the name.
        var rows = dsl.selectFrom(ACCOUNT)
            .where(ACCOUNT_ID_COL.eq(id).and(STATUS.eq(PaymentCodes.STATUS_ACTIVE)))
            .fetch(this::toView);
        if (rows.size() != 1)
            return Optional.empty();
        return Optional.of(rows.get(0));
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Account> findActive(String accountId, String ownerAppCode) {
        if (ownerAppCode == null || ownerAppCode.isBlank())
            return Optional.empty();
        String id = requireAccountId(accountId);
        String owner = ownerAppCode.trim();
        Record row = dsl.selectFrom(ACCOUNT)
            .where(OWNER_APP_CODE.eq(owner)
                .and(ACCOUNT_ID_COL.eq(id))
                .and(STATUS.eq(PaymentCodes.STATUS_ACTIVE)))
            .fetchOne();
        return Optional.ofNullable(row).map(this::toView);
    }

    @Override
    @Transactional
    public ScopeBinding bindScope(
        String scopeRef, String accountId, String ownerAppCode, String sourceNodeId
    ) {
        String scope = requireScopeRef(scopeRef);
        String account = requireAccountId(accountId);
        String owner = requireOwnerAppCode(ownerAppCode);
        Account active = findActive(account, owner)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST, "accountId not found or inactive"));
        String source = normalizeOptionalNodeId(sourceNodeId, "sourceNodeId");
        String target = null;
        if (source != null) {
            if (active.frameworkNodeId() == null || active.frameworkNodeId().isBlank())
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "account frameworkNodeId required when sourceNodeId is set");
            target = active.frameworkNodeId();
        }
        OffsetDateTime now = OffsetDateTime.now();
        Record existing = dsl.selectFrom(USE)
            .where(USE_OWNER_APP_CODE.eq(owner)
                .and(USE_SCOPE_REF.eq(scope))
                .and(USE_ACCOUNT_ID.eq(account)))
            .forUpdate()
            .fetchOne();
        if (existing != null) {
            if (PaymentCodes.STATUS_ACTIVE.equals(existing.get(USE_STATUS)))
                throw new ResponseStatusException(HttpStatus.CONFLICT, "Binding already active");
            var update = dsl.update(USE)
                .set(USE_STATUS, PaymentCodes.STATUS_ACTIVE)
                .set(USE_REVISION, existing.get(USE_REVISION) + 1)
                .set(USE_UPDATED_AT, now);
            if (source != null) {
                update.set(USE_SOURCE_NODE_ID, source).set(USE_TARGET_NODE_ID, target);
            } else {
                update.setNull(USE_SOURCE_NODE_ID).setNull(USE_TARGET_NODE_ID);
            }
            int updated = update.where(USE_OWNER_APP_CODE.eq(owner)
                    .and(USE_SCOPE_REF.eq(scope))
                    .and(USE_ACCOUNT_ID.eq(account))
                    .and(USE_REVISION.eq(existing.get(USE_REVISION))))
                .execute();
            if (updated != 1)
                throw new ResponseStatusException(HttpStatus.CONFLICT, "Binding revision conflict");
            ScopeBinding bound = bindingOf(scope, account, owner);
            return source == null ? bound : materializeRelation(scope, account, owner, bound.revision());
        }
        var insert = dsl.insertInto(USE)
            .set(USE_SCOPE_REF, scope)
            .set(USE_ACCOUNT_ID, account)
            .set(USE_OWNER_APP_CODE, owner)
            .set(USE_STATUS, PaymentCodes.STATUS_ACTIVE)
            .set(USE_REVISION, 1L)
            .set(USE_CREATED_AT, now)
            .set(USE_UPDATED_AT, now);
        if (source != null) {
            insert.set(USE_SOURCE_NODE_ID, source).set(USE_TARGET_NODE_ID, target);
        } else {
            insert.setNull(USE_SOURCE_NODE_ID).setNull(USE_TARGET_NODE_ID);
        }
        insert.execute();
        ScopeBinding bound = bindingOf(scope, account, owner);
        return source == null ? bound : materializeRelation(scope, account, owner, bound.revision());
    }

    @Override
    @Transactional
    public ScopeBinding unbindScope(
        String scopeRef, String accountId, String ownerAppCode, long expectedRevision
    ) {
        String scope = requireScopeRef(scopeRef);
        String account = requireAccountId(accountId);
        String owner = requireOwnerAppCode(ownerAppCode);
        if (expectedRevision < 1)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "expectedRevision must be positive");
        Record current = dsl.selectFrom(USE)
            .where(USE_OWNER_APP_CODE.eq(owner)
                .and(USE_SCOPE_REF.eq(scope))
                .and(USE_ACCOUNT_ID.eq(account)))
            .forUpdate()
            .fetchOne();
        if (current == null)
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Binding not found");
        if (!PaymentCodes.STATUS_ACTIVE.equals(current.get(USE_STATUS)))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Binding is not active");
        Long revision = current.get(USE_REVISION);
        if (revision == null || revision != expectedRevision)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Binding revision conflict");

        UUID relationId = current.get(USE_RELATION_ID);
        if (relationId != null)
            nodeRelations.revokePlatformManagedIfPresent(relationId);

        int updated = dsl.update(USE)
            .set(USE_STATUS, PaymentCodes.STATUS_DISABLED)
            .set(USE_REVISION, expectedRevision + 1)
            .set(USE_UPDATED_AT, currentOffsetDateTime())
            .where(USE_OWNER_APP_CODE.eq(owner)
                .and(USE_SCOPE_REF.eq(scope))
                .and(USE_ACCOUNT_ID.eq(account))
                .and(USE_STATUS.eq(PaymentCodes.STATUS_ACTIVE))
                .and(USE_REVISION.eq(expectedRevision)))
            .execute();
        if (updated != 1)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Binding revision conflict");
        Record row = dsl.selectFrom(USE)
            .where(USE_OWNER_APP_CODE.eq(owner)
                .and(USE_SCOPE_REF.eq(scope))
                .and(USE_ACCOUNT_ID.eq(account)))
            .fetchOne();
        if (row == null)
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Binding not found");
        return toBinding(row);
    }

    @Override
    @Transactional
    public ScopeBinding reifyScope(
        String scopeRef,
        String accountId,
        String ownerAppCode,
        String sourceNodeId,
        long expectedRevision
    ) {
        String scope = requireScopeRef(scopeRef);
        String account = requireAccountId(accountId);
        String owner = requireOwnerAppCode(ownerAppCode);
        String source = requireNodeId(sourceNodeId, "sourceNodeId");
        if (expectedRevision < 1)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "expectedRevision must be positive");
        Account active = findActive(account, owner)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST, "accountId not found or inactive"));
        if (active.frameworkNodeId() == null || active.frameworkNodeId().isBlank())
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "account frameworkNodeId is required");
        int updated = dsl.update(USE)
            .set(USE_SOURCE_NODE_ID, source)
            .set(USE_TARGET_NODE_ID, active.frameworkNodeId())
            .set(USE_REVISION, expectedRevision + 1)
            .set(USE_UPDATED_AT, currentOffsetDateTime())
            .where(USE_OWNER_APP_CODE.eq(owner)
                .and(USE_SCOPE_REF.eq(scope))
                .and(USE_ACCOUNT_ID.eq(account))
                .and(USE_STATUS.eq(PaymentCodes.STATUS_ACTIVE))
                .and(USE_REVISION.eq(expectedRevision)))
            .execute();
        if (updated != 1)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Binding revision conflict");
        return materializeRelation(scope, account, owner, expectedRevision + 1);
    }

    @Override
    @Transactional
    public ScopeBinding materializeRelation(
        String scopeRef, String accountId, String ownerAppCode, long expectedRevision
    ) {
        String scope = requireScopeRef(scopeRef);
        String account = requireAccountId(accountId);
        String owner = requireOwnerAppCode(ownerAppCode);
        if (expectedRevision < 1)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "expectedRevision must be positive");
        Record row = dsl.selectFrom(USE)
            .where(USE_OWNER_APP_CODE.eq(owner)
                .and(USE_SCOPE_REF.eq(scope))
                .and(USE_ACCOUNT_ID.eq(account)))
            .forUpdate()
            .fetchOne();
        if (row == null)
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Binding not found");
        if (!PaymentCodes.STATUS_ACTIVE.equals(row.get(USE_STATUS)))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Binding is not active");
        Long currentRevision = row.get(USE_REVISION);
        if (currentRevision == null || currentRevision != expectedRevision)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Binding revision conflict");
        String sourceText = row.get(USE_SOURCE_NODE_ID);
        String targetText = row.get(USE_TARGET_NODE_ID);
        if (sourceText == null || sourceText.isBlank() || targetText == null || targetText.isBlank())
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                "sourceNodeId and targetNodeId projections are required");
        Account active = findActive(account, owner)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST, "accountId not found or inactive"));
        if (active.frameworkNodeId() == null || !active.frameworkNodeId().equals(targetText))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                "account frameworkNodeId must match targetNodeId projection");

        UUID sourceNodeId = parseUuid(sourceText, "sourceNodeId");
        UUID targetNodeId = parseUuid(targetText, "targetNodeId");
        UUID existingRelationId = row.get(USE_RELATION_ID);
        if (existingRelationId != null) {
            try {
                NodeRelationDtos.RelationView existing = nodeRelations.get(existingRelationId);
                if ("ACTIVE".equals(existing.status())
                    && sourceNodeId.equals(existing.sourceNodeId())
                    && targetNodeId.equals(existing.targetNodeId())
                    && PaymentCodes.RELATION_USES.equals(existing.relationType())) {
                    return toBinding(row);
                }
            } catch (ResponseStatusException ignored) {
                // recreate when prior mirror is missing or incompatible
            }
        }

        NodeRelationDtos.RelationView created = nodeRelations.materializePlatformOnly(
            new NodeRelationDtos.CreateRequest(
                sourceNodeId,
                PaymentCodes.RELATION_USES,
                targetNodeId,
                PlatformBootstrap.PLATFORM_NODE_ID,
                null,
                null,
                objectMapper.createObjectNode()));

        int updated = dsl.update(USE)
            .set(USE_RELATION_ID, created.id())
            .set(USE_REVISION, expectedRevision + 1)
            .set(USE_UPDATED_AT, currentOffsetDateTime())
            .where(USE_OWNER_APP_CODE.eq(owner)
                .and(USE_SCOPE_REF.eq(scope))
                .and(USE_ACCOUNT_ID.eq(account))
                .and(USE_STATUS.eq(PaymentCodes.STATUS_ACTIVE))
                .and(USE_REVISION.eq(expectedRevision)))
            .execute();
        if (updated != 1)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Binding revision conflict");
        return bindingOf(scope, account, owner);
    }

    @Override
    @Transactional(readOnly = true)
    public List<ScopeBinding> listActiveBindingsByScope(String scopeRef) {
        String scope = requireScopeRef(scopeRef);
        return dsl.selectFrom(USE)
            .where(USE_SCOPE_REF.eq(scope).and(USE_STATUS.eq(PaymentCodes.STATUS_ACTIVE)))
            .orderBy(USE_OWNER_APP_CODE.asc(), USE_ACCOUNT_ID.asc())
            .fetch(this::toBinding);
    }

    @Override
    @Transactional
    public Order appendAcceptedOrder(
        String orderId,
        String accountId,
        String ownerAppCode,
        long amountMinor,
        String currency,
        String subject,
        String bizRef,
        String payloadJson
    ) {
        String oid = requireOrderId(orderId);
        String account = requireAccountId(accountId);
        String owner = requireOwnerAppCode(ownerAppCode);
        if (findActive(account, owner).isEmpty())
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "accountId not found or inactive");
        if (amountMinor < 1)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "amountMinor must be positive");
        String ccy = requireCurrency(currency);
        String subj = optionalText(subject, 200, "subject");
        String biz = optionalText(bizRef, 128, "bizRef");
        String payload = requirePayload(payloadJson);
        if (dsl.fetchExists(dsl.selectOne().from(ORDER)
            .where(OWNER_APP_CODE.eq(owner).and(ORDER_ID.eq(oid)))))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Order already exists");
        OffsetDateTime now = OffsetDateTime.now();
        dsl.insertInto(ORDER)
            .set(ORDER_ID, oid)
            .set(ACCOUNT_ID_COL, account)
            .set(OWNER_APP_CODE, owner)
            .set(AMOUNT_MINOR, amountMinor)
            .set(CURRENCY, ccy)
            .set(SUBJECT, subj)
            .set(BIZ_REF, biz)
            .set(PAYLOAD_JSON, JSONB.valueOf(payload))
            .set(STATUS, PaymentCodes.ORDER_ACCEPTED)
            .set(REVISION, 1L)
            .set(CREATED_AT, now)
            .set(UPDATED_AT, now)
            .execute();
        return findOrder(oid, owner).orElseThrow();
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Order> findOrder(String orderId, String ownerAppCode) {
        String oid = requireOrderId(orderId);
        String owner = requireOwnerAppCode(ownerAppCode);
        return Optional.ofNullable(dsl.selectFrom(ORDER)
                .where(OWNER_APP_CODE.eq(owner).and(ORDER_ID.eq(oid)))
                .fetchOne())
            .map(this::toOrder);
    }

    @Override
    @Transactional(readOnly = true)
    public List<Order> listAcceptedOrders(int limit) {
        if (limit < 1 || limit > 500)
            throw new IllegalArgumentException("limit must be 1..500");
        return dsl.selectFrom(ORDER)
            .where(STATUS.eq(PaymentCodes.ORDER_ACCEPTED))
            .orderBy(CREATED_AT.asc())
            .limit(limit)
            .fetch(this::toOrder);
    }

    @Override
    @Transactional
    public Order markOrderCompleted(
        String orderId, String ownerAppCode, long expectedRevision, String channelTradeId
    ) {
        String tradeId = requireChannelEvidenceId(channelTradeId, "channelTradeId");
        return transitionOrder(orderId, ownerAppCode, expectedRevision,
            PaymentCodes.ORDER_ACCEPTED, PaymentCodes.ORDER_COMPLETED, tradeId);
    }

    @Override
    @Transactional
    public Order markOrderFailed(String orderId, String ownerAppCode, long expectedRevision) {
        return transitionOrder(orderId, ownerAppCode, expectedRevision,
            PaymentCodes.ORDER_ACCEPTED, PaymentCodes.ORDER_FAILED, null);
    }

    @Override
    @Transactional(readOnly = true)
    public PrepayOutcome prepayOrder(
        String orderId, String ownerAppCode, String buyerRef, String clientIp, String payMode
    ) {
        String owner = requireOwnerAppCode(ownerAppCode);
        Order order = findOrder(requireOrderId(orderId), owner)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "order not found"));
        if (!PaymentCodes.ORDER_ACCEPTED.equals(order.status()))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "order must be ACCEPTED");
        Account account = findActive(order.accountId(), owner)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.CONFLICT, "account inactive"));
        String mode = PaymentPayModes.require(payMode);
        if (PaymentPayModes.JSAPI.equals(mode) && (buyerRef == null || buyerRef.isBlank()))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "buyerRef is required for JSAPI");
        PaymentChannelAdapter.PrepayResult prepaid = requireChannel().prepay(
            order, account, buyerRef, clientIp, mode);
        return new PrepayOutcome(
            order.orderId(), prepaid.prepayId(), prepaid.clientParamsJson(),
            order.status(), order.revision());
    }

    @Override
    @Transactional
    public Order completeFromChannelNotify(String accountId, String ownerAppCode, String rawBody) {
        String owner = requireOwnerAppCode(ownerAppCode);
        Account account = findActive(requireAccountId(accountId), owner)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "account not found"));
        PaymentChannelAdapter.NotifyResult notified = requireChannel().verifyNotify(account, rawBody);
        Order order = findOrder(notified.orderId(), owner)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "order not found"));
        if (!account.accountId().equals(order.accountId()))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "notify account mismatch");
        PaymentNotifyGuard.requireAmountMatches(order, notified);
        if (PaymentNotifyGuard.isIdempotentCompletedReplay(order, notified))
            return order;
        if (PaymentCodes.ORDER_COMPLETED.equals(order.status()))
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                "order already completed with different channelTradeId");
        if (!PaymentCodes.ORDER_ACCEPTED.equals(order.status()))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "order must be ACCEPTED");
        return markOrderCompleted(order.orderId(), owner, order.revision(), notified.channelTradeId());
    }

    @Override
    @Transactional
    public ChargeCodeOutcome chargeWithAuthCode(
        String orderId, String ownerAppCode, String authCode, String clientIp
    ) {
        String owner = requireOwnerAppCode(ownerAppCode);
        Order order = findOrder(requireOrderId(orderId), owner)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "order not found"));
        if (PaymentCodes.ORDER_COMPLETED.equals(order.status()))
            return new ChargeCodeOutcome(
                order.orderId(), true, false, order.channelTradeId(), null,
                order.status(), order.revision());
        if (!PaymentCodes.ORDER_ACCEPTED.equals(order.status()))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "order must be ACCEPTED");
        if (authCode == null || authCode.isBlank())
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "authCode is required");
        Account account = findActive(order.accountId(), owner)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.CONFLICT, "account inactive"));
        PaymentChannelAdapter.ChargeCodeResult charged =
            requireChannel().chargeCode(order, account, authCode, clientIp);
        if (charged.paid()) {
            Order completed = markOrderCompleted(
                order.orderId(), owner, order.revision(), charged.channelTradeId());
            return new ChargeCodeOutcome(
                completed.orderId(), true, false, completed.channelTradeId(), null,
                completed.status(), completed.revision());
        }
        return new ChargeCodeOutcome(
            order.orderId(), false, true, null, charged.pendingCode(),
            order.status(), order.revision());
    }

    @Override
    @Transactional
    public SyncChannelOutcome syncFromChannel(String orderId, String ownerAppCode) {
        String owner = requireOwnerAppCode(ownerAppCode);
        Order order = findOrder(requireOrderId(orderId), owner)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "order not found"));
        if (PaymentCodes.ORDER_COMPLETED.equals(order.status()))
            return new SyncChannelOutcome(
                order.orderId(), true, false, order.channelTradeId(), "COMPLETED",
                order.status(), order.revision());
        if (!PaymentCodes.ORDER_ACCEPTED.equals(order.status()))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "order must be ACCEPTED");
        Account account = findActive(order.accountId(), owner)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.CONFLICT, "account inactive"));
        PaymentChannelAdapter.QueryOrderResult queried = requireChannel().queryOrder(order, account);
        if (queried.paid()) {
            Order completed = markOrderCompleted(
                order.orderId(), owner, order.revision(), queried.channelTradeId());
            return new SyncChannelOutcome(
                completed.orderId(), true, false, completed.channelTradeId(), queried.tradeState(),
                completed.status(), completed.revision());
        }
        return new SyncChannelOutcome(
            order.orderId(), false, queried.pending(), null, queried.tradeState(),
            order.status(), order.revision());
    }

    @Override
    @Transactional
    public CloseChannelOutcome closeOnChannel(String orderId, String ownerAppCode) {
        String owner = requireOwnerAppCode(ownerAppCode);
        Order order = findOrder(requireOrderId(orderId), owner)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "order not found"));
        if (PaymentCodes.ORDER_FAILED.equals(order.status()))
            return new CloseChannelOutcome(order.orderId(), true, order.status(), order.revision());
        if (PaymentCodes.ORDER_COMPLETED.equals(order.status()))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "completed order cannot be closed");
        if (!PaymentCodes.ORDER_ACCEPTED.equals(order.status()))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "order must be ACCEPTED");
        Account account = findActive(order.accountId(), owner)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.CONFLICT, "account inactive"));
        requireChannel().closeOrder(order, account);
        Order failed = markOrderFailed(order.orderId(), owner, order.revision());
        return new CloseChannelOutcome(failed.orderId(), true, failed.status(), failed.revision());
    }

    @Override
    @Transactional
    public CancelChannelOutcome cancelOnChannel(String orderId, String ownerAppCode) {
        String owner = requireOwnerAppCode(ownerAppCode);
        Order order = findOrder(requireOrderId(orderId), owner)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "order not found"));
        if (PaymentCodes.ORDER_FAILED.equals(order.status()))
            return new CancelChannelOutcome(order.orderId(), true, order.status(), order.revision());
        if (PaymentCodes.ORDER_COMPLETED.equals(order.status()))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "completed order cannot be cancelled");
        if (!PaymentCodes.ORDER_ACCEPTED.equals(order.status()))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "order must be ACCEPTED");
        Account account = findActive(order.accountId(), owner)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.CONFLICT, "account inactive"));
        requireChannel().cancelOrder(order, account);
        Order failed = markOrderFailed(order.orderId(), owner, order.revision());
        return new CancelChannelOutcome(failed.orderId(), true, failed.status(), failed.revision());
    }

    private PaymentChannelAdapter requireChannel() {
        PaymentChannelAdapter adapter = channels.getIfAvailable();
        if (adapter == null)
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                "PaymentChannelAdapter is not configured");
        return adapter;
    }

    @Override
    @Transactional
    public Refund appendAcceptedRefund(
        String refundId,
        String orderId,
        String ownerAppCode,
        long amountMinor,
        String reason,
        String payloadJson
    ) {
        String rid = requireRefundId(refundId);
        String oid = requireOrderId(orderId);
        String owner = requireOwnerAppCode(ownerAppCode);
        if (findOrder(oid, owner).isEmpty())
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "orderId not found");
        if (amountMinor < 1)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "amountMinor must be positive");
        String why = optionalText(reason, 500, "reason");
        String payload = requirePayload(payloadJson);
        if (dsl.fetchExists(dsl.selectOne().from(REFUND)
            .where(OWNER_APP_CODE.eq(owner).and(REFUND_ID.eq(rid)))))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Refund already exists");
        OffsetDateTime now = OffsetDateTime.now();
        dsl.insertInto(REFUND)
            .set(REFUND_ID, rid)
            .set(ORDER_ID, oid)
            .set(OWNER_APP_CODE, owner)
            .set(AMOUNT_MINOR, amountMinor)
            .set(REASON, why)
            .set(PAYLOAD_JSON, JSONB.valueOf(payload))
            .set(STATUS, PaymentCodes.REFUND_ACCEPTED)
            .set(REVISION, 1L)
            .set(CREATED_AT, now)
            .set(UPDATED_AT, now)
            .execute();
        return findRefund(rid, owner).orElseThrow();
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Refund> findRefund(String refundId, String ownerAppCode) {
        String rid = requireRefundId(refundId);
        String owner = requireOwnerAppCode(ownerAppCode);
        return Optional.ofNullable(dsl.selectFrom(REFUND)
                .where(OWNER_APP_CODE.eq(owner).and(REFUND_ID.eq(rid)))
                .fetchOne())
            .map(this::toRefund);
    }

    @Override
    @Transactional(readOnly = true)
    public List<Refund> listAcceptedRefunds(int limit) {
        if (limit < 1 || limit > 500)
            throw new IllegalArgumentException("limit must be 1..500");
        return dsl.selectFrom(REFUND)
            .where(STATUS.eq(PaymentCodes.REFUND_ACCEPTED))
            .orderBy(CREATED_AT.asc())
            .limit(limit)
            .fetch(this::toRefund);
    }

    @Override
    @Transactional
    public Refund markRefundCompleted(
        String refundId, String ownerAppCode, long expectedRevision, String channelRefundId
    ) {
        String evidence = requireChannelEvidenceId(channelRefundId, "channelRefundId");
        return transitionRefund(refundId, ownerAppCode, expectedRevision,
            PaymentCodes.REFUND_ACCEPTED, PaymentCodes.REFUND_COMPLETED, evidence);
    }

    @Override
    @Transactional
    public Refund markRefundFailed(String refundId, String ownerAppCode, long expectedRevision) {
        return transitionRefund(refundId, ownerAppCode, expectedRevision,
            PaymentCodes.REFUND_ACCEPTED, PaymentCodes.REFUND_FAILED, null);
    }

    @Override
    @Transactional
    public Refund executeChannelRefund(String refundId, String ownerAppCode) {
        String owner = requireOwnerAppCode(ownerAppCode);
        Refund refund = findRefund(requireRefundId(refundId), owner)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "refund not found"));
        if (!PaymentCodes.REFUND_ACCEPTED.equals(refund.status()))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "refund must be ACCEPTED");
        Order order = findOrder(refund.orderId(), owner)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "order not found"));
        if (!PaymentCodes.ORDER_COMPLETED.equals(order.status()))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "order must be COMPLETED");
        Account account = findActive(order.accountId(), owner)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.CONFLICT, "account inactive"));
        PaymentChannelAdapter.RefundResult refunded = requireChannel().refund(refund, order, account);
        return markRefundCompleted(refund.refundId(), owner, refund.revision(), refunded.channelRefundId());
    }

    @Override
    @Transactional
    public SyncRefundOutcome syncRefundFromChannel(String refundId, String ownerAppCode) {
        String owner = requireOwnerAppCode(ownerAppCode);
        Refund refund = findRefund(requireRefundId(refundId), owner)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "refund not found"));
        if (PaymentCodes.REFUND_COMPLETED.equals(refund.status()))
            return new SyncRefundOutcome(
                refund.refundId(), true, false, refund.channelRefundId(), "COMPLETED",
                refund.status(), refund.revision());
        if (!PaymentCodes.REFUND_ACCEPTED.equals(refund.status()))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "refund must be ACCEPTED");
        Order order = findOrder(refund.orderId(), owner)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "order not found"));
        Account account = findActive(order.accountId(), owner)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.CONFLICT, "account inactive"));
        PaymentChannelAdapter.QueryRefundResult queried =
            requireChannel().queryRefund(refund, order, account);
        if (queried.refunded()) {
            Refund completed = markRefundCompleted(
                refund.refundId(), owner, refund.revision(), queried.channelRefundId());
            return new SyncRefundOutcome(
                completed.refundId(), true, false, completed.channelRefundId(), queried.refundState(),
                completed.status(), completed.revision());
        }
        return new SyncRefundOutcome(
            refund.refundId(), false, queried.pending(), null, queried.refundState(),
            refund.status(), refund.revision());
    }

    @Override
    @Transactional(readOnly = true)
    public DownloadBillOutcome downloadBill(
        String accountId, String ownerAppCode, String billDate, String billType
    ) {
        String owner = requireOwnerAppCode(ownerAppCode);
        Account account = findActive(requireAccountId(accountId), owner)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.CONFLICT, "account inactive"));
        if (billDate == null || billDate.isBlank())
            throw new IllegalArgumentException("billDate is required");
        String normalizedDate = normalizeBillDate(billDate);
        PaymentChannelAdapter.DownloadBillResult downloaded =
            requireChannel().downloadBill(account, normalizedDate, billType);
        return new DownloadBillOutcome(
            account.accountId(),
            normalizedDate,
            downloaded.billType(),
            downloaded.delivery(),
            downloaded.content(),
            downloaded.downloadUrl());
    }

    @Override
    @Transactional(readOnly = true)
    public DownloadBillOutcome downloadFundFlow(
        String accountId, String ownerAppCode, String billDate, String billType
    ) {
        String owner = requireOwnerAppCode(ownerAppCode);
        Account account = findActive(requireAccountId(accountId), owner)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.CONFLICT, "account inactive"));
        if (billDate == null || billDate.isBlank())
            throw new IllegalArgumentException("billDate is required");
        String normalizedDate = normalizeBillDate(billDate);
        PaymentChannelAdapter.DownloadBillResult downloaded =
            requireChannel().downloadFundFlow(account, normalizedDate, billType);
        return new DownloadBillOutcome(
            account.accountId(),
            normalizedDate,
            downloaded.billType(),
            downloaded.delivery(),
            downloaded.content(),
            downloaded.downloadUrl());
    }

    static String normalizeBillDate(String billDate) {
        String trimmed = billDate.trim();
        if (trimmed.matches("\\d{4}-\\d{2}-\\d{2}"))
            return trimmed;
        if (trimmed.matches("\\d{8}"))
            return trimmed.substring(0, 4) + "-" + trimmed.substring(4, 6) + "-" + trimmed.substring(6, 8);
        throw new IllegalArgumentException("billDate must be yyyy-MM-dd or yyyyMMdd");
    }

    private Order transitionOrder(
        String orderId,
        String ownerAppCode,
        long expectedRevision,
        String fromStatus,
        String toStatus,
        String channelTradeId
    ) {
        String oid = requireOrderId(orderId);
        String owner = requireOwnerAppCode(ownerAppCode);
        if (expectedRevision < 1)
            throw new IllegalArgumentException("expectedRevision must be positive");
        Order current = findOrder(oid, owner)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Order not found"));
        if (!fromStatus.equals(current.status()))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Order revision conflict");
        if (current.revision() != expectedRevision)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Order revision conflict");
        var update = dsl.update(ORDER)
            .set(STATUS, toStatus)
            .set(REVISION, expectedRevision + 1)
            .set(UPDATED_AT, currentOffsetDateTime());
        if (channelTradeId != null)
            update = update.set(CHANNEL_TRADE_ID, channelTradeId);
        int updated = update
            .where(OWNER_APP_CODE.eq(owner)
                .and(ORDER_ID.eq(oid))
                .and(STATUS.eq(fromStatus))
                .and(REVISION.eq(expectedRevision)))
            .execute();
        if (updated != 1)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Order revision conflict");
        return findOrder(oid, owner).orElseThrow();
    }

    private Refund transitionRefund(
        String refundId,
        String ownerAppCode,
        long expectedRevision,
        String fromStatus,
        String toStatus,
        String channelRefundId
    ) {
        String rid = requireRefundId(refundId);
        String owner = requireOwnerAppCode(ownerAppCode);
        if (expectedRevision < 1)
            throw new IllegalArgumentException("expectedRevision must be positive");
        Refund current = findRefund(rid, owner)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Refund not found"));
        if (!fromStatus.equals(current.status()))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Refund revision conflict");
        if (current.revision() != expectedRevision)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Refund revision conflict");
        var update = dsl.update(REFUND)
            .set(STATUS, toStatus)
            .set(REVISION, expectedRevision + 1)
            .set(UPDATED_AT, currentOffsetDateTime());
        if (channelRefundId != null)
            update = update.set(CHANNEL_REFUND_ID, channelRefundId);
        int updated = update
            .where(OWNER_APP_CODE.eq(owner)
                .and(REFUND_ID.eq(rid))
                .and(STATUS.eq(fromStatus))
                .and(REVISION.eq(expectedRevision)))
            .execute();
        if (updated != 1)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Refund revision conflict");
        return findRefund(rid, owner).orElseThrow();
    }

    private Order toOrder(Record row) {
        JSONB payload = row.get(PAYLOAD_JSON);
        return new Order(
            row.get(ORDER_ID),
            row.get(ACCOUNT_ID_COL),
            row.get(OWNER_APP_CODE),
            row.get(AMOUNT_MINOR),
            row.get(CURRENCY),
            row.get(SUBJECT),
            row.get(BIZ_REF),
            payload == null ? "{}" : payload.data(),
            row.get(STATUS),
            row.get(CHANNEL_TRADE_ID),
            row.get(REVISION),
            row.get(CREATED_AT),
            row.get(UPDATED_AT));
    }

    private Refund toRefund(Record row) {
        JSONB payload = row.get(PAYLOAD_JSON);
        return new Refund(
            row.get(REFUND_ID),
            row.get(ORDER_ID),
            row.get(OWNER_APP_CODE),
            row.get(AMOUNT_MINOR),
            row.get(REASON),
            payload == null ? "{}" : payload.data(),
            row.get(STATUS),
            row.get(CHANNEL_REFUND_ID),
            row.get(REVISION),
            row.get(CREATED_AT),
            row.get(UPDATED_AT));
    }

    private ScopeBinding bindingOf(String scope, String account, String owner) {
        return listActiveBindingsByScope(scope).stream()
            .filter(binding -> account.equals(binding.accountId()) && owner.equals(binding.ownerAppCode()))
            .findFirst()
            .orElseThrow();
    }

    private ScopeBinding toBinding(Record row) {
        UUID relationId = row.get(USE_RELATION_ID);
        return new ScopeBinding(
            row.get(USE_SCOPE_REF),
            row.get(USE_ACCOUNT_ID),
            row.get(USE_OWNER_APP_CODE),
            row.get(USE_SOURCE_NODE_ID),
            row.get(USE_TARGET_NODE_ID),
            relationId == null ? null : relationId.toString(),
            row.get(USE_STATUS),
            row.get(USE_REVISION),
            row.get(USE_CREATED_AT),
            row.get(USE_UPDATED_AT));
    }

    private static UUID parseUuid(String value, String field) {
        try {
            return UUID.fromString(value.trim());
        } catch (IllegalArgumentException exception) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, field + " must be a UUID");
        }
    }

    private Account requireActiveForUpdate(String id, String owner, long expectedRevision) {
        if (expectedRevision < 1)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "expectedRevision must be positive");
        Record row = dsl.selectFrom(ACCOUNT)
            .where(OWNER_APP_CODE.eq(owner).and(ACCOUNT_ID_COL.eq(id)))
            .forUpdate()
            .fetchOne();
        if (row == null)
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Account not found");
        if (!PaymentCodes.STATUS_ACTIVE.equals(row.get(STATUS)))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Account is not active");
        Long currentRevision = row.get(REVISION);
        if (currentRevision == null || currentRevision != expectedRevision)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Account revision conflict");
        return toView(row);
    }

    private Account toView(Record row) {
        return new Account(
            row.get(ACCOUNT_ID_COL),
            row.get(DISPLAY_NAME),
            row.get(CHANNEL),
            row.get(MERCHANT_NO),
            row.get(CHANNEL_APP_ID),
            row.get(NOTIFY_URL),
            row.get(API_SECRET_REF),
            row.get(CERTIFICATE_SECRET_REF),
            row.get(OWNER_APP_CODE),
            row.get(FRAMEWORK_NODE_ID),
            row.get(STATUS),
            row.get(REVISION),
            row.get(CREATED_AT),
            row.get(UPDATED_AT));
    }

    private static String requireAccountId(String accountId) {
        if (accountId == null || accountId.isBlank())
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "accountId is required");
        String id = accountId.trim();
        if (!ACCOUNT_ID.matcher(id).matches())
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "accountId is invalid");
        return id;
    }

    private static String requireScopeRef(String scopeRef) {
        if (scopeRef == null || scopeRef.isBlank())
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "scopeRef is required");
        String id = scopeRef.trim();
        if (id.length() > 128)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "scopeRef is too long");
        if (!SCOPE_REF_DOTTED.matcher(id).matches() && !SCOPE_REF_UUID.matcher(id).matches())
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "scopeRef is invalid");
        return id;
    }

    private static String requireNodeId(String nodeId, String field) {
        if (nodeId == null || nodeId.isBlank() || nodeId.length() > 64)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, field + " is required (max 64)");
        return nodeId.trim();
    }

    private static String normalizeOptionalNodeId(String nodeId, String field) {
        if (nodeId == null || nodeId.isBlank())
            return null;
        return requireNodeId(nodeId, field);
    }

    private static String requireDisplayName(String displayName) {
        if (displayName == null || displayName.isBlank())
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "displayName is required");
        String name = displayName.trim();
        if (name.length() > 200)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "displayName is too long");
        return name;
    }

    private static String requireMerchantNo(String merchantNo) {
        if (merchantNo == null || merchantNo.isBlank())
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "merchantNo is required");
        String value = merchantNo.trim();
        if (value.length() > 128)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "merchantNo is too long");
        return value;
    }

    /** ADR-0167: AppScope 绑定时强制本 App；未绑定须显式 owner。 */
    private static String requireOwnerAppCode(String ownerAppCode) {
        try {
            return AppScope.resolveOwnerAppCode(ownerAppCode);
        } catch (AppScope.AppScopeRequiredException exception) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, exception.getMessage());
        } catch (AppScope.AppScopeMismatchException exception) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, exception.getMessage());
        }
    }

    private static String resolveOwnerFilter(String ownerAppCode) {
        if (AppScope.isBound())
            return requireOwnerAppCode(ownerAppCode);
        if (ownerAppCode == null || ownerAppCode.isBlank())
            return null;
        return ownerAppCode.trim();
    }

    private static String optionalText(String value, int max, String field) {
        if (value == null || value.isBlank()) return null;
        String text = value.trim();
        if (text.length() > max)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, field + " is too long");
        return text;
    }

    private static String requireOrderId(String orderId) {
        if (orderId == null || orderId.isBlank() || orderId.length() > 64)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "orderId is required (max 64)");
        return orderId.trim();
    }

    private static String requireRefundId(String refundId) {
        if (refundId == null || refundId.isBlank() || refundId.length() > 64)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "refundId is required (max 64)");
        return refundId.trim();
    }

    private static String requireChannelEvidenceId(String value, String field) {
        if (value == null || value.isBlank() || value.length() > 128)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, field + " is required (max 128)");
        return value.trim();
    }

    private static String requireCurrency(String currency) {
        if (currency == null || currency.isBlank())
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "currency is required");
        String value = currency.trim().toUpperCase(Locale.ROOT);
        if (!value.matches("^[A-Z]{3}$"))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "currency must be ISO-4217");
        return value;
    }

    private static String requirePayload(String payloadJson) {
        if (payloadJson == null || payloadJson.isBlank())
            return "{}";
        if (payloadJson.length() > 1_048_576)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "payloadJson exceeds 1MiB");
        return payloadJson;
    }
}
