package br.com.insurtech.policybilling.application.port.out;

import br.com.insurtech.policybilling.domain.model.Policy;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.time.LocalDate;

public interface PolicyRepositoryPort {

    Policy save(Policy policy);

    Optional<Policy> findById(UUID id);

    Optional<Policy> findByIdForUpdate(UUID id);

    List<UUID> findBillingCandidates(LocalDate today, UUID after, int limit);

    List<UUID> findSuspensionCandidates(LocalDate today, UUID after, int limit);

    List<UUID> findCancellationCandidates(LocalDate today, UUID after, int limit);

}
