package br.com.insurtech.policybilling.application.usecase;

import br.com.insurtech.policybilling.application.exception.PolicyNotFoundException;
import br.com.insurtech.policybilling.application.port.in.GetPolicyBillingUseCase;
import br.com.insurtech.policybilling.application.port.out.BillingCycleRepositoryPort;
import br.com.insurtech.policybilling.application.port.out.PolicyRepositoryPort;
import br.com.insurtech.policybilling.domain.exception.DomainException;
import br.com.insurtech.policybilling.domain.model.BillingCycle;
import br.com.insurtech.policybilling.domain.model.Policy;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public class GetPolicyBillingUseCaseImpl implements GetPolicyBillingUseCase {
    private final PolicyRepositoryPort policies;
    private final BillingCycleRepositoryPort cycles;

    public GetPolicyBillingUseCaseImpl(PolicyRepositoryPort policies, BillingCycleRepositoryPort cycles) {
        this.policies = policies;
        this.cycles = cycles;
    }

    @Override
    public Policy findPolicy(UUID policyId) {
        return policies.findById(policyId).orElseThrow(() -> new PolicyNotFoundException(policyId));
    }

    @Override
    public List<BillingCycle> findCycles(UUID policyId, LocalDate before, int limit) {
        if (limit < 1 || limit > 100) throw new DomainException("limit must be between 1 and 100");
        findPolicy(policyId);
        return cycles.findByPolicy(policyId, before, limit);
    }
}
