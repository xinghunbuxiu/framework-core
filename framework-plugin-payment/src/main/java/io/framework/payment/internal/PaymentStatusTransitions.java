package io.framework.payment.internal;

import static io.framework.payment.internal.PaymentAccountRules.requireOrderId;
import static io.framework.payment.internal.PaymentAccountRules.requireOwnerAppCode;
import static io.framework.payment.internal.PaymentAccountRules.requireRefundId;
import static io.framework.payment.internal.PaymentTables.CHANNEL_REFUND_ID;
import static io.framework.payment.internal.PaymentTables.CHANNEL_TRADE_ID;
import static io.framework.payment.internal.PaymentTables.ORDER;
import static io.framework.payment.internal.PaymentTables.ORDER_ID;
import static io.framework.payment.internal.PaymentTables.OWNER_APP_CODE;
import static io.framework.payment.internal.PaymentTables.REFUND;
import static io.framework.payment.internal.PaymentTables.REFUND_ID;
import static io.framework.payment.internal.PaymentTables.REVISION;
import static io.framework.payment.internal.PaymentTables.STATUS;
import static io.framework.payment.internal.PaymentTables.UPDATED_AT;
import static org.jooq.impl.DSL.currentOffsetDateTime;

import io.framework.api.payment.PaymentAccountAccess.Order;
import io.framework.api.payment.PaymentAccountAccess.Refund;
import java.util.Optional;
import org.jooq.DSLContext;
import org.jooq.Record;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/** 订单与退款状态机的乐观锁持久化边界。 */
final class PaymentStatusTransitions {
    private final DSLContext dsl;

    PaymentStatusTransitions(DSLContext dsl) {
        this.dsl = dsl;
    }

    Order transitionOrder(
            String orderId,
            String ownerAppCode,
            long expectedRevision,
            String fromStatus,
            String toStatus,
            String channelTradeId) {
        String id = requireOrderId(orderId);
        String owner = requireOwnerAppCode(ownerAppCode);
        requirePositiveRevision(expectedRevision);
        Order current = findOrder(id, owner).orElseThrow(() -> notFound("Order not found"));
        requireState(current.status(), current.revision(), fromStatus, expectedRevision, "Order");

        var update =
                dsl.update(ORDER)
                        .set(STATUS, toStatus)
                        .set(REVISION, expectedRevision + 1)
                        .set(UPDATED_AT, currentOffsetDateTime());
        if (channelTradeId != null) update = update.set(CHANNEL_TRADE_ID, channelTradeId);
        int updated =
                update.where(
                                OWNER_APP_CODE
                                        .eq(owner)
                                        .and(ORDER_ID.eq(id))
                                        .and(STATUS.eq(fromStatus))
                                        .and(REVISION.eq(expectedRevision)))
                        .execute();
        if (updated != 1) throw conflict("Order revision conflict");
        return findOrder(id, owner).orElseThrow();
    }

    Refund transitionRefund(
            String refundId,
            String ownerAppCode,
            long expectedRevision,
            String fromStatus,
            String toStatus,
            String channelRefundId) {
        String id = requireRefundId(refundId);
        String owner = requireOwnerAppCode(ownerAppCode);
        requirePositiveRevision(expectedRevision);
        Refund current = findRefund(id, owner).orElseThrow(() -> notFound("Refund not found"));
        requireState(current.status(), current.revision(), fromStatus, expectedRevision, "Refund");

        var update =
                dsl.update(REFUND)
                        .set(STATUS, toStatus)
                        .set(REVISION, expectedRevision + 1)
                        .set(UPDATED_AT, currentOffsetDateTime());
        if (channelRefundId != null) update = update.set(CHANNEL_REFUND_ID, channelRefundId);
        int updated =
                update.where(
                                OWNER_APP_CODE
                                        .eq(owner)
                                        .and(REFUND_ID.eq(id))
                                        .and(STATUS.eq(fromStatus))
                                        .and(REVISION.eq(expectedRevision)))
                        .execute();
        if (updated != 1) throw conflict("Refund revision conflict");
        return findRefund(id, owner).orElseThrow();
    }

    private Optional<Order> findOrder(String id, String owner) {
        Record row =
                dsl.selectFrom(ORDER)
                        .where(OWNER_APP_CODE.eq(owner).and(ORDER_ID.eq(id)))
                        .fetchOne();
        return Optional.ofNullable(row).map(PaymentRecordMapper::toOrder);
    }

    private Optional<Refund> findRefund(String id, String owner) {
        Record row =
                dsl.selectFrom(REFUND)
                        .where(OWNER_APP_CODE.eq(owner).and(REFUND_ID.eq(id)))
                        .fetchOne();
        return Optional.ofNullable(row).map(PaymentRecordMapper::toRefund);
    }

    private static void requirePositiveRevision(long revision) {
        if (revision < 1) throw new IllegalArgumentException("expectedRevision must be positive");
    }

    private static void requireState(
            String status,
            long revision,
            String expectedStatus,
            long expectedRevision,
            String type) {
        if (!expectedStatus.equals(status) || revision != expectedRevision)
            throw conflict(type + " revision conflict");
    }

    private static ResponseStatusException notFound(String message) {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, message);
    }

    private static ResponseStatusException conflict(String message) {
        return new ResponseStatusException(HttpStatus.CONFLICT, message);
    }
}
