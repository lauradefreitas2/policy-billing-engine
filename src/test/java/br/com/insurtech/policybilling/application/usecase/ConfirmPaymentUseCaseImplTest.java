package br.com.insurtech.policybilling.application.usecase;

import br.com.insurtech.policybilling.TestFixtures;
import br.com.insurtech.policybilling.application.exception.PolicyNotFoundException;
import br.com.insurtech.policybilling.application.port.in.ConfirmPaymentCommand;
import br.com.insurtech.policybilling.application.port.in.SuccessfulPaymentStatus;
import br.com.insurtech.policybilling.application.port.out.BillingCycleRepositoryPort;
import br.com.insurtech.policybilling.application.port.out.PaymentReceiptRepositoryPort;
import br.com.insurtech.policybilling.application.port.out.PolicyRepositoryPort;
import br.com.insurtech.policybilling.domain.exception.DomainException;
import br.com.insurtech.policybilling.domain.model.BillingCycle;
import br.com.insurtech.policybilling.domain.model.PaymentReceipt;
import br.com.insurtech.policybilling.domain.model.Policy;
import br.com.insurtech.policybilling.domain.model.PolicyStatus;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

@ExtendWith(MockitoExtension.class)
class ConfirmPaymentUseCaseImplTest {
    @Mock PolicyRepositoryPort policies;
    @Mock BillingCycleRepositoryPort cycles;
    @Mock PaymentReceiptRepositoryPort receipts;
    static final Instant NOW = Instant.parse("2026-06-21T12:00:00Z");
    ConfirmPaymentUseCaseImpl useCase;
    BillingCycle cycle = new BillingCycle(UUID.randomUUID(), TestFixtures.POLICY_ID,
            LocalDate.of(2026, 6, 10), TestFixtures.MONTHLY_PREMIUM, "BRL", null);

    @BeforeEach void setup() {
        useCase = new ConfirmPaymentUseCaseImpl(policies, cycles, receipts,
                Clock.fixed(NOW, ZoneId.of("America/Recife")));
    }

    @ParameterizedTest
    @EnumSource(value = PolicyStatus.class, names = {"ACTIVE", "PENDING_PAYMENT", "SUSPENDED"})
    void settlesExactCycleAndReactivatesOnlyWhenDebtIsCleared(PolicyStatus status) {
        Policy policy = policy(status);
        when(cycles.findById(cycle.id())).thenReturn(Optional.of(cycle));
        when(policies.save(policy)).thenReturn(policy);
        Policy result = useCase.execute(command("tx-1", cycle.amount()));
        assertThat(result.status()).isEqualTo(PolicyStatus.ACTIVE);
        assertThat(result.suspendedAt()).isNull();
        verify(cycles).save(cycle.settle(cycle.amount(), "BRL", NOW));
        verify(receipts).save(new PaymentReceipt("tx-1", policy.id(), cycle.id(), cycle.amount(), "BRL", NOW));
    }

    @Test void oldReplayDoesNotReactivateNewDebtOrWriteAnything() {
        Policy policy = policy(PolicyStatus.SUSPENDED);
        when(receipts.findByTransactionId("tx-1")).thenReturn(Optional.of(
                new PaymentReceipt("tx-1", policy.id(), cycle.id(), cycle.amount(), "BRL", NOW.minusSeconds(86400))));
        assertThat(useCase.execute(command("tx-1", cycle.amount()))).isSameAs(policy);
        assertThat(policy.status()).isEqualTo(PolicyStatus.SUSPENDED);
        verifyNoInteractions(cycles);
        verify(policies, never()).save(any());
        verify(receipts, never()).save(any());
    }

    @Test void transactionIdentityCannotBeReusedForDifferentPayment() {
        Policy policy = policy(PolicyStatus.ACTIVE);
        when(receipts.findByTransactionId("tx-1")).thenReturn(Optional.of(
                new PaymentReceipt("tx-1", policy.id(), UUID.randomUUID(), cycle.amount(), "BRL", NOW)));
        assertThatThrownBy(() -> useCase.execute(command("tx-1", cycle.amount()))).isInstanceOf(DomainException.class);
        verifyNoInteractions(cycles);
        verify(policies, never()).save(any());
    }

