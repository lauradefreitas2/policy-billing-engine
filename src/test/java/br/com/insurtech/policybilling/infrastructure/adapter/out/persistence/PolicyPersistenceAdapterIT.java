package br.com.insurtech.policybilling.infrastructure.adapter.out.persistence;

import br.com.insurtech.policybilling.TestFixtures;
import br.com.insurtech.policybilling.domain.model.CoverageType;
import br.com.insurtech.policybilling.domain.model.Policy;
import br.com.insurtech.policybilling.domain.model.PolicyStatus;
import br.com.insurtech.policybilling.infrastructure.adapter.out.persistence.entity.PolicyEntity;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@DataJpaTest(properties = {
        "spring.datasource.hikari.schema=persistence_adapter_test",
        "spring.flyway.default-schema=persistence_adapter_test"
})
@org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase(replace = org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase.Replace.NONE)
@Import(PolicyPersistenceAdapter.class)
class PolicyPersistenceAdapterIT extends br.com.insurtech.policybilling.integration.PostgresRabbitSupport {

    @Autowired
    private org.springframework.jdbc.core.JdbcTemplate jdbc;

    @Autowired
    private PolicyPersistenceAdapter adapter;

    @Autowired
    private SpringDataPolicyRepository repository;

    @Autowired
    private javax.sql.DataSource dataSource;

    @Test
    void shouldIgnoreUnpaidPoliciesLeftInTheHttpTestSchema() {
        org.flywaydb.core.Flyway.configure().dataSource(dataSource)
                .defaultSchema("public").schemas("public").load().migrate();
        UUID unrelated = UUID.randomUUID();
        jdbc.update("""
                insert into public.policies (id, customer_id, device_brand, device_model, device_imei,
                    device_invoice_value, coverage, monthly_premium, due_day, status, next_billing_date)
                values (?, ?, 'Apple', 'iPhone', '123456789012345', 1000, 'NEW_DEVICE_REPLACEMENT',
                    99.90, 10, 'PENDING_PAYMENT', date '2026-07-10')
                """, unrelated, UUID.randomUUID());
        jdbc.update("""
                insert into public.billing_cycles (id, policy_id, due_date, amount, currency)
                values (?, ?, date '2026-06-10', 99.90, 'BRL')
                """, UUID.randomUUID(), unrelated);

        assertThat(jdbc.queryForObject("select current_schema()", String.class)).isEqualTo("persistence_adapter_test");
        assertThat(adapter.findById(unrelated)).isEmpty();
        assertThat(adapter.findSuspensionCandidates(java.time.LocalDate.of(2026, 6, 11), null, 100)).isEmpty();
    }

    @Test
    @DisplayName("should save policy successfully")
    void shouldSavePolicySuccessfully() {
        UUID id = TestFixtures.POLICY_ID;
        UUID customerId = TestFixtures.CUSTOMER_ID;
        Policy policy = TestFixtures.activePolicy(id, customerId, TestFixtures.DUE_DAY);

        Policy savedPolicy = adapter.save(policy);

        Optional<PolicyEntity> entity = repository.findById(id);
        assertThat(savedPolicy.id()).isEqualTo(id);
        assertThat(savedPolicy.customerId()).isEqualTo(customerId);
        assertThat(savedPolicy.coverage()).isEqualTo(CoverageType.NEW_DEVICE_REPLACEMENT);
        assertThat(savedPolicy.status()).isEqualTo(PolicyStatus.ACTIVE);
        assertThat(savedPolicy.monthlyPremium()).isEqualByComparingTo("99.90");
        assertThat(savedPolicy.device().invoiceValue()).isEqualByComparingTo("5999.90");

        assertThat(entity).isPresent();
        PolicyEntity persistedEntity = entity.orElseThrow();
        assertThat(persistedEntity.getCustomerId()).isEqualTo(customerId);
        assertThat(persistedEntity.getDeviceBrand()).isEqualTo(TestFixtures.DEVICE_BRAND);
        assertThat(persistedEntity.getDeviceModel()).isEqualTo(TestFixtures.DEVICE_MODEL);
        assertThat(persistedEntity.getDeviceImei()).isEqualTo(TestFixtures.DEVICE_IMEI);
        assertThat(persistedEntity.getDeviceInvoiceValue()).isEqualByComparingTo("5999.90");
        assertThat(persistedEntity.getCoverage()).isEqualTo("NEW_DEVICE_REPLACEMENT");
        assertThat(persistedEntity.getMonthlyPremium()).isEqualByComparingTo("99.90");
        assertThat(persistedEntity.getDueDay()).isEqualTo(TestFixtures.DUE_DAY);
        assertThat(persistedEntity.getStatus()).isEqualTo("ACTIVE");
        assertThat(persistedEntity.getSuspendedAt()).isNull();
    }

    @Test
    @DisplayName("should find policy by id")
    void shouldFindPolicyById() {
        UUID id = UUID.randomUUID();
        UUID customerId = UUID.randomUUID();
        PolicyEntity entity = TestFixtures.policyEntity(id, customerId, 15, PolicyStatus.PENDING_PAYMENT);
        repository.saveAndFlush(entity);

        Optional<Policy> result = adapter.findById(id);

        assertThat(result).isPresent();
        Policy policy = result.orElseThrow();
        assertThat(policy.id()).isEqualTo(id);
        assertThat(policy.customerId()).isEqualTo(customerId);
        assertThat(policy.device().brand()).isEqualTo(TestFixtures.DEVICE_BRAND);
        assertThat(policy.device().model()).isEqualTo(TestFixtures.DEVICE_MODEL);
        assertThat(policy.device().imei()).isEqualTo(TestFixtures.DEVICE_IMEI);
        assertThat(policy.device().invoiceValue()).isEqualByComparingTo("5999.90");
        assertThat(policy.coverage()).isEqualTo(CoverageType.NEW_DEVICE_REPLACEMENT);
        assertThat(policy.monthlyPremium()).isEqualByComparingTo("99.90");
        assertThat(policy.dueDay()).isEqualTo(15);
        assertThat(policy.status()).isEqualTo(PolicyStatus.PENDING_PAYMENT);
        assertThat(policy.suspendedAt()).isNull();
    }

