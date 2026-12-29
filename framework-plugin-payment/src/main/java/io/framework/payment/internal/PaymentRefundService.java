package io.framework.payment.internal;

import static io.framework.payment.internal.PaymentAccountRules.optionalText;
import static io.framework.payment.internal.PaymentAccountRules.requireChannelEvidenceId;
import static io.framework.payment.internal.PaymentAccountRules.requireOrderId;
import static io.framework.payment.internal.PaymentAccountRules.requireOwnerAppCode;
import static io.framework.payment.internal.PaymentAccountRules.requirePayload;
import static io.framework.payment.internal.PaymentAccountRules.requireRefundId;
import static io.framework.payment.internal.PaymentTables.AMOUNT_MINOR;
import static io.framework.payment.internal.PaymentTables.CREATED_AT;
import static io.framework.payment.internal.PaymentTables.ORDER_ID;
import static io.framework.payment.internal.PaymentTables.OWNER_APP_CODE;
import static io.framework.payment.internal.PaymentTables.PAYLOAD_JSON;
import static io.framework.payment.internal.PaymentTables.REASON;
import static io.framework.payment.internal.PaymentTables.REFUND;
import static io.framework.payment.internal.PaymentTables.REFUND_ID;
import static io.framework.payment.internal.PaymentTables.REVISION;
import static io.framework.payment.internal.PaymentTables.STATUS;
import static io.framework.payment.internal.PaymentTables.UPDATED_AT;

import io.framework.api.payment.PaymentAccountAccess.Refund;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import org.jooq.DSLContext;
import org.jooq.JSONB;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/** Short transactions for refund acceptance and owner/status/revision-guarded completion. */
@Service
public class PaymentRefundService {

    private final DSLContext dsl;

    private final PaymentOrderService orders;

    private final PaymentStatusTransitions transitions;

    public PaymentRefundService(DSLContext dsl, PaymentOrderService orders) {
        this.dsl = dsl;
        this.orders = orders;
        this.transitions = new PaymentStatusTransitions(dsl);
    }

    @Transactional
    public Refund appendAcceptedRefund(
            String refundId,
            String orderId,
            String ownerAppCode,
            long amountMinor,
            String reason,
            String payloadJson) {
        String rid = requireRefundId(refundId);
        String oid = requireOrderId(orderId);
        String owner = requireOwnerAppCode(ownerAppCode);
        if (orders.findOrder(oid, owner).isEmpty())
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "orderId not found");
        if (amountMinor < 1)
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "amountMinor must be positive");
        String why = optionalText(reason, 500, "reason");
        String payload = requirePayload(payloadJson);
        if (dsl.fetchExists(
                dsl.selectOne()
                        .from(REFUND)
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

    @Transactional(readOnly = true)
    public Optional<Refund> findRefund(String refundId, String ownerAppCode) {
        String rid = requireRefundId(refundId);
        String owner = requireOwnerAppCode(ownerAppCode);
        return Optional.ofNullable(
                        dsl.selectFrom(REFUND)
                                .where(OWNER_APP_CODE.eq(owner).and(REFUND_ID.eq(rid)))
                                .fetchOne())
                .map(PaymentRecordMapper::toRefund);
    }

    @Transactional(readOnly = true)
    public List<Refund> listAcceptedRefunds(int limit) {
        if (limit < 1 || limit > 500) throw new IllegalArgumentException("limit must be 1..500");
        return dsl.selectFrom(REFUND)
                .where(STATUS.eq(PaymentCodes.REFUND_ACCEPTED))
                .orderBy(CREATED_AT.asc())
                .limit(limit)
                .fetch(PaymentRecordMapper::toRefund);
    }

    @Transactional
    public Refund markRefundCompleted(
            String refundId, String ownerAppCode, long expectedRevision, String channelRefundId) {
        String evidence = requireChannelEvidenceId(channelRefundId, "channelRefundId");
        return transitions.transitionRefund(
                refundId,
                ownerAppCode,
                expectedRevision,
                PaymentCodes.REFUND_ACCEPTED,
                PaymentCodes.REFUND_COMPLETED,
                evidence);
    }

    @Transactional
    public Refund markRefundFailed(String refundId, String ownerAppCode, long expectedRevision) {
        return transitions.transitionRefund(
                refundId,
                ownerAppCode,
                expectedRevision,
                PaymentCodes.REFUND_ACCEPTED,
                PaymentCodes.REFUND_FAILED,
                null);
    }
}
