package io.framework.payment.internal;

import io.framework.api.app.AppScope;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.Currency;
import java.util.Locale;
import java.util.UUID;
import java.util.regex.Pattern;

/** 支付账户 API 的标识、归属和载荷输入边界。 */
final class PaymentAccountRules {
    private static final Pattern DOTTED_ID =
        Pattern.compile("^[a-z][a-z0-9]*([.][a-z0-9][a-z0-9_-]*)*$");
    private static final Pattern UUID_TEXT =
        Pattern.compile("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$");
    private static final Pattern CURRENCY_CODE = Pattern.compile("^[A-Z]{3}$");

    private PaymentAccountRules() {}

    static String requireAccountId(String accountId) {
        if (accountId == null || accountId.isBlank())
            throw badRequest("accountId is required");
        String id = accountId.trim();
        if (!DOTTED_ID.matcher(id).matches())
            throw badRequest("accountId is invalid");
        return id;
    }

    static String requireScopeRef(String scopeRef) {
        if (scopeRef == null || scopeRef.isBlank())
            throw badRequest("scopeRef is required");
        String id = scopeRef.trim();
        if (id.length() > 128)
            throw badRequest("scopeRef is too long");
        if (!DOTTED_ID.matcher(id).matches() && !UUID_TEXT.matcher(id).matches())
            throw badRequest("scopeRef is invalid");
        return id;
    }

    static String requireNodeId(String nodeId, String field) {
        if (nodeId == null || nodeId.isBlank() || nodeId.length() > 64)
            throw badRequest(field + " is required (max 64)");
        return nodeId.trim();
    }

    static String normalizeOptionalNodeId(String nodeId, String field) {
        if (nodeId == null || nodeId.isBlank())
            return null;
        return requireNodeId(nodeId, field);
    }

    static String requireDisplayName(String displayName) {
        if (displayName == null || displayName.isBlank())
            throw badRequest("displayName is required");
        String name = displayName.trim();
        if (name.length() > 200)
            throw badRequest("displayName is too long");
        return name;
    }

    static String requireMerchantNo(String merchantNo) {
        if (merchantNo == null || merchantNo.isBlank())
            throw badRequest("merchantNo is required");
        String value = merchantNo.trim();
        if (value.length() > 128)
            throw badRequest("merchantNo is too long");
        return value;
    }

    /** AppScope 绑定时强制本 App；未绑定时要求显式 owner。 */
    static String requireOwnerAppCode(String ownerAppCode) {
        try {
            return AppScope.resolveOwnerAppCode(ownerAppCode);
        } catch (AppScope.AppScopeRequiredException | AppScope.AppScopeMismatchException exception) {
            throw badRequest(exception.getMessage());
        }
    }

    static String resolveOwnerFilter(String ownerAppCode) {
        if (AppScope.isBound())
            return requireOwnerAppCode(ownerAppCode);
        if (ownerAppCode == null || ownerAppCode.isBlank())
            return null;
        return ownerAppCode.trim();
    }

    static String optionalText(String value, int max, String field) {
        if (value == null || value.isBlank())
            return null;
        String text = value.trim();
        if (text.length() > max)
            throw badRequest(field + " is too long");
        return text;
    }

    static String requireOrderId(String orderId) {
        return requireShortId(orderId, "orderId");
    }

    static String requireRefundId(String refundId) {
        return requireShortId(refundId, "refundId");
    }

    static String requireChannelEvidenceId(String value, String field) {
        if (value == null || value.isBlank() || value.length() > 128)
            throw badRequest(field + " is required (max 128)");
        return value.trim();
    }

    static String requireCurrency(String currency) {
        if (currency == null || currency.isBlank())
            throw badRequest("currency is required");
        String value = currency.trim().toUpperCase(Locale.ROOT);
        if (!CURRENCY_CODE.matcher(value).matches())
            throw badRequest("currency must be ISO-4217");
        try {
            Currency.getInstance(value);
        } catch (IllegalArgumentException exception) {
            throw badRequest("currency must be ISO-4217");
        }
        return value;
    }

    static String requirePayload(String payloadJson) {
        if (payloadJson == null || payloadJson.isBlank())
            return "{}";
        if (payloadJson.length() > 1_048_576)
            throw badRequest("payloadJson exceeds 1MiB");
        return payloadJson;
    }

    static String normalizeBillDate(String billDate) {
        String trimmed = billDate.trim();
        DateTimeFormatter input = trimmed.length() == 8
            ? DateTimeFormatter.BASIC_ISO_DATE
            : DateTimeFormatter.ISO_LOCAL_DATE;
        try {
            return LocalDate.parse(trimmed, input).format(DateTimeFormatter.ISO_LOCAL_DATE);
        } catch (DateTimeParseException exception) {
            throw new IllegalArgumentException("billDate must be yyyy-MM-dd or yyyyMMdd", exception);
        }
    }

    static UUID parseUuid(String value, String field) {
        try {
            return UUID.fromString(value.trim());
        } catch (IllegalArgumentException exception) {
            throw badRequest(field + " must be a UUID");
        }
    }

    private static String requireShortId(String value, String field) {
        if (value == null || value.isBlank() || value.length() > 64)
            throw badRequest(field + " is required (max 64)");
        return value.trim();
    }

    private static ResponseStatusException badRequest(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }
}
