package br.com.insurtech.policybilling.integration;

import br.com.insurtech.policybilling.TestFixtures;
import br.com.insurtech.policybilling.application.port.in.ConfirmPaymentCommand;
import br.com.insurtech.policybilling.application.port.in.SuccessfulPaymentStatus;
import br.com.insurtech.policybilling.domain.model.PolicyStatus;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import static org.assertj.core.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class PolicyBillingFlowIT extends BillingIntegrationSupport {
    @Test void createsThroughApiAndExposesPersistedPolicyAndCycles() throws Exception {
        mvc.perform(post("/api/v1/policies").with(jwt().authorities(new SimpleGrantedAuthority("SCOPE_policies.write")))
                .contentType("application/json").content(mapper.writeValueAsBytes(TestFixtures.validCreatePolicyRequest())))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.status").value("ACTIVE"));
        UUID id = jdbc.queryForObject("select id from policies", UUID.class);
        billing.execute(LocalDate.now(clock));
        mvc.perform(get("/api/v1/policies/" + id).with(jwt().authorities(new SimpleGrantedAuthority("SCOPE_policies.read"))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("PENDING_PAYMENT"));
        mvc.perform(get("/api/v1/policies/" + id + "/billing-cycles")
                .with(jwt().authorities(new SimpleGrantedAuthority("SCOPE_policies.read"))))
                .andExpect(status().isOk()).andExpect(jsonPath("$[0].amount").value(99.90));
        assertThat(policies.findById(id).orElseThrow().nextBillingDate()).isEqualTo(LocalDate.of(2026, 7, 10));
    }

    @Test void paidPolicyStaysActiveAcrossSameDayRerunsAndNextDaySuspension() throws Exception {
        var policy = issueAndBill();
        var payment = payment(policy.id(), cycle(policy.id()), "provider-june");
        mvc.perform(signed(payment)).andExpect(status().isOk()).andExpect(jsonPath("$.policyStatus").value("ACTIVE"));
        for (int i = 0; i < 3; i++) billing.execute(LocalDate.now(clock));
        clock.setDate(LocalDate.of(2026, 6, 11));
        suspend.execute(LocalDate.now(clock));
        mvc.perform(signed(payment)).andExpect(status().isOk());
        assertThat(policies.findById(policy.id()).orElseThrow().status()).isEqualTo(PolicyStatus.ACTIVE);
        assertThat(cycles.findByPolicy(policy.id(), null, 100)).hasSize(1).allMatch(c -> c.paidAt() != null);
        assertThat(jdbc.queryForObject("select count(*) from payment_receipts", Integer.class)).isEqualTo(1);
    }

    @Test void replayFromPreviousMonthCannotReactivatePolicyButCurrentPaymentCan() throws Exception {
        var policy = issueAndBill();
        var june = payment(policy.id(), cycle(policy.id()), "provider-june");
        confirm.execute(june);
        clock.setDate(LocalDate.of(2026, 7, 10));
        billing.execute(LocalDate.now(clock));
        clock.setDate(LocalDate.of(2026, 7, 11));
        suspend.execute(LocalDate.now(clock));
        mvc.perform(signed(june)).andExpect(status().isOk()).andExpect(jsonPath("$.policyStatus").value("SUSPENDED"));
        var july = payment(policy.id(), cycle(policy.id()), "provider-july");
        mvc.perform(signed(july)).andExpect(status().isOk()).andExpect(jsonPath("$.policyStatus").value("ACTIVE"));
        var result = policies.findById(policy.id()).orElseThrow();
        assertThat(result.suspendedAt()).isNull();
        assertThat(cycles.findByPolicy(policy.id(), null, 100)).hasSize(2).allMatch(c -> c.paidAt() != null);
    }

    @Test void partialSettlementLeavesOldDebtSuspendedUntilAllOverdueCyclesArePaid() {
        var policy = issueAndBill();
        var juneCycle = cycle(policy.id());
        clock.setDate(LocalDate.of(2026, 7, 11));
        billing.execute(LocalDate.now(clock));
        suspend.execute(LocalDate.now(clock));
        confirm.execute(payment(policy.id(), cycle(policy.id()), "newer-first"));
        assertThat(policies.findById(policy.id()).orElseThrow().status()).isEqualTo(PolicyStatus.SUSPENDED);
        confirm.execute(payment(policy.id(), juneCycle, "older-last"));
        assertThat(policies.findById(policy.id()).orElseThrow().status()).isEqualTo(PolicyStatus.ACTIVE);
    }

    @Test void rejectsIncorrectAmountsPrecisionCurrencyAndTransactionConflictsWithoutMutation() throws Exception {
        var policy = issueAndBill();
        var cycle = cycle(policy.id());
        for (var amount : List.of(new BigDecimal("0.01"), new BigDecimal("100.00"))) {
            mvc.perform(signed(new ConfirmPaymentCommand(policy.id(), cycle.id(), "bad", amount, "BRL", SuccessfulPaymentStatus.PAID)))
                    .andExpect(status().isUnprocessableEntity());
        }
        mvc.perform(signed(new ConfirmPaymentCommand(policy.id(), cycle.id(), "bad", new BigDecimal("99.901"), "BRL", SuccessfulPaymentStatus.PAID)))
                .andExpect(status().isBadRequest());
        mvc.perform(signed(new ConfirmPaymentCommand(policy.id(), cycle.id(), "bad", cycle.amount(), "USD", SuccessfulPaymentStatus.PAID)))
                .andExpect(status().isBadRequest());
        assertThat(this.cycle(policy.id()).paidAt()).isNull();
        assertThat(jdbc.queryForObject("select count(*) from payment_receipts", Integer.class)).isZero();
        confirm.execute(payment(policy.id(), cycle, "unique-tx"));
        var another = issueAndBill();
        mvc.perform(signed(payment(another.id(), cycle(another.id()), "unique-tx"))).andExpect(status().isUnprocessableEntity());
        assertThat(cycle(another.id()).paidAt()).isNull();
        mvc.perform(signed(payment(policy.id(), cycle, "second-tx-same-cycle"))).andExpect(status().isUnprocessableEntity());
        assertThat(jdbc.queryForObject("select count(*) from payment_receipts", Integer.class)).isEqualTo(1);
    }

    @Test void boundedKeysetPagesDoNotSkipPoliciesAsCandidatesChange() {
        var ids = new ArrayList<UUID>();
        for (int i = 0; i < 7; i++) ids.add(create.execute(TestFixtures.validCreatePolicyCommand()).id());
        billing.execute(LocalDate.now(clock));
        billing.execute(LocalDate.now(clock));
        clock.setDate(LocalDate.of(2026, 6, 11));
        suspend.execute(LocalDate.now(clock));
        clock.setDate(LocalDate.of(2026, 6, 20));
        cancel.execute(LocalDate.now(clock));
        assertThat(jdbc.queryForObject("select count(*) from outbox_events", Integer.class)).isZero();
        clock.setDate(LocalDate.of(2026, 6, 21));
        cancel.execute(LocalDate.now(clock));
        cancel.execute(LocalDate.now(clock));
        assertThat(jdbc.queryForObject("select count(*) from billing_cycles", Integer.class)).isEqualTo(7);
        assertThat(jdbc.queryForObject("select count(*) from outbox_events", Integer.class)).isEqualTo(7);
        assertThat(ids).allMatch(id -> policies.findById(id).orElseThrow().status() == PolicyStatus.CANCELED);
    }

    @Test void cycleCursorPagesWithoutRepeatingLastItem() throws Exception {
        var p = issueAndBill();
        clock.setDate(LocalDate.of(2026, 9, 10));
        billing.execute(LocalDate.now(clock));
        var first = cycles.findByPolicy(p.id(), null, 2);
        var second = cycles.findByPolicy(p.id(), first.getLast().dueDate(), 2);
        assertThat(first).extracting(c -> c.dueDate().getMonthValue()).containsExactly(9, 8);
        assertThat(second).extracting(c -> c.dueDate().getMonthValue()).containsExactly(7, 6);
        mvc.perform(get("/api/v1/policies/" + p.id() + "/billing-cycles?limit=101")
                .with(jwt().authorities(new SimpleGrantedAuthority("SCOPE_policies.read"))))
                .andExpect(status().isUnprocessableEntity());
    }
}
