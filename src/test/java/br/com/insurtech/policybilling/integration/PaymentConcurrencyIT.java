package br.com.insurtech.policybilling.integration;

import br.com.insurtech.policybilling.domain.exception.DomainException;
import br.com.insurtech.policybilling.domain.model.PolicyStatus;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import java.time.*;
import java.util.concurrent.*;
import static org.assertj.core.api.Assertions.*;
import static org.awaitility.Awaitility.await;

class PaymentConcurrencyIT extends BillingIntegrationSupport {
    @Autowired PlatformTransactionManager transactionManager;

    @Test void paymentHoldingRowLockWinsAgainstStaleCancellationCandidate() throws Exception {
        var p = issueAndBill();
        var payment = payment(p.id(), cycle(p.id()), "before-cancellation");
        clock.setDate(LocalDate.of(2026, 6, 11));
        suspend.execute(LocalDate.now(clock));
        clock.setDate(LocalDate.of(2026, 6, 21));
        try (var pool = Executors.newSingleThreadExecutor()) {
            var worker = new java.util.concurrent.atomic.AtomicReference<Future<?>>();
            new TransactionTemplate(transactionManager).executeWithoutResult(tx -> {
                policies.findByIdForUpdate(p.id()).orElseThrow();
                worker.set(pool.submit(() -> cancel.execute(LocalDate.now(clock))));
                awaitPolicyLockWaiter();
                confirm.execute(payment);
            });
            worker.get().get(10, TimeUnit.SECONDS);
        }
        assertThat(policies.findById(p.id()).orElseThrow().status()).isEqualTo(PolicyStatus.ACTIVE);
        assertThat(jdbc.queryForObject("select count(*) from outbox_events", Integer.class)).isZero();
        assertThat(jdbc.queryForObject("select count(*) from payment_receipts", Integer.class)).isEqualTo(1);
    }

    @Test void paymentHoldingRowLockWinsAgainstStaleSuspensionCandidate() throws Exception {
        var p = issueAndBill();
        var payment = payment(p.id(), cycle(p.id()), "before-suspension");
        clock.setDate(LocalDate.of(2026, 6, 11));
        try (var pool = Executors.newSingleThreadExecutor()) {
            var worker = new java.util.concurrent.atomic.AtomicReference<Future<?>>();
            new TransactionTemplate(transactionManager).executeWithoutResult(tx -> {
                policies.findByIdForUpdate(p.id()).orElseThrow();
                worker.set(pool.submit(() -> suspend.execute(LocalDate.now(clock))));
                awaitPolicyLockWaiter();
                confirm.execute(payment);
            });
            worker.get().get(10, TimeUnit.SECONDS);
        }
        assertThat(policies.findById(p.id()).orElseThrow().status()).isEqualTo(PolicyStatus.ACTIVE);
        assertThat(policies.findById(p.id()).orElseThrow().suspendedAt()).isNull();
    }

    @Test void cancellationCommittedFirstRejectsPaymentWithoutReceipt() {
        var p = issueAndBill();
        var payment = payment(p.id(), cycle(p.id()), "too-late");
        clock.setDate(LocalDate.of(2026, 6, 11));
        suspend.execute(LocalDate.now(clock));
        clock.setDate(LocalDate.of(2026, 6, 21));
        cancel.execute(LocalDate.now(clock));
        assertThatThrownBy(() -> confirm.execute(payment)).isInstanceOf(DomainException.class);
        assertThat(jdbc.queryForObject("select count(*) from payment_receipts", Integer.class)).isZero();
        assertThat(cycle(p.id()).paidAt()).isNull();
        assertThat(jdbc.queryForObject("select count(*) from outbox_events", Integer.class)).isEqualTo(1);
    }

    @Test void simultaneousDuplicatePaymentsCreateOneReceiptAndOneSettlement() throws Exception {
        var p = issueAndBill();
        var command = payment(p.id(), cycle(p.id()), "concurrent");
        var barrier = new CyclicBarrier(2);
        try (var pool = Executors.newFixedThreadPool(2)) {
            Callable<PolicyStatus> task = () -> {
                barrier.await(5, TimeUnit.SECONDS);
                return confirm.execute(command).status();
            };
            var a = pool.submit(task);
            var b = pool.submit(task);
            assertThat(a.get(10, TimeUnit.SECONDS)).isEqualTo(PolicyStatus.ACTIVE);
            assertThat(b.get(10, TimeUnit.SECONDS)).isEqualTo(PolicyStatus.ACTIVE);
        }
        assertThat(jdbc.queryForObject("select count(*) from payment_receipts", Integer.class)).isEqualTo(1);
        assertThat(cycle(p.id()).paidAt()).isEqualTo(clock.instant());
    }

    @Test void receiptFailureRollsBackCycleAndPolicyTogether() {
        var p = issueAndBill();
        jdbc.execute("ALTER TABLE payment_receipts ADD CONSTRAINT test_reject_receipt CHECK (transaction_id <> 'rejected')");
        try {
            assertThatThrownBy(() -> confirm.execute(payment(p.id(), cycle(p.id()), "rejected")))
                    .isInstanceOf(RuntimeException.class);
            assertThat(cycle(p.id()).paidAt()).isNull();
            assertThat(policies.findById(p.id()).orElseThrow().status()).isEqualTo(PolicyStatus.PENDING_PAYMENT);
        } finally {
            jdbc.execute("ALTER TABLE payment_receipts DROP CONSTRAINT test_reject_receipt");
        }
    }

    private void awaitPolicyLockWaiter() {
        await().atMost(Duration.ofSeconds(5)).until(() -> jdbc.queryForObject("""
                select count(*) from pg_stat_activity
                where wait_event_type = 'Lock' and query like '%policies%'
                """, Integer.class) > 0);
    }
}
