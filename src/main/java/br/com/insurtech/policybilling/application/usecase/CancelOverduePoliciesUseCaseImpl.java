package br.com.insurtech.policybilling.application.usecase;

import br.com.insurtech.policybilling.application.port.in.CancelOverduePoliciesUseCase;
import br.com.insurtech.policybilling.application.port.out.BillingCycleRepositoryPort;
import br.com.insurtech.policybilling.application.port.out.PolicyCanceledEvent;
import br.com.insurtech.policybilling.application.port.out.PolicyEventOutboxPort;
import br.com.insurtech.policybilling.application.port.out.PolicyRepositoryPort;
import br.com.insurtech.policybilling.domain.model.PolicyStatus;
import java.time.Clock;
import java.time.LocalDate;
import java.util.Objects;
import java.util.UUID;

public class CancelOverduePoliciesUseCaseImpl implements CancelOverduePoliciesUseCase {
    private final PolicyRepositoryPort policies;
    private final BillingCycleRepositoryPort cycles;
    private final PolicyEventOutboxPort outbox;
    private final PolicyBatchProcessor batches;
    private final Clock clock;

    public CancelOverduePoliciesUseCaseImpl(PolicyRepositoryPort policies, BillingCycleRepositoryPort cycles,
            PolicyEventOutboxPort outbox, PolicyBatchProcessor batches, Clock clock) {
        this.policies = Objects.requireNonNull(policies);
        this.cycles = Objects.requireNonNull(cycles);
        this.outbox = Objects.requireNonNull(outbox);
        this.batches = Objects.requireNonNull(batches);
        this.clock = Objects.requireNonNull(clock);
    }

    @Override
    public void execute(LocalDate today) {
        Objects.requireNonNull(today);
        batches.process((after, limit) -> policies.findCancellationCandidates(today, after, limit), id ->
            policies.findByIdForUpdate(id).ifPresent(policy -> {
                if (policy.status() != PolicyStatus.SUSPENDED
                        || policy.suspendedAt().toLocalDate().isAfter(today.minusDays(10))
                        || !cycles.hasOverdueCycles(id, today)) return;
                policy.cancelDueToNonPayment();
                policies.save(policy);
                outbox.appendPolicyCanceledEvent(
                        new PolicyCanceledEvent(UUID.randomUUID(), id, policy.customerId(), clock.instant()));
            }));
    }
}
