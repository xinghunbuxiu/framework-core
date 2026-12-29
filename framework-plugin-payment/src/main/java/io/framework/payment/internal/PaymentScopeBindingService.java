package io.framework.payment.internal;

import static io.framework.payment.internal.PaymentAccountRules.normalizeOptionalNodeId;
import static io.framework.payment.internal.PaymentAccountRules.parseUuid;
import static io.framework.payment.internal.PaymentAccountRules.requireAccountId;
import static io.framework.payment.internal.PaymentAccountRules.requireNodeId;
import static io.framework.payment.internal.PaymentAccountRules.requireOwnerAppCode;
import static io.framework.payment.internal.PaymentAccountRules.requireScopeRef;
import static io.framework.payment.internal.PaymentRecordMapper.toBinding;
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

import com.fasterxml.jackson.databind.ObjectMapper;
import io.framework.api.node.ManagedNodeRelations;
import io.framework.api.payment.PaymentAccountAccess.Account;
import io.framework.api.payment.PaymentAccountAccess.ScopeBinding;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.jooq.DSLContext;
import org.jooq.Record;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/** Owns account scope bindings and their platform relation mirrors in one transaction. */
@Service
public class PaymentScopeBindingService {

    private final DSLContext dsl;

    private final ManagedNodeRelations nodeRelations;

    private final ObjectMapper objectMapper;

    private final PaymentAccountStore accounts;

    public PaymentScopeBindingService(
            DSLContext dsl,
            ManagedNodeRelations nodeRelations,
            ObjectMapper objectMapper,
            PaymentAccountStore accounts) {
        this.dsl = dsl;
        this.nodeRelations = nodeRelations;
        this.objectMapper = objectMapper;
        this.accounts = accounts;
    }

    @Transactional
    public ScopeBinding bindScope(
            String scopeRef, String accountId, String ownerAppCode, String sourceNodeId) {
        String scope = requireScopeRef(scopeRef);
        String account = requireAccountId(accountId);
        String owner = requireOwnerAppCode(ownerAppCode);
        Account active =
                accounts.findActive(account, owner)
                        .orElseThrow(
                                () ->
                                        new ResponseStatusException(
                                                HttpStatus.BAD_REQUEST,
                                                "accountId not found or inactive"));
        String source = normalizeOptionalNodeId(sourceNodeId, "sourceNodeId");
        String target = null;
        if (source != null) {
            if (active.frameworkNodeId() == null || active.frameworkNodeId().isBlank())
                throw new ResponseStatusException(
                        HttpStatus.BAD_REQUEST,
                        "account frameworkNodeId required when sourceNodeId is set");
            target = active.frameworkNodeId();
        }
        OffsetDateTime now = OffsetDateTime.now();
        Record existing =
                dsl.selectFrom(USE)
                        .where(
                                USE_OWNER_APP_CODE
                                        .eq(owner)
                                        .and(USE_SCOPE_REF.eq(scope))
                                        .and(USE_ACCOUNT_ID.eq(account)))
                        .forUpdate()
                        .fetchOne();
        if (existing != null) {
            if (PaymentCodes.STATUS_ACTIVE.equals(existing.get(USE_STATUS)))
                throw new ResponseStatusException(HttpStatus.CONFLICT, "Binding already active");
            var update =
                    dsl.update(USE)
                            .set(USE_STATUS, PaymentCodes.STATUS_ACTIVE)
                            .set(USE_REVISION, existing.get(USE_REVISION) + 1)
                            .set(USE_UPDATED_AT, now);
            if (source != null) {
                update.set(USE_SOURCE_NODE_ID, source).set(USE_TARGET_NODE_ID, target);
            } else {
                update.setNull(USE_SOURCE_NODE_ID).setNull(USE_TARGET_NODE_ID);
            }
            int updated =
                    update.where(
                                    USE_OWNER_APP_CODE
                                            .eq(owner)
                                            .and(USE_SCOPE_REF.eq(scope))
                                            .and(USE_ACCOUNT_ID.eq(account))
                                            .and(USE_REVISION.eq(existing.get(USE_REVISION))))
                            .execute();
            if (updated != 1)
                throw new ResponseStatusException(HttpStatus.CONFLICT, "Binding revision conflict");
            ScopeBinding bound = bindingOf(scope, account, owner);
            return source == null
                    ? bound
                    : materializeRelation(scope, account, owner, bound.revision());
        }
        var insert =
                dsl.insertInto(USE)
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
        return source == null
                ? bound
                : materializeRelation(scope, account, owner, bound.revision());
    }

    @Transactional
    public ScopeBinding unbindScope(
            String scopeRef, String accountId, String ownerAppCode, long expectedRevision) {
        String scope = requireScopeRef(scopeRef);
        String account = requireAccountId(accountId);
        String owner = requireOwnerAppCode(ownerAppCode);
        if (expectedRevision < 1)
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "expectedRevision must be positive");
        Record current =
                dsl.selectFrom(USE)
                        .where(
                                USE_OWNER_APP_CODE
                                        .eq(owner)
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
        if (relationId != null) nodeRelations.revokePlatformManagedIfPresent(relationId);
        int updated =
                dsl.update(USE)
                        .set(USE_STATUS, PaymentCodes.STATUS_DISABLED)
                        .set(USE_REVISION, expectedRevision + 1)
                        .set(USE_UPDATED_AT, currentOffsetDateTime())
                        .where(
                                USE_OWNER_APP_CODE
                                        .eq(owner)
                                        .and(USE_SCOPE_REF.eq(scope))
                                        .and(USE_ACCOUNT_ID.eq(account))
                                        .and(USE_STATUS.eq(PaymentCodes.STATUS_ACTIVE))
                                        .and(USE_REVISION.eq(expectedRevision)))
                        .execute();
        if (updated != 1)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Binding revision conflict");
        Record row =
                dsl.selectFrom(USE)
                        .where(
                                USE_OWNER_APP_CODE
                                        .eq(owner)
                                        .and(USE_SCOPE_REF.eq(scope))
                                        .and(USE_ACCOUNT_ID.eq(account)))
                        .fetchOne();
        if (row == null)
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Binding not found");
        return toBinding(row);
    }

