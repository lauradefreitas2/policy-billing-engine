package br.com.insurtech.policybilling.application.usecase;

import br.com.insurtech.policybilling.application.port.in.ProcessDailyBillingUseCase;
import br.com.insurtech.policybilling.application.port.out.BillingCycleRepositoryPort;
import br.com.insurtech.policybilling.application.port.out.PolicyRepositoryPort;
import br.com.insurtech.policybilling.domain.model.BillingCycle;
import java.time.LocalDate;
import java.util.Objects;
import java.util.UUID;

public class ProcessDailyBillingUseCaseImpl implements ProcessDailyBillingUseCase {
    private final PolicyRepositoryPort policies;
    private final BillingCycleRepositoryPort cycles;
    private final PolicyBatchProcessor batches;

    public ProcessDailyBillingUseCaseImpl(PolicyRepositoryPort policies,
            BillingCycleRepositoryPort cycles, PolicyBatchProcessor batches) {
        this.policies = Objects.requireNonNull(policies);
        this.cycles = Objects.requireNonNull(cycles);
        this.batches = Objects.requireNonNull(batches);
    }

    @Override
    public void execute(LocalDate today) {
        Objects.requireNonNull(today);
        batches.process((after, limit) -> policies.findBillingCandidates(today, after, limit), id ->
            policies.findByIdForUpdate(id).ifPresent(policy -> {
                if (!policy.isDueForBilling(today)) return;
                // Recover missed months after downtime, preserving one cycle per contractual due date.
                while (policy.isDueForBilling(today)) {
                    LocalDate due = policy.nextBillingDate();
                    if (cycles.findByPolicyAndDueDate(id, due).isEmpty()) {
                        cycles.save(new BillingCycle(UUID.randomUUID(), id, due, policy.monthlyPremium(), "BRL", null));
                    }
                    policy.openBillingCycle();
                }
                policies.save(policy);
            }));
    }
}
