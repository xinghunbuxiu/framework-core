package io.framework.payment;

import io.framework.api.payment.PaymentAccountAccess;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;

/** 收款账户业务规则（插件域）：渠道校验与按调用方传入的 scope 优先序 resolve。 */
public final class PaymentAccountRules {
    public static final String REASON_BOUND = "BOUND";
    public static final String REASON_UNCONFIGURED = "UNCONFIGURED";

    private PaymentAccountRules() {}

    public static String requireChannel(String channel) {
        if (channel == null || channel.isBlank())
            throw new IllegalArgumentException("channel is required");
        return PaymentChannel.from(channel).wireValue;
    }

    /**
     * @param preferredAccountIdsByScope 按调用方 scopeRefs 顺序展开的账户 ID 列表 （每个 scope 的 ACTIVE
     *     绑定账户）；先匹配者优先
     */
    public static ResolveOutcome resolve(
            List<PaymentAccountAccess.Account> channelAccounts,
            List<String> preferredAccountIdsByScope,
            String channelAppId) {
        String appId = blankToNull(channelAppId);
        if (preferredAccountIdsByScope != null) {
            for (String accountId : preferredAccountIdsByScope) {
                if (accountId == null || accountId.isBlank()) continue;
                Optional<PaymentAccountAccess.Account> hit =
                        pickById(channelAccounts, accountId.trim(), appId);
                if (hit.isPresent()) return new ResolveOutcome(true, hit.get(), REASON_BOUND);
            }
        }
        return new ResolveOutcome(false, null, REASON_UNCONFIGURED);
    }

    private static Optional<PaymentAccountAccess.Account> pickById(
            List<PaymentAccountAccess.Account> accounts, String accountId, String channelAppId) {
        List<PaymentAccountAccess.Account> matches =
                accounts.stream().filter(account -> accountId.equals(account.accountId())).toList();
        if (matches.isEmpty()) return Optional.empty();
        if (channelAppId != null) {
            Optional<PaymentAccountAccess.Account> exact =
                    matches.stream()
                            .filter(account -> channelAppId.equals(account.channelAppId()))
                            .findFirst();
            if (exact.isPresent()) return exact;
        }
        return matches.stream().findFirst();
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    private enum PaymentChannel {
        WECHAT("WECHAT"),
        ALIPAY("ALIPAY");

        private static final Map<String, PaymentChannel> BY_WIRE_VALUE =
                java.util.Arrays.stream(values())
                        .collect(
                                Collectors.toUnmodifiableMap(
                                        channel -> channel.wireValue, Function.identity()));

        private final String wireValue;

        PaymentChannel(String wireValue) {
            this.wireValue = wireValue;
        }

        private static PaymentChannel from(String value) {
            PaymentChannel channel = BY_WIRE_VALUE.get(value.trim().toUpperCase(Locale.ROOT));
            if (channel == null) throw new IllegalArgumentException("channel is invalid");
            return channel;
        }
    }

    public record ResolveOutcome(
            boolean configured, PaymentAccountAccess.Account account, String reasonCode) {}
}