    @Test
    @DisplayName("should return empty when policy is not found")
    void shouldReturnEmptyWhenPolicyNotFound() {
        Optional<Policy> result = adapter.findById(UUID.randomUUID());

        assertThat(result).isEmpty();
    }

    @Test
    void shouldSelectDueCandidatesInBoundedKeysetPagesAndExcludeCanceledOrFuturePolicies() {
        var due = TestFixtures.policyEntity(UUID.randomUUID(), UUID.randomUUID(), 10, PolicyStatus.ACTIVE);
        var pending = TestFixtures.policyEntity(UUID.randomUUID(), UUID.randomUUID(), 10, PolicyStatus.PENDING_PAYMENT);
        var future = TestFixtures.policyEntity(UUID.randomUUID(), UUID.randomUUID(), 11, PolicyStatus.ACTIVE);
        var canceled = TestFixtures.policyEntity(UUID.randomUUID(), UUID.randomUUID(), 10, PolicyStatus.CANCELED);
        repository.saveAllAndFlush(List.of(due, pending, future, canceled));
        var date = java.time.LocalDate.of(2026, 6, 10);
        var first = adapter.findBillingCandidates(date, null, 1);
        var second = adapter.findBillingCandidates(date, first.getFirst(), 1);
        assertThat(java.util.stream.Stream.concat(first.stream(), second.stream()).toList())
                .containsExactlyInAnyOrder(due.getId(), pending.getId());
        assertThat(adapter.findBillingCandidates(date, second.getFirst(), 1)).isEmpty();
    }

    @Test
    void shouldSelectOnlyPoliciesWithTrulyOverdueUnpaidCycles() {
        var due = TestFixtures.policyEntity(UUID.randomUUID(), UUID.randomUUID(), 10, PolicyStatus.PENDING_PAYMENT);
        var paid = TestFixtures.policyEntity(UUID.randomUUID(), UUID.randomUUID(), 10, PolicyStatus.ACTIVE);
        repository.saveAllAndFlush(List.of(due, paid));
        for (var p : List.of(due, paid)) {
            jdbc.update("insert into billing_cycles (id,policy_id,due_date,amount,currency,paid_at) values (?,?,date '2026-06-10',99.90,'BRL',?)",
                    UUID.randomUUID(), p.getId(), p == paid ? java.sql.Timestamp.from(java.time.Instant.now()) : null);
        }
        assertThat(adapter.findSuspensionCandidates(java.time.LocalDate.of(2026, 6, 10), null, 10)).isEmpty();
        assertThat(adapter.findSuspensionCandidates(java.time.LocalDate.of(2026, 6, 11), null, 10))
                .containsExactly(due.getId());
    }

    @Test
    @DisplayName("should update persisted policy status when saving same policy id")
    void shouldUpdatePersistedPolicyStatusWhenSavingSamePolicyId() {
        Policy policy = TestFixtures.activePolicy(UUID.randomUUID(), UUID.randomUUID(), 10);
        adapter.save(policy);

        policy.markAsPendingPayment();
        Policy updatedPolicy = adapter.save(policy);

        assertThat(updatedPolicy.status()).isEqualTo(PolicyStatus.PENDING_PAYMENT);
        assertThat(repository.findById(policy.id()))
                .isPresent()
                .get()
                .extracting(PolicyEntity::getStatus)
                .isEqualTo("PENDING_PAYMENT");
    }

    @Test
    @DisplayName("should persist suspension timestamp when policy is suspended")
    void shouldPersistSuspensionTimestampWhenPolicyIsSuspended() {
        Policy policy = TestFixtures.activePolicy(UUID.randomUUID(), UUID.randomUUID(), 10);
        policy.suspendDueToNonPayment(TestFixtures.SUSPENDED_AT);

        Policy savedPolicy = adapter.save(policy);

        assertThat(savedPolicy.status()).isEqualTo(PolicyStatus.SUSPENDED);
        assertThat(savedPolicy.suspendedAt()).isEqualTo(TestFixtures.SUSPENDED_AT);
        assertThat(repository.findById(policy.id()))
                .isPresent()
                .get()
                .satisfies(entity -> {
                    assertThat(entity.getStatus()).isEqualTo("SUSPENDED");
                    assertThat(entity.getSuspendedAt()).isEqualTo(TestFixtures.SUSPENDED_AT);
                });
    }

    @Test
    @DisplayName("should enforce Flyway due day check constraint")
    void shouldEnforceFlywayDueDayCheckConstraint() {
        PolicyEntity invalidEntity = new PolicyEntity(
                UUID.randomUUID(),
                UUID.randomUUID(),
                "Apple",
                "iPhone 15",
                "123456789012345",
                new BigDecimal("5999.90"),
                "NEW_DEVICE_REPLACEMENT",
                new BigDecimal("99.90"),
                29,
                "ACTIVE"
        );
        invalidEntity.setNextBillingDate(java.time.LocalDate.of(2026, 6, 28));

        assertThat(org.assertj.core.api.Assertions.catchThrowable(() -> repository.saveAndFlush(invalidEntity)))
                .isInstanceOf(DataIntegrityViolationException.class);
    }
}
