package br.com.insurtech.policybilling.infrastructure.adapter.out.persistence;

import br.com.insurtech.policybilling.application.port.out.PolicyRepositoryPort;
import br.com.insurtech.policybilling.domain.model.Policy;
import br.com.insurtech.policybilling.infrastructure.adapter.out.persistence.entity.PolicyEntity;
import br.com.insurtech.policybilling.infrastructure.adapter.out.persistence.mapper.PolicyMapper;
import org.springframework.stereotype.Component;
import org.springframework.jdbc.core.JdbcTemplate;
import java.time.LocalDate;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

@Component
public class PolicyPersistenceAdapter implements PolicyRepositoryPort {

    private final SpringDataPolicyRepository policyRepository;
    private final JdbcTemplate jdbc;

    public PolicyPersistenceAdapter(SpringDataPolicyRepository policyRepository, JdbcTemplate jdbc) {
        this.policyRepository = Objects.requireNonNull(policyRepository, "policyRepository must not be null");
        this.jdbc = Objects.requireNonNull(jdbc);
    }

    @Override
    public Optional<Policy> findByIdForUpdate(UUID id) {
        return policyRepository.findLockedById(id).map(PolicyMapper::toDomain);
    }

    @Override
    public List<UUID> findBillingCandidates(LocalDate today, UUID after, int limit) {
        return jdbc.query("""
                SELECT id FROM policies WHERE status <> 'CANCELED' AND next_billing_date <= ?
                AND (?::uuid IS NULL OR id > ?) ORDER BY id LIMIT ?
                """, (rs, row) -> rs.getObject("id", UUID.class), today, after, after, limit);
    }

    @Override
    public List<UUID> findSuspensionCandidates(LocalDate today, UUID after, int limit) {
        return jdbc.query("""
                SELECT p.id FROM policies p WHERE p.status IN ('ACTIVE', 'PENDING_PAYMENT')
                AND EXISTS (SELECT 1 FROM billing_cycles c
                            WHERE c.policy_id = p.id AND c.paid_at IS NULL AND c.due_date < ?)
                AND (?::uuid IS NULL OR p.id > ?) ORDER BY p.id LIMIT ?
                """, (rs, row) -> rs.getObject("id", UUID.class), today, after, after, limit);
    }

    @Override
    public List<UUID> findCancellationCandidates(LocalDate today, UUID after, int limit) {
        return jdbc.query("""
                SELECT id FROM policies WHERE status = 'SUSPENDED' AND suspended_at < ?
                AND (?::uuid IS NULL OR id > ?) ORDER BY id LIMIT ?
                """, (rs, row) -> rs.getObject("id", UUID.class),
                today.minusDays(9).atStartOfDay(), after, after, limit);
    }

    @Override
    @SuppressWarnings("null")
    public Policy save(Policy policy) {
        PolicyEntity entity = PolicyMapper.toEntity(policy);
        PolicyEntity savedEntity = policyRepository.save(entity);
        return PolicyMapper.toDomain(savedEntity);
    }

    @Override
    public Optional<Policy> findById(UUID id) {
        Objects.requireNonNull(id, "id must not be null");
        return policyRepository.findById(id)
                .map(PolicyMapper::toDomain);
    }

}
