package br.com.insurtech.policybilling.application.usecase;

import br.com.insurtech.policybilling.TestFixtures;
import br.com.insurtech.policybilling.application.port.out.BillingCycleRepositoryPort;
import br.com.insurtech.policybilling.application.port.out.PolicyRepositoryPort;
import br.com.insurtech.policybilling.domain.model.PolicyStatus;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.api.Test;
import java.time.LocalDate;
import java.util.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

class SuspendOverduePoliciesUseCaseImplTest {
    PolicyRepositoryPort policies = mock(PolicyRepositoryPort.class);
    BillingCycleRepositoryPort cycles = mock(BillingCycleRepositoryPort.class);
    SuspendOverduePoliciesUseCaseImpl useCase = new SuspendOverduePoliciesUseCaseImpl(
            policies, cycles, new PolicyBatchProcessor(Runnable::run, 2));
    LocalDate today = LocalDate.of(2026, 6, 11);

    @ParameterizedTest @ValueSource(booleans = {true, false})
    void checksPersistedDebtAgainAfterLockInsteadOfDueDay(boolean unpaid) {
        var policy = TestFixtures.activePolicy();
        when(policies.findSuspensionCandidates(today, null, 2)).thenReturn(List.of(policy.id()));
        when(policies.findByIdForUpdate(policy.id())).thenReturn(Optional.of(policy));
        when(cycles.hasOverdueCycles(policy.id(), today)).thenReturn(unpaid);
        useCase.execute(today);
        assertThat(policy.status()).isEqualTo(unpaid ? PolicyStatus.SUSPENDED : PolicyStatus.ACTIVE);
        assertThat(policy.suspendedAt()).isEqualTo(unpaid ? today.atStartOfDay() : null);
        verify(policies, times(unpaid ? 1 : 0)).save(policy);
    }

    @Test void previouslySuspendedPolicyDoesNotResetTenDayDeadline() {
        var policy = TestFixtures.policyWithStatus(PolicyStatus.SUSPENDED);
        when(policies.findSuspensionCandidates(today, null, 2)).thenReturn(List.of(policy.id()));
        when(policies.findByIdForUpdate(policy.id())).thenReturn(Optional.of(policy));
        useCase.execute(today);
        assertThat(policy.suspendedAt()).isEqualTo(TestFixtures.SUSPENDED_AT);
        verifyNoInteractions(cycles);
        verify(policies, never()).save(any());
    }
}