    @Test void partialDebtSettlementDoesNotClearSuspension() {
        Policy policy = policy(PolicyStatus.SUSPENDED);
        when(cycles.findById(cycle.id())).thenReturn(Optional.of(cycle));
        when(cycles.hasOverdueCycles(policy.id(), LocalDate.of(2026, 6, 21))).thenReturn(true);
        useCase.execute(command("tx-1", cycle.amount()));
        assertThat(policy.status()).isEqualTo(PolicyStatus.SUSPENDED);
        assertThat(policy.suspendedAt()).isEqualTo(TestFixtures.SUSPENDED_AT);
        verify(receipts).save(any());
    }

    @Test void currentUnpaidCycleKeepsPendingWithoutOldSuspension() {
        Policy policy = policy(PolicyStatus.SUSPENDED);
        when(cycles.findById(cycle.id())).thenReturn(Optional.of(cycle));
        when(cycles.hasUnpaidCycles(policy.id())).thenReturn(true);
        useCase.execute(command("tx-1", cycle.amount()));
        assertThat(policy.status()).isEqualTo(PolicyStatus.PENDING_PAYMENT);
        assertThat(policy.suspendedAt()).isNull();
    }

    @Test void wrongAmountDoesNotWriteReceiptOrPolicy() {
        policy(PolicyStatus.PENDING_PAYMENT);
        when(cycles.findById(cycle.id())).thenReturn(Optional.of(cycle));
        assertThatThrownBy(() -> useCase.execute(command("tx-1", BigDecimal.ONE))).isInstanceOf(DomainException.class);
        verify(cycles, never()).save(any());
        verify(receipts, never()).save(any());
        verify(policies, never()).save(any());
    }

    @Test void canceledPolicyCannotReceiveNewPayment() {
        policy(PolicyStatus.CANCELED);
        when(cycles.findById(cycle.id())).thenReturn(Optional.of(cycle));
        assertThatThrownBy(() -> useCase.execute(command("tx-1", cycle.amount()))).isInstanceOf(DomainException.class);
        verify(cycles, never()).save(any());
        verify(receipts, never()).save(any());
    }

    @Test void anotherPolicyCycleCannotBePaid() {
        policy(PolicyStatus.ACTIVE);
        when(cycles.findById(cycle.id())).thenReturn(Optional.of(new BillingCycle(cycle.id(), UUID.randomUUID(),
                cycle.dueDate(), cycle.amount(), "BRL", null)));
        assertThatThrownBy(() -> useCase.execute(command("tx-1", cycle.amount()))).isInstanceOf(DomainException.class);
        verify(cycles, never()).save(any());
    }

    @Test void missingPolicyIsNotFound() {
        assertThatThrownBy(() -> useCase.execute(command("tx-1", cycle.amount()))).isInstanceOf(PolicyNotFoundException.class);
        verifyNoInteractions(cycles, receipts);
    }

    @Test void missingCycleCannotBeConfirmed() {
        policy(PolicyStatus.ACTIVE);
        assertThatThrownBy(() -> useCase.execute(command("tx-1", cycle.amount()))).isInstanceOf(DomainException.class);
        verify(receipts, never()).save(any());
    }

    @Test void invalidInputFailsBeforePersistence() {
        assertThatThrownBy(() -> useCase.execute(null)).isInstanceOf(DomainException.class);
        assertThatThrownBy(() -> useCase.execute(command(" ", cycle.amount()))).isInstanceOf(DomainException.class);
        assertThatThrownBy(() -> useCase.execute(command("x", new BigDecimal("1.001")))).isInstanceOf(DomainException.class);
        verifyNoInteractions(policies, cycles, receipts);
    }

    private Policy policy(PolicyStatus status) {
        Policy p = TestFixtures.policyWithStatus(TestFixtures.POLICY_ID, TestFixtures.CUSTOMER_ID, 10, status);
        when(policies.findByIdForUpdate(p.id())).thenReturn(Optional.of(p));
        return p;
    }

    private ConfirmPaymentCommand command(String id, BigDecimal amount) {
        return new ConfirmPaymentCommand(cycle.policyId(), cycle.id(), id, amount, "BRL", SuccessfulPaymentStatus.SUCCEEDED);
    }
}
