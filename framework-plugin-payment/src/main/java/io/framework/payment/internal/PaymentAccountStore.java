package io.framework.payment.internal;

import static io.framework.payment.internal.PaymentAccountRules.optionalText;
import static io.framework.payment.internal.PaymentAccountRules.requireAccountId;
import static io.framework.payment.internal.PaymentAccountRules.requireDisplayName;
import static io.framework.payment.internal.PaymentAccountRules.requireMerchantNo;
import static io.framework.payment.internal.PaymentAccountRules.requireNodeId;
import static io.framework.payment.internal.PaymentAccountRules.requireOwnerAppCode;
import static io.framework.payment.internal.PaymentAccountRules.resolveOwnerFilter;
import static io.framework.payment.internal.PaymentRecordMapper.toAccount;
import static io.framework.payment.internal.PaymentTables.ACCOUNT;
import static io.framework.payment.internal.PaymentTables.ACCOUNT_ID_COL;
import static io.framework.payment.internal.PaymentTables.API_SECRET_REF;
import static io.framework.payment.internal.PaymentTables.CERTIFICATE_SECRET_REF;
import static io.framework.payment.internal.PaymentTables.CHANNEL;
import static io.framework.payment.internal.PaymentTables.CHANNEL_APP_ID;
import static io.framework.payment.internal.PaymentTables.CREATED_AT;
import static io.framework.payment.internal.PaymentTables.DISPLAY_NAME;
import static io.framework.payment.internal.PaymentTables.FRAMEWORK_NODE_ID;
import static io.framework.payment.internal.PaymentTables.MERCHANT_NO;
import static io.framework.payment.internal.PaymentTables.NOTIFY_URL;
import static io.framework.payment.internal.PaymentTables.OWNER_APP_CODE;
import static io.framework.payment.internal.PaymentTables.REVISION;
import static io.framework.payment.internal.PaymentTables.STATUS;
import static io.framework.payment.internal.PaymentTables.UPDATED_AT;
import static org.jooq.impl.DSL.currentOffsetDateTime;

import io.framework.api.payment.PaymentAccountAccess.Account;
import io.framework.api.secret.SecretHandles;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.Record;
import org.jooq.impl.DSL;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/** Account persistence and active-state checks, scoped to the trusted App owner. */
@Service
public class PaymentAccountStore {

    private final DSLContext dsl;

