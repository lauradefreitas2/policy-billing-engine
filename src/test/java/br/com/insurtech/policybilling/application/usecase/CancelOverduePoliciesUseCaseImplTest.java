package br.com.insurtech.policybilling.application.usecase;

import br.com.insurtech.policybilling.TestFixtures;
import br.com.insurtech.policybilling.application.port.out.*;
import br.com.insurtech.policybilling.domain.model.PolicyStatus;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import java.time.*;
import java.util.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

class CancelOverduePoliciesUseCaseImplTest {
    PolicyRepositoryPort policies = mock(PolicyRepositoryPort.class);
    BillingCycleRepositoryPort cycles = mock(BillingCycleRepositoryPort.class);
    PolicyEventOutboxPort outbox = mock(PolicyEventOutboxPort.class);
    Instant now = Instant.parse("2026-06-21T12:00:00Z");
    CancelOverduePoliciesUseCaseImpl useCase = new CancelOverduePoliciesUseCaseImpl(
            policies, cycles, outbox, new PolicyBatchProcessor(Runnable::run, 2), Clock.fixed(now, ZoneOffset.UTC));

    @ParameterizedTest @CsvSource({"20,false", "21,true", "22,true"})
    void cancelsOnlyAtTenDaysAndProducesStableEventIdentity(int day, boolean canceled) {
        var policy = TestFixtures.policyWithStatus(PolicyStatus.SUSPENDED);
        LocalDate today = LocalDate.of(2026, 6, day);
        when(policies.findCancellationCandidates(today, null, 2)).thenReturn(List.of(policy.id()));
        when(policies.findByIdForUpdate(policy.id())).thenReturn(Optional.of(policy));
        if (canceled) when(cycles.hasOverdueCycles(policy.id(), today)).thenReturn(true);
        useCase.execute(today);
        assertThat(policy.status()).isEqualTo(canceled ? PolicyStatus.CANCELED : PolicyStatus.SUSPENDED);
        verify(policies, times(canceled ? 1 : 0)).save(policy);
        if (canceled) {
            var captor = ArgumentCaptor.forClass(PolicyCanceledEvent.class);
            verify(outbox).appendPolicyCanceledEvent(captor.capture());
            assertThat(captor.getValue().eventId()).isNotNull();
            assertThat(captor.getValue().policyId()).isEqualTo(policy.id());
            assertThat(captor.getValue().canceledAt()).isEqualTo(now);
        } else verifyNoInteractions(outbox);
    }

    @Test void paymentWinningLockPreventsCancellationAndEvent() {
        var policy = TestFixtures.activePolicy();
        var today = LocalDate.of(2026, 6, 21);
        when(policies.findCancellationCandidates(today, null, 2)).thenReturn(List.of(policy.id()));
        when(policies.findByIdForUpdate(policy.id())).thenReturn(Optional.of(policy));
        useCase.execute(today);
        verifyNoInteractions(cycles, outbox);
        verify(policies, never()).save(any());
    }
}
