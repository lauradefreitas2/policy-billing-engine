package br.com.insurtech.policybilling.application.port.out;

import br.com.insurtech.policybilling.domain.model.BillingCycle;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface BillingCycleRepositoryPort {
    BillingCycle save(BillingCycle cycle);
    Optional<BillingCycle> findById(UUID id);
    Optional<BillingCycle> findByPolicyAndDueDate(UUID policyId, LocalDate dueDate);
    boolean hasUnpaidCycles(UUID policyId);
    boolean hasOverdueCycles(UUID policyId, LocalDate today);
    List<BillingCycle> findByPolicy(UUID policyId, LocalDate before, int limit);
}

