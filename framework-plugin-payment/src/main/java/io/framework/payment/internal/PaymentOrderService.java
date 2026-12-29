package io.framework.payment.internal;

import static io.framework.payment.internal.PaymentAccountRules.optionalText;
import static io.framework.payment.internal.PaymentAccountRules.requireAccountId;
import static io.framework.payment.internal.PaymentAccountRules.requireChannelEvidenceId;
import static io.framework.payment.internal.PaymentAccountRules.requireCurrency;
import static io.framework.payment.internal.PaymentAccountRules.requireOrderId;
import static io.framework.payment.internal.PaymentAccountRules.requireOwnerAppCode;
import static io.framework.payment.internal.PaymentAccountRules.requirePayload;
import static io.framework.payment.internal.PaymentTables.ACCOUNT_ID_COL;
import static io.framework.payment.internal.PaymentTables.AMOUNT_MINOR;
import static io.framework.payment.internal.PaymentTables.BIZ_REF;
import static io.framework.payment.internal.PaymentTables.CREATED_AT;
import static io.framework.payment.internal.PaymentTables.CURRENCY;
import static io.framework.payment.internal.PaymentTables.ORDER;
import static io.framework.payment.internal.PaymentTables.ORDER_ID;
import static io.framework.payment.internal.PaymentTables.OWNER_APP_CODE;
import static io.framework.payment.internal.PaymentTables.PAYLOAD_JSON;
import static io.framework.payment.internal.PaymentTables.REVISION;
import static io.framework.payment.internal.PaymentTables.STATUS;
import static io.framework.payment.internal.PaymentTables.SUBJECT;
import static io.framework.payment.internal.PaymentTables.UPDATED_AT;

import io.framework.api.payment.PaymentAccountAccess.Order;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import org.jooq.DSLContext;
import org.jooq.JSONB;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/** Short transactions for order acceptance, reads and owner/status/revision-guarded completion. */
@Service
public class PaymentOrderService {

    private final DSLContext dsl;

    private final PaymentAccountStore accounts;

    private final PaymentStatusTransitions transitions;

    public PaymentOrderService(DSLContext dsl, PaymentAccountStore accounts) {
        this.dsl = dsl;
        this.accounts = accounts;
        this.transitions = new PaymentStatusTransitions(dsl);
    }

    @Transactional
    public Order appendAcceptedOrder(
            String orderId,
            String accountId,
            String ownerAppCode,
            long amountMinor,
            String currency,
            String subject,
            String bizRef,
            String payloadJson) {
        String oid = requireOrderId(orderId);
        String account = requireAccountId(accountId);
        String owner = requireOwnerAppCode(ownerAppCode);
        if (accounts.findActive(account, owner).isEmpty())
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "accountId not found or inactive");
        if (amountMinor < 1)
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "amountMinor must be positive");
        String ccy = requireCurrency(currency);
        String subj = optionalText(subject, 200, "subject");
        String biz = optionalText(bizRef, 128, "bizRef");
        String payload = requirePayload(payloadJson);
        if (dsl.fetchExists(
                dsl.selectOne().from(ORDER).where(OWNER_APP_CODE.eq(owner).and(ORDER_ID.eq(oid)))))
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

    @Transactional(readOnly = true)
    public Optional<Order> findOrder(String orderId, String ownerAppCode) {
        String oid = requireOrderId(orderId);
        String owner = requireOwnerAppCode(ownerAppCode);
        return Optional.ofNullable(
                        dsl.selectFrom(ORDER)
                                .where(OWNER_APP_CODE.eq(owner).and(ORDER_ID.eq(oid)))
                                .fetchOne())
                .map(PaymentRecordMapper::toOrder);
    }

    @Transactional(readOnly = true)
    public List<Order> listAcceptedOrders(int limit) {
        if (limit < 1 || limit > 500) throw new IllegalArgumentException("limit must be 1..500");
        return dsl.selectFrom(ORDER)
                .where(STATUS.eq(PaymentCodes.ORDER_ACCEPTED))
                .orderBy(CREATED_AT.asc())
                .limit(limit)
                .fetch(PaymentRecordMapper::toOrder);
    }

    @Transactional
    public Order markOrderCompleted(
            String orderId, String ownerAppCode, long expectedRevision, String channelTradeId) {
        String tradeId = requireChannelEvidenceId(channelTradeId, "channelTradeId");
        return transitions.transitionOrder(
                orderId,
                ownerAppCode,
                expectedRevision,
                PaymentCodes.ORDER_ACCEPTED,
                PaymentCodes.ORDER_COMPLETED,
                tradeId);
    }

    @Transactional
    public Order markOrderFailed(String orderId, String ownerAppCode, long expectedRevision) {
        return transitions.transitionOrder(
                orderId,
                ownerAppCode,
                expectedRevision,
                PaymentCodes.ORDER_ACCEPTED,
                PaymentCodes.ORDER_FAILED,
                null);
    }
}