    public PaymentAccountStore(DSLContext dsl) {
        this.dsl = dsl;
    }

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
            String ownerAppCode) {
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
        if (dsl.fetchExists(
                dsl.selectOne()
                        .from(ACCOUNT)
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
            String ownerAppCode) {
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
        int updated =
                dsl.update(ACCOUNT)
                        .set(DISPLAY_NAME, name)
                        .set(MERCHANT_NO, no)
                        .set(CHANNEL_APP_ID, appId)
                        .set(NOTIFY_URL, notify)
                        .set(API_SECRET_REF, apiRef)
                        .set(CERTIFICATE_SECRET_REF, certRef)
                        .set(REVISION, expectedRevision + 1)
                        .set(UPDATED_AT, currentOffsetDateTime())
                        .where(
                                OWNER_APP_CODE
                                        .eq(owner)
                                        .and(ACCOUNT_ID_COL.eq(id))
                                        .and(STATUS.eq(PaymentCodes.STATUS_ACTIVE))
                                        .and(REVISION.eq(expectedRevision)))
                        .execute();
        if (updated != 1)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Account revision conflict");
        return findActive(id, owner).orElseThrow();
    }

    @Transactional
    public Account disable(String accountId, long expectedRevision, String ownerAppCode) {
        String id = requireAccountId(accountId);
        String owner = requireOwnerAppCode(ownerAppCode);
        requireActiveForUpdate(id, owner, expectedRevision);
        int updated =
                dsl.update(ACCOUNT)
                        .set(STATUS, PaymentCodes.STATUS_DISABLED)
                        .set(REVISION, expectedRevision + 1)
                        .set(UPDATED_AT, currentOffsetDateTime())
                        .where(
                                OWNER_APP_CODE
                                        .eq(owner)
                                        .and(ACCOUNT_ID_COL.eq(id))
                                        .and(STATUS.eq(PaymentCodes.STATUS_ACTIVE))
                                        .and(REVISION.eq(expectedRevision)))
                        .execute();
        if (updated != 1)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Account revision conflict");
        Record row =
                dsl.selectFrom(ACCOUNT)
                        .where(OWNER_APP_CODE.eq(owner).and(ACCOUNT_ID_COL.eq(id)))
                        .fetchOne();
        if (row == null)
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Account not found");
        return toAccount(row);
    }

    @Transactional
    public Account bindFrameworkNode(
            String accountId, String frameworkNodeId, long expectedRevision, String ownerAppCode) {
        String id = requireAccountId(accountId);
        String owner = requireOwnerAppCode(ownerAppCode);
        String nodeId = requireNodeId(frameworkNodeId, "frameworkNodeId");
        requireActiveForUpdate(id, owner, expectedRevision);
        if (dsl.fetchExists(
                dsl.selectOne()
                        .from(ACCOUNT)
                        .where(
                                FRAMEWORK_NODE_ID
                                        .eq(nodeId)
                                        .and(
                                                DSL.not(
                                                        OWNER_APP_CODE
                                                                .eq(owner)
                                                                .and(ACCOUNT_ID_COL.eq(id)))))))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "frameworkNodeId already bound");
        int updated =
                dsl.update(ACCOUNT)
                        .set(FRAMEWORK_NODE_ID, nodeId)
                        .set(REVISION, expectedRevision + 1)
                        .set(UPDATED_AT, currentOffsetDateTime())
                        .where(
                                OWNER_APP_CODE
                                        .eq(owner)
                                        .and(ACCOUNT_ID_COL.eq(id))
                                        .and(STATUS.eq(PaymentCodes.STATUS_ACTIVE))
                                        .and(REVISION.eq(expectedRevision)))
                        .execute();
        if (updated != 1)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Account revision conflict");
        return findActive(id, owner).orElseThrow();
    }

    @Transactional
    public Account clearFrameworkNode(
            String accountId, long expectedRevision, String ownerAppCode) {
        String id = requireAccountId(accountId);
        String owner = requireOwnerAppCode(ownerAppCode);
        requireActiveForUpdate(id, owner, expectedRevision);
        int updated =
                dsl.update(ACCOUNT)
                        .setNull(FRAMEWORK_NODE_ID)
                        .set(REVISION, expectedRevision + 1)
                        .set(UPDATED_AT, currentOffsetDateTime())
                        .where(
                                OWNER_APP_CODE
                                        .eq(owner)
                                        .and(ACCOUNT_ID_COL.eq(id))
                                        .and(STATUS.eq(PaymentCodes.STATUS_ACTIVE))
                                        .and(REVISION.eq(expectedRevision)))
                        .execute();
        if (updated != 1)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Account revision conflict");
        return findActive(id, owner).orElseThrow();
    }

    @Transactional(readOnly = true)
    public List<Account> listActive(String channel, String ownerAppCode) {
        Condition condition = STATUS.eq(PaymentCodes.STATUS_ACTIVE);
        if (channel != null && !channel.isBlank())
            condition = condition.and(CHANNEL.eq(PaymentCodes.requireChannel(channel)));
        String ownerFilter = resolveOwnerFilter(ownerAppCode);
        if (ownerFilter != null) condition = condition.and(OWNER_APP_CODE.eq(ownerFilter));
        return dsl.selectFrom(ACCOUNT)
                .where(condition)
                .orderBy(OWNER_APP_CODE.asc(), ACCOUNT_ID_COL.asc())
                .fetch(PaymentRecordMapper::toAccount);
    }

    @Transactional(readOnly = true)
    public Optional<Account> findActive(String accountId) {
        String id = requireAccountId(accountId);
        // ADR-0165: accountId is APP-local; id-only is ambiguous when multiple owners share the
        // name.
        var rows =
                dsl.selectFrom(ACCOUNT)
                        .where(ACCOUNT_ID_COL.eq(id).and(STATUS.eq(PaymentCodes.STATUS_ACTIVE)))
                        .fetch(PaymentRecordMapper::toAccount);
        if (rows.size() != 1) return Optional.empty();
        return Optional.of(rows.get(0));
    }

    @Transactional(readOnly = true)
    public Optional<Account> findActive(String accountId, String ownerAppCode) {
        if (ownerAppCode == null || ownerAppCode.isBlank()) return Optional.empty();
        String id = requireAccountId(accountId);
        String owner = ownerAppCode.trim();
        Record row =
                dsl.selectFrom(ACCOUNT)
                        .where(
                                OWNER_APP_CODE
                                        .eq(owner)
                                        .and(ACCOUNT_ID_COL.eq(id))
                                        .and(STATUS.eq(PaymentCodes.STATUS_ACTIVE)))
                        .fetchOne();
        return Optional.ofNullable(row).map(PaymentRecordMapper::toAccount);
    }

    private Account requireActiveForUpdate(String id, String owner, long expectedRevision) {
        if (expectedRevision < 1)
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "expectedRevision must be positive");
        Record row =
                dsl.selectFrom(ACCOUNT)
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