    @Transactional
    public ScopeBinding reifyScope(
            String scopeRef,
            String accountId,
            String ownerAppCode,
            String sourceNodeId,
            long expectedRevision) {
        String scope = requireScopeRef(scopeRef);
        String account = requireAccountId(accountId);
        String owner = requireOwnerAppCode(ownerAppCode);
        String source = requireNodeId(sourceNodeId, "sourceNodeId");
        if (expectedRevision < 1)
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "expectedRevision must be positive");
        Account active =
                accounts.findActive(account, owner)
                        .orElseThrow(
                                () ->
                                        new ResponseStatusException(
                                                HttpStatus.BAD_REQUEST,
                                                "accountId not found or inactive"));
        if (active.frameworkNodeId() == null || active.frameworkNodeId().isBlank())
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "account frameworkNodeId is required");
        int updated =
                dsl.update(USE)
                        .set(USE_SOURCE_NODE_ID, source)
                        .set(USE_TARGET_NODE_ID, active.frameworkNodeId())
                        .set(USE_REVISION, expectedRevision + 1)
                        .set(USE_UPDATED_AT, currentOffsetDateTime())
                        .where(
                                USE_OWNER_APP_CODE
                                        .eq(owner)
                                        .and(USE_SCOPE_REF.eq(scope))
                                        .and(USE_ACCOUNT_ID.eq(account))
                                        .and(USE_STATUS.eq(PaymentCodes.STATUS_ACTIVE))
                                        .and(USE_REVISION.eq(expectedRevision)))
                        .execute();
        if (updated != 1)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Binding revision conflict");
        return materializeRelation(scope, account, owner, expectedRevision + 1);
    }

    @Transactional
    public ScopeBinding materializeRelation(
            String scopeRef, String accountId, String ownerAppCode, long expectedRevision) {
        String scope = requireScopeRef(scopeRef);
        String account = requireAccountId(accountId);
        String owner = requireOwnerAppCode(ownerAppCode);
        if (expectedRevision < 1)
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "expectedRevision must be positive");
        Record row =
                dsl.selectFrom(USE)
                        .where(
                                USE_OWNER_APP_CODE
                                        .eq(owner)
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
        if (sourceText == null
                || sourceText.isBlank()
                || targetText == null
                || targetText.isBlank())
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "sourceNodeId and targetNodeId projections are required");
        Account active =
                accounts.findActive(account, owner)
                        .orElseThrow(
                                () ->
                                        new ResponseStatusException(
                                                HttpStatus.BAD_REQUEST,
                                                "accountId not found or inactive"));
        if (active.frameworkNodeId() == null || !active.frameworkNodeId().equals(targetText))
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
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
        ManagedNodeRelations.RelationView created =
                nodeRelations.materializePlatformOnly(
                        new ManagedNodeRelations.CreateRequest(
                                sourceNodeId,
                                PaymentCodes.RELATION_USES,
                                targetNodeId,
                                nodeRelations.platformNodeId(),
                                null,
                                null,
                                objectMapper.createObjectNode()));
        int updated =
                dsl.update(USE)
                        .set(USE_RELATION_ID, created.id())
                        .set(USE_REVISION, expectedRevision + 1)
                        .set(USE_UPDATED_AT, currentOffsetDateTime())
                        .where(
                                USE_OWNER_APP_CODE
                                        .eq(owner)
                                        .and(USE_SCOPE_REF.eq(scope))
                                        .and(USE_ACCOUNT_ID.eq(account))
                                        .and(USE_STATUS.eq(PaymentCodes.STATUS_ACTIVE))
                                        .and(USE_REVISION.eq(expectedRevision)))
                        .execute();
        if (updated != 1)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Binding revision conflict");
        return bindingOf(scope, account, owner);
    }

    @Transactional(readOnly = true)
    public List<ScopeBinding> listActiveBindingsByScope(String scopeRef) {
        String scope = requireScopeRef(scopeRef);
        return dsl.selectFrom(USE)
                .where(USE_SCOPE_REF.eq(scope).and(USE_STATUS.eq(PaymentCodes.STATUS_ACTIVE)))
                .orderBy(USE_OWNER_APP_CODE.asc(), USE_ACCOUNT_ID.asc())
                .fetch(PaymentRecordMapper::toBinding);
    }

    private ScopeBinding bindingOf(String scope, String account, String owner) {
        return listActiveBindingsByScope(scope).stream()
                .filter(
                        binding ->
                                account.equals(binding.accountId())
                                        && owner.equals(binding.ownerAppCode()))
                .findFirst()
                .orElseThrow();
    }
}
