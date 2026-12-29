package io.framework.payment.internal;

import org.jooq.Field;
import org.jooq.JSONB;
import org.jooq.Table;
import org.jooq.impl.DSL;

import java.time.OffsetDateTime;
import java.util.UUID;

/** 支付账户、绑定、订单与退款表的内部字段模型。 */
final class PaymentTables {
    static final Table<?> ACCOUNT = DSL.table(DSL.name("fw_plugin_payment_account"));
    static final Table<?> USE = DSL.table(DSL.name("fw_plugin_payment_account_use"));
    static final Field<String> ACCOUNT_ID_COL = text("account_id");
    static final Field<String> USE_SCOPE_REF = text("scope_ref");
    static final Field<String> USE_ACCOUNT_ID = text("account_id");
    static final Field<String> USE_OWNER_APP_CODE = text("owner_app_code");
    static final Field<String> USE_SOURCE_NODE_ID = text("source_node_id");
    static final Field<String> USE_TARGET_NODE_ID = text("target_node_id");
    static final Field<UUID> USE_RELATION_ID = field("relation_id", UUID.class);
    static final Field<String> USE_STATUS = text("status");
    static final Field<Long> USE_REVISION = field("revision", Long.class);
    static final Field<OffsetDateTime> USE_CREATED_AT = field("created_at", OffsetDateTime.class);
    static final Field<OffsetDateTime> USE_UPDATED_AT = field("updated_at", OffsetDateTime.class);

    static final Field<String> DISPLAY_NAME = text("display_name");
    static final Field<String> CHANNEL = text("channel");
    static final Field<String> MERCHANT_NO = text("merchant_no");
    static final Field<String> CHANNEL_APP_ID = text("channel_app_id");
    static final Field<String> NOTIFY_URL = text("notify_url");
    static final Field<String> API_SECRET_REF = text("api_secret_ref");
    static final Field<String> CERTIFICATE_SECRET_REF = text("certificate_secret_ref");
    static final Field<String> OWNER_APP_CODE = text("owner_app_code");
    static final Field<String> FRAMEWORK_NODE_ID = text("framework_node_id");
    static final Field<String> STATUS = text("status");
    static final Field<Long> REVISION = field("revision", Long.class);
    static final Field<OffsetDateTime> CREATED_AT = field("created_at", OffsetDateTime.class);
    static final Field<OffsetDateTime> UPDATED_AT = field("updated_at", OffsetDateTime.class);

    static final Table<?> ORDER = DSL.table(DSL.name("fw_plugin_payment_order"));
    static final Field<String> ORDER_ID = text("order_id");
    static final Field<Long> AMOUNT_MINOR = field("amount_minor", Long.class);
    static final Field<String> CURRENCY = text("currency");
    static final Field<String> SUBJECT = text("subject");
    static final Field<String> BIZ_REF = text("biz_ref");
    static final Field<JSONB> PAYLOAD_JSON = field("payload_json", JSONB.class);
    static final Field<String> CHANNEL_TRADE_ID = text("channel_trade_id");

    static final Table<?> REFUND = DSL.table(DSL.name("fw_plugin_payment_refund"));
    static final Field<String> REFUND_ID = text("refund_id");
    static final Field<String> REASON = text("reason");
    static final Field<String> CHANNEL_REFUND_ID = text("channel_refund_id");

    private PaymentTables() {}

    private static Field<String> text(String name) {
        return field(name, String.class);
    }

    private static <T> Field<T> field(String name, Class<T> type) {
        return DSL.field(DSL.name(name), type);
    }
}
