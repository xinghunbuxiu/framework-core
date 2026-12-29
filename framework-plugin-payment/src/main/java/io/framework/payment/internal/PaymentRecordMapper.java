package io.framework.payment.internal;

import static io.framework.payment.internal.PaymentTables.ACCOUNT_ID_COL;
import static io.framework.payment.internal.PaymentTables.AMOUNT_MINOR;
import static io.framework.payment.internal.PaymentTables.API_SECRET_REF;
import static io.framework.payment.internal.PaymentTables.BIZ_REF;
import static io.framework.payment.internal.PaymentTables.CERTIFICATE_SECRET_REF;
import static io.framework.payment.internal.PaymentTables.CHANNEL;
import static io.framework.payment.internal.PaymentTables.CHANNEL_APP_ID;
import static io.framework.payment.internal.PaymentTables.CHANNEL_REFUND_ID;
import static io.framework.payment.internal.PaymentTables.CHANNEL_TRADE_ID;
import static io.framework.payment.internal.PaymentTables.CREATED_AT;
import static io.framework.payment.internal.PaymentTables.CURRENCY;
import static io.framework.payment.internal.PaymentTables.DISPLAY_NAME;
import static io.framework.payment.internal.PaymentTables.FRAMEWORK_NODE_ID;
import static io.framework.payment.internal.PaymentTables.MERCHANT_NO;
import static io.framework.payment.internal.PaymentTables.NOTIFY_URL;
import static io.framework.payment.internal.PaymentTables.ORDER_ID;
import static io.framework.payment.internal.PaymentTables.OWNER_APP_CODE;
import static io.framework.payment.internal.PaymentTables.PAYLOAD_JSON;
import static io.framework.payment.internal.PaymentTables.REASON;
import static io.framework.payment.internal.PaymentTables.REFUND_ID;
import static io.framework.payment.internal.PaymentTables.REVISION;
import static io.framework.payment.internal.PaymentTables.STATUS;
import static io.framework.payment.internal.PaymentTables.SUBJECT;
import static io.framework.payment.internal.PaymentTables.UPDATED_AT;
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

import io.framework.api.payment.PaymentAccountAccess.Account;
import io.framework.api.payment.PaymentAccountAccess.Order;
import io.framework.api.payment.PaymentAccountAccess.Refund;
import io.framework.api.payment.PaymentAccountAccess.ScopeBinding;
import java.util.UUID;
import org.jooq.JSONB;
import org.jooq.Record;

/** 将支付域数据库记录转换为稳定 API 视图。 */
final class PaymentRecordMapper {
    private PaymentRecordMapper() {}

    static Account toAccount(Record row) {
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

    static Order toOrder(Record row) {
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

    static Refund toRefund(Record row) {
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

    static ScopeBinding toBinding(Record row) {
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
}
