package io.framework.payment.internal;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.framework.api.payment.PaymentAccountAccess;
import io.framework.api.node.ManagedNodeRelations;
import io.framework.api.secret.SecretHandles;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.JSONB;
import org.jooq.Record;
import org.jooq.impl.DSL;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static io.framework.payment.internal.PaymentAccountRules.normalizeBillDate;
import static io.framework.payment.internal.PaymentAccountRules.normalizeOptionalNodeId;
import static io.framework.payment.internal.PaymentAccountRules.optionalText;
import static io.framework.payment.internal.PaymentAccountRules.parseUuid;
import static io.framework.payment.internal.PaymentAccountRules.requireAccountId;
import static io.framework.payment.internal.PaymentAccountRules.requireChannelEvidenceId;
import static io.framework.payment.internal.PaymentAccountRules.requireCurrency;
import static io.framework.payment.internal.PaymentAccountRules.requireDisplayName;
import static io.framework.payment.internal.PaymentAccountRules.requireMerchantNo;
import static io.framework.payment.internal.PaymentAccountRules.requireNodeId;
import static io.framework.payment.internal.PaymentAccountRules.requireOrderId;
import static io.framework.payment.internal.PaymentAccountRules.requireOwnerAppCode;
import static io.framework.payment.internal.PaymentAccountRules.requirePayload;
import static io.framework.payment.internal.PaymentAccountRules.requireRefundId;
import static io.framework.payment.internal.PaymentAccountRules.requireScopeRef;
import static io.framework.payment.internal.PaymentAccountRules.resolveOwnerFilter;
import static io.framework.payment.internal.PaymentRecordMapper.toAccount;
import static io.framework.payment.internal.PaymentRecordMapper.toBinding;
import static io.framework.payment.internal.PaymentRecordMapper.toOrder;
import static io.framework.payment.internal.PaymentRecordMapper.toRefund;
import static io.framework.payment.internal.PaymentTables.ACCOUNT;
import static io.framework.payment.internal.PaymentTables.ACCOUNT_ID_COL;
import static io.framework.payment.internal.PaymentTables.AMOUNT_MINOR;
import static io.framework.payment.internal.PaymentTables.API_SECRET_REF;
import static io.framework.payment.internal.PaymentTables.BIZ_REF;
import static io.framework.payment.internal.PaymentTables.CERTIFICATE_SECRET_REF;
import static io.framework.payment.internal.PaymentTables.CHANNEL;
import static io.framework.payment.internal.PaymentTables.CHANNEL_APP_ID;
import static io.framework.payment.internal.PaymentTables.CREATED_AT;
import static io.framework.payment.internal.PaymentTables.CURRENCY;
import static io.framework.payment.internal.PaymentTables.DISPLAY_NAME;
import static io.framework.payment.internal.PaymentTables.FRAMEWORK_NODE_ID;
import static io.framework.payment.internal.PaymentTables.MERCHANT_NO;
import static io.framework.payment.internal.PaymentTables.NOTIFY_URL;
import static io.framework.payment.internal.PaymentTables.ORDER;
import static io.framework.payment.internal.PaymentTables.ORDER_ID;
import static io.framework.payment.internal.PaymentTables.OWNER_APP_CODE;
import static io.framework.payment.internal.PaymentTables.PAYLOAD_JSON;
import static io.framework.payment.internal.PaymentTables.REASON;
import static io.framework.payment.internal.PaymentTables.REFUND;
import static io.framework.payment.internal.PaymentTables.REFUND_ID;
import static io.framework.payment.internal.PaymentTables.REVISION;
import static io.framework.payment.internal.PaymentTables.STATUS;
import static io.framework.payment.internal.PaymentTables.SUBJECT;
import static io.framework.payment.internal.PaymentTables.UPDATED_AT;
import static io.framework.payment.internal.PaymentTables.USE;
import static io.framework.payment.internal.PaymentTables.USE_ACCOUNT_ID;
import static io.framework.payment.internal.PaymentTables.USE_CREATED_AT;
import static io.framework.payment.internal.PaymentTables.USE_OWNER_APP_CODE;
import static io.framework.payment.internal.PaymentTables.USE_RELATION_ID;
import static io.framework.payment.internal.PaymentTables.USE_REVISION;
import static io.framework.payment.internal.PaymentTables.USE_SCOPE_REF;
import static io.framework.payment.internal.PaymentTables.USE_SOURCE_NODE_ID;
import static io.framework.payment.internal.PaymentTables.USE_STATUS;
import static io.framework.payment.internal.PaymentTables.USE_TARGET_NODE_ID;
import static io.framework.payment.internal.PaymentTables.USE_UPDATED_AT;
import static org.jooq.impl.DSL.currentOffsetDateTime;

/**
 * 收款账户、下单/退款受理与渠道完成 Host 薄存储（ADR-0038/0051/0057/0064…0067/0087/0165）。
 */
