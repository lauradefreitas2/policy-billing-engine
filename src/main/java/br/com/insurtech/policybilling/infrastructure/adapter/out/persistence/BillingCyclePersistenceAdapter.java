package br.com.insurtech.policybilling.infrastructure.adapter.out.persistence;

import br.com.insurtech.policybilling.application.port.out.BillingCycleRepositoryPort;
import br.com.insurtech.policybilling.domain.model.BillingCycle;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Component;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Component
public class BillingCyclePersistenceAdapter implements BillingCycleRepositoryPort {
    private static final RowMapper<BillingCycle> MAPPER = (rs, row) -> new BillingCycle(
            rs.getObject("id", UUID.class), rs.getObject("policy_id", UUID.class),
            rs.getObject("due_date", LocalDate.class), rs.getBigDecimal("amount"),
            rs.getString("currency"), rs.getTimestamp("paid_at") == null ? null : rs.getTimestamp("paid_at").toInstant());
    private final JdbcTemplate jdbc;

    public BillingCyclePersistenceAdapter(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    @Override
    public BillingCycle save(BillingCycle cycle) {
        jdbc.update("""
                INSERT INTO billing_cycles (id, policy_id, due_date, amount, currency, paid_at)
                VALUES (?, ?, ?, ?, ?, ?)
                ON CONFLICT (id) DO UPDATE SET paid_at = EXCLUDED.paid_at
                """, cycle.id(), cycle.policyId(), cycle.dueDate(), cycle.amount(), cycle.currency(),
                cycle.paidAt() == null ? null : Timestamp.from(cycle.paidAt()));
        return cycle;
    }

    @Override
    public Optional<BillingCycle> findById(UUID id) {
        return jdbc.query("SELECT * FROM billing_cycles WHERE id = ?", MAPPER, id).stream().findFirst();
    }

    @Override
    public Optional<BillingCycle> findByPolicyAndDueDate(UUID policyId, LocalDate dueDate) {
        return jdbc.query("SELECT * FROM billing_cycles WHERE policy_id = ? AND due_date = ?",
                MAPPER, policyId, dueDate).stream().findFirst();
    }

    @Override
    public boolean hasUnpaidCycles(UUID policyId) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM billing_cycles WHERE policy_id = ? AND paid_at IS NULL)",
                Boolean.class, policyId));
    }

    @Override
    public boolean hasOverdueCycles(UUID policyId, LocalDate today) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM billing_cycles
                WHERE policy_id = ? AND paid_at IS NULL AND due_date < ?)
                """, Boolean.class, policyId, today));
    }

    @Override
    public List<BillingCycle> findByPolicy(UUID policyId, LocalDate before, int limit) {
        return jdbc.query("""
                SELECT * FROM billing_cycles WHERE policy_id = ?
                AND (?::date IS NULL OR due_date < ?) ORDER BY due_date DESC LIMIT ?
                """, MAPPER, policyId, before, before, limit);
    }
}
