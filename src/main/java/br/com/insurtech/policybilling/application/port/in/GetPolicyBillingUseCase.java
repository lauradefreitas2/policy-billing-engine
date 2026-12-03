package br.com.insurtech.policybilling.application.port.in;

import br.com.insurtech.policybilling.domain.model.BillingCycle;
import br.com.insurtech.policybilling.domain.model.Policy;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public interface GetPolicyBillingUseCase {
    Policy findPolicy(UUID policyId);
    List<BillingCycle> findCycles(UUID policyId, LocalDate before, int limit);
}