@Service
public class PaymentAccountService implements PaymentAccountAccess {
    private final DSLContext dsl;
    private final ManagedNodeRelations nodeRelations;
    private final ObjectMapper objectMapper;
    private final ObjectProvider<PaymentChannelAdapter> channels;
    private final PaymentStatusTransitions transitions;

    public PaymentAccountService(
        DSLContext dsl,
        ManagedNodeRelations nodeRelations,
        ObjectMapper objectMapper,
        ObjectProvider<PaymentChannelAdapter> channels
    ) {
        this.dsl = dsl;
        this.nodeRelations = nodeRelations;
        this.objectMapper = objectMapper;
        this.channels = channels;
        this.transitions = new PaymentStatusTransitions(dsl);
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
        String apiRef = SecretHandles.requireHandle(apiSecretRef, "apiSecretRef");
        String certRef = null;
        if (certificateSecretRef != null && !certificateSecretRef.isBlank())
            certRef = SecretHandles.requireHandle(certificateSecretRef, "certificateSecretRef");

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
        String apiRef = SecretHandles.requireHandle(apiSecretRef, "apiSecretRef");
        String certRef = null;
        if (certificateSecretRef != null && !certificateSecretRef.isBlank())
            certRef = SecretHandles.requireHandle(certificateSecretRef, "certificateSecretRef");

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
        return toAccount(row);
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
            .fetch(PaymentRecordMapper::toAccount);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Account> findActive(String accountId) {
        String id = requireAccountId(accountId);
        // ADR-0165: accountId is APP-local; id-only is ambiguous when multiple owners share the name.
        var rows = dsl.selectFrom(ACCOUNT)
            .where(ACCOUNT_ID_COL.eq(id).and(STATUS.eq(PaymentCodes.STATUS_ACTIVE)))
            .fetch(PaymentRecordMapper::toAccount);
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
        return Optional.ofNullable(row).map(PaymentRecordMapper::toAccount);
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
            insert = insert.set(USE_SOURCE_NODE_ID, source).set(USE_TARGET_NODE_ID, target);
        } else {
            insert = insert.setNull(USE_SOURCE_NODE_ID).setNull(USE_TARGET_NODE_ID);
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
                ManagedNodeRelations.RelationView existing = nodeRelations.get(existingRelationId);
                if (PaymentCodes.STATUS_ACTIVE.equals(existing.status())
                    && sourceNodeId.equals(existing.sourceNodeId())
                    && targetNodeId.equals(existing.targetNodeId())
                    && PaymentCodes.RELATION_USES.equals(existing.relationType())) {
                    return toBinding(row);
                }
            } catch (ResponseStatusException ignored) {
                // recreate when prior mirror is missing or incompatible
            }
        }

        ManagedNodeRelations.RelationView created = nodeRelations.materializePlatformOnly(
            new ManagedNodeRelations.CreateRequest(
                sourceNodeId,
                PaymentCodes.RELATION_USES,
                targetNodeId,
                nodeRelations.platformNodeId(),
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
            .fetch(PaymentRecordMapper::toBinding);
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
            .map(PaymentRecordMapper::toOrder);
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
            .fetch(PaymentRecordMapper::toOrder);
    }

    @Override
    @Transactional
    public Order markOrderCompleted(
        String orderId, String ownerAppCode, long expectedRevision, String channelTradeId
    ) {
        String tradeId = requireChannelEvidenceId(channelTradeId, "channelTradeId");
        return transitions.transitionOrder(orderId, ownerAppCode, expectedRevision,
            PaymentCodes.ORDER_ACCEPTED, PaymentCodes.ORDER_COMPLETED, tradeId);
    }

    @Override
    @Transactional
    public Order markOrderFailed(String orderId, String ownerAppCode, long expectedRevision) {
        return transitions.transitionOrder(orderId, ownerAppCode, expectedRevision,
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
            .map(PaymentRecordMapper::toRefund);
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
            .fetch(PaymentRecordMapper::toRefund);
    }

    @Override
    @Transactional
    public Refund markRefundCompleted(
        String refundId, String ownerAppCode, long expectedRevision, String channelRefundId
    ) {
        String evidence = requireChannelEvidenceId(channelRefundId, "channelRefundId");
        return transitions.transitionRefund(refundId, ownerAppCode, expectedRevision,
            PaymentCodes.REFUND_ACCEPTED, PaymentCodes.REFUND_COMPLETED, evidence);
    }

    @Override
    @Transactional
    public Refund markRefundFailed(String refundId, String ownerAppCode, long expectedRevision) {
        return transitions.transitionRefund(refundId, ownerAppCode, expectedRevision,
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

    private ScopeBinding bindingOf(String scope, String account, String owner) {
        return listActiveBindingsByScope(scope).stream()
            .filter(binding -> account.equals(binding.accountId()) && owner.equals(binding.ownerAppCode()))
            .findFirst()
            .orElseThrow();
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
        return toAccount(row);
    }
}
