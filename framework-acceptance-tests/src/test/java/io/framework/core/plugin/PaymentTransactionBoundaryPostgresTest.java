package io.framework.core.plugin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.when;

import io.framework.api.payment.PaymentAccountAccess;
import io.framework.core.FrameworkCoreApplication;
import io.framework.payment.internal.PaymentAccountService;
import io.framework.payment.internal.PaymentAccountStore;
import io.framework.payment.internal.PaymentChannelAdapter;
import io.framework.payment.internal.PaymentChannelService;
import io.framework.payment.internal.PaymentOrderService;
import io.framework.payment.internal.PaymentRefundService;
import io.framework.payment.internal.PaymentScopeBindingService;
import java.net.URLClassLoader;
import java.nio.file.Path;
import java.util.UUID;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

/** Real stores verify the channel boundary without an outer transaction supplied by the test. */
@SpringBootTest(classes = FrameworkCoreApplication.class)
@Import({
    PaymentTransactionBoundaryPostgresTest.Channel.class,
    PaymentAccountService.class,
    PaymentAccountStore.class,
    PaymentScopeBindingService.class,
    PaymentOrderService.class,
    PaymentRefundService.class,
    PaymentChannelService.class
})
@EnabledIf("io.framework.core.plugin.LocalPostgresSupport#available")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class PaymentTransactionBoundaryPostgresTest {
    private static final String DATABASE = "framework_payment_transaction_test";
    private static final String OWNER = "app.payment-tx";

    @BeforeAll
    static void prepare() {
        LocalPostgresSupport.recreateDatabase(DATABASE);
    }

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry properties) {
        properties.add("spring.datasource.url", () -> LocalPostgresSupport.jdbcUrl(DATABASE));
        properties.add("spring.datasource.username", () -> LocalPostgresSupport.USER);
        properties.add("spring.datasource.password", () -> LocalPostgresSupport.PASSWORD);
        properties.add(
                "framework.auth.service-token-signing-secret",
                () -> "payment-transaction-test-signing-secret-32-bytes");
        properties.add("framework.auth.gate-audience-uri", () -> "https://framework.test/gate");
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class Channel {
        @Bean
        PaymentChannelAdapter channel() {
            return mock(PaymentChannelAdapter.class);
        }
    }

    @Autowired PaymentAccountService payments;
    @Autowired PaymentChannelAdapter channel;
    @Autowired PluginSchemaMigrator migrations;
    @Autowired JdbcTemplate jdbc;
    @Autowired PlatformTransactionManager transactions;
    private PaymentAccountAccess.Order order;

    @BeforeEach
    void initialize() throws Exception {
        Path jar =
                Path.of(
                                "..",
                                "framework-plugin-payment",
                                "target",
                                "framework-plugin-payment-0.1.0-SNAPSHOT.jar")
                        .toAbsolutePath();
        try (var loader = new URLClassLoader(new java.net.URL[] {jar.toUri().toURL()}, null)) {
            migrations.migrate("io.framework.payment", loader);
        }
        reset(channel);
        String id = UUID.randomUUID().toString();
        String accountId = "pay.a" + id.replace("-", "");
        payments.create(
                accountId,
                "Transaction test",
                "WECHAT",
                "merchant-test",
                "app-test",
                null,
                "secret:test",
                null,
                OWNER);
        order = payments.appendAcceptedOrder(id, accountId, OWNER, 100, "CNY", "Test", null, "{}");
    }

    @Test
    void channelFailureLeavesAcceptedOrderRetryableAndSuccessfulRetryCommits() {
        when(channel.chargeCode(any(), any(), any(), any()))
                .thenAnswer(
                        invocation -> {
                            assertThat(
                                            TransactionSynchronizationManager
                                                    .isActualTransactionActive())
                                    .isFalse();
                            throw new IllegalStateException("Channel unavailable");
                        });
        assertThatThrownBy(() -> payments.chargeWithAuthCode(order.orderId(), OWNER, "proof", null))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("Channel unavailable");
        var unchanged = payments.findOrder(order.orderId(), OWNER).orElseThrow();
        assertThat(unchanged.status()).isEqualTo("ACCEPTED");
        assertThat(unchanged.revision()).isEqualTo(1);
        doAnswer(
                        invocation -> {
                            assertThat(
                                            TransactionSynchronizationManager
                                                    .isActualTransactionActive())
                                    .isFalse();
                            return new PaymentChannelAdapter.ChargeCodeResult(
                                    true, false, "trade-success", null);
                        })
                .when(channel)
                .chargeCode(any(), any(), any(), any());
        assertThat(payments.chargeWithAuthCode(order.orderId(), OWNER, "proof", null).paid())
                .isTrue();
        var completed = payments.findOrder(order.orderId(), OWNER).orElseThrow();
        assertThat(completed.status()).isEqualTo("COMPLETED");
        assertThat(completed.revision()).isEqualTo(2);
        assertThat(completed.channelTradeId()).isEqualTo("trade-success");
    }

    @Test
    void suspendsCallerTransactionAndCommitsChannelResultBeforeCallerRollback() {
        when(channel.chargeCode(any(), any(), any(), any()))
                .thenAnswer(
                        invocation -> {
                            assertThat(
                                            TransactionSynchronizationManager
                                                    .isActualTransactionActive())
                                    .isFalse();
                            return new PaymentChannelAdapter.ChargeCodeResult(
                                    true, false, "independent-trade", null);
                        });
        new TransactionTemplate(transactions)
                .executeWithoutResult(
                        transaction -> {
                            assertThat(
                                            TransactionSynchronizationManager
                                                    .isActualTransactionActive())
                                    .isTrue();
                            payments.chargeWithAuthCode(order.orderId(), OWNER, "proof", null);
                            assertThat(
                                            TransactionSynchronizationManager
                                                    .isActualTransactionActive())
                                    .isTrue();
                            transaction.setRollbackOnly();
                        });
        var committed = payments.findOrder(order.orderId(), OWNER).orElseThrow();
        assertThat(committed.status()).isEqualTo("COMPLETED");
        assertThat(committed.channelTradeId()).isEqualTo("independent-trade");
    }

    @Test
    void lateChannelResultCannotOverwriteAConcurrentCompletion() {
        when(channel.chargeCode(any(), any(), any(), any()))
                .thenAnswer(
                        invocation -> {
                            assertThat(
                                            TransactionSynchronizationManager
                                                    .isActualTransactionActive())
                                    .isFalse();
                            jdbc.update(
                                    "UPDATE fw_plugin_payment_order SET status='COMPLETED', revision=revision+1, channel_trade_id='concurrent-trade' WHERE owner_app_code=? AND order_id=?",
                                    OWNER,
                                    order.orderId());
                            return new PaymentChannelAdapter.ChargeCodeResult(
                                    true, false, "late-trade", null);
                        });
        assertThatThrownBy(() -> payments.chargeWithAuthCode(order.orderId(), OWNER, "proof", null))
                .isInstanceOf(ResponseStatusException.class)
                .satisfies(
                        failure ->
                                assertThat(
                                                ((ResponseStatusException) failure)
                                                        .getStatusCode()
                                                        .value())
                                        .isEqualTo(409));
        var current = payments.findOrder(order.orderId(), OWNER).orElseThrow();
        assertThat(current.channelTradeId()).isEqualTo("concurrent-trade");
        assertThat(current.revision()).isEqualTo(2);
    }

    @Test
    void refundChannelAndReadOnlyPrepayAlsoExecuteOutsideTransactions() {
        when(channel.prepay(any(), any(), any(), any(), any()))
                .thenAnswer(
                        invocation -> {
                            assertThat(
                                            TransactionSynchronizationManager
                                                    .isActualTransactionActive())
                                    .isFalse();
                            return new PaymentChannelAdapter.PrepayResult("prepay-test", "{}");
                        });
        assertThat(payments.prepayOrder(order.orderId(), OWNER, "buyer", null, "JSAPI").prepayId())
                .isEqualTo("prepay-test");
        var completed =
                payments.markOrderCompleted(order.orderId(), OWNER, order.revision(), "paid-trade");
        var refund =
                payments.appendAcceptedRefund(
                        UUID.randomUUID().toString(), completed.orderId(), OWNER, 50, "Test", "{}");
        when(channel.refund(any(), any(), any()))
                .thenAnswer(
                        invocation -> {
                            assertThat(
                                            TransactionSynchronizationManager
                                                    .isActualTransactionActive())
                                    .isFalse();
                            return new PaymentChannelAdapter.RefundResult("refund-trade");
                        });
        assertThat(payments.executeChannelRefund(refund.refundId(), OWNER).status())
                .isEqualTo("COMPLETED");
    }
}
