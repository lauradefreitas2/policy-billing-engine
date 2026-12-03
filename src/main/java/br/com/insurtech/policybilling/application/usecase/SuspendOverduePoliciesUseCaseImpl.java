package br.com.insurtech.policybilling.application.usecase;

import br.com.insurtech.policybilling.application.port.in.SuspendOverduePoliciesUseCase;
import br.com.insurtech.policybilling.application.port.out.BillingCycleRepositoryPort;
import br.com.insurtech.policybilling.application.port.out.PolicyRepositoryPort;
import br.com.insurtech.policybilling.domain.model.PolicyStatus;
import java.time.LocalDate;
import java.util.Objects;

public class SuspendOverduePoliciesUseCaseImpl implements SuspendOverduePoliciesUseCase {
    private final PolicyRepositoryPort policies;
    private final BillingCycleRepositoryPort cycles;
    private final PolicyBatchProcessor batches;

    public SuspendOverduePoliciesUseCaseImpl(PolicyRepositoryPort policies,
            BillingCycleRepositoryPort cycles, PolicyBatchProcessor batches) {
        this.policies = Objects.requireNonNull(policies);
        this.cycles = Objects.requireNonNull(cycles);
        this.batches = Objects.requireNonNull(batches);
    }

    @Override
    public void execute(LocalDate today) {
        Objects.requireNonNull(today);
        batches.process((after, limit) -> policies.findSuspensionCandidates(today, after, limit), id ->
            policies.findByIdForUpdate(id).ifPresent(policy -> {
                if ((policy.status() == PolicyStatus.ACTIVE || policy.status() == PolicyStatus.PENDING_PAYMENT)
                        && cycles.hasOverdueCycles(id, today)) {
                    policy.suspendDueToNonPayment(today.atStartOfDay());
                    policies.save(policy);
                }
            }));
    }
}
