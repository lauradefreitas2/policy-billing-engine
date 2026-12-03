package br.com.insurtech.policybilling.application.usecase;

import br.com.insurtech.policybilling.TestFixtures;
import br.com.insurtech.policybilling.application.port.out.BillingCycleRepositoryPort;
import br.com.insurtech.policybilling.application.port.out.PolicyRepositoryPort;
import br.com.insurtech.policybilling.domain.model.BillingCycle;
import br.com.insurtech.policybilling.domain.model.PolicyStatus;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import java.time.LocalDate;
import java.util.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

class ProcessDailyBillingUseCaseImplTest {
    PolicyRepositoryPort policies = mock(PolicyRepositoryPort.class);
    BillingCycleRepositoryPort cycles = mock(BillingCycleRepositoryPort.class);
    ProcessDailyBillingUseCaseImpl useCase = new ProcessDailyBillingUseCaseImpl(
            policies, cycles, new PolicyBatchProcessor(Runnable::run, 2));

    @Test void recoversMissedMonthsAndRepeatedJobCannotBillAgain() {
        var policy = TestFixtures.activePolicy();
        var today = LocalDate.of(2026, 8, 10);
        when(policies.findBillingCandidates(today, null, 2)).thenReturn(List.of(policy.id()));
        when(policies.findByIdForUpdate(policy.id())).thenReturn(Optional.of(policy));
        useCase.execute(today);
        policy.confirmPayment();
        useCase.execute(today);
        var captor = ArgumentCaptor.forClass(BillingCycle.class);
        verify(cycles, times(3)).save(captor.capture());
        assertThat(captor.getAllValues()).extracting(BillingCycle::dueDate)
                .containsExactly(LocalDate.of(2026, 6, 10), LocalDate.of(2026, 7, 10), today);
        assertThat(policy.nextBillingDate()).isEqualTo(LocalDate.of(2026, 9, 10));
        assertThat(policy.status()).isEqualTo(PolicyStatus.ACTIVE);
        verify(policies, times(1)).save(policy);
    }

    @Test void rechecksCancellationAfterTakingLock() {
        var policy = TestFixtures.policyWithStatus(PolicyStatus.CANCELED);
        var today = LocalDate.of(2026, 6, 10);
        when(policies.findBillingCandidates(today, null, 2)).thenReturn(List.of(policy.id()));
        when(policies.findByIdForUpdate(policy.id())).thenReturn(Optional.of(policy));
        useCase.execute(today);
        verifyNoInteractions(cycles);
        verify(policies, never()).save(any());
    }

    @Test void futureBillingIsNotOpened() {
        var policy = TestFixtures.activePolicy();
        var today = LocalDate.of(2026, 6, 9);
        when(policies.findBillingCandidates(today, null, 2)).thenReturn(List.of(policy.id()));
        when(policies.findByIdForUpdate(policy.id())).thenReturn(Optional.of(policy));
        useCase.execute(today);
        verifyNoInteractions(cycles);
    }
}
