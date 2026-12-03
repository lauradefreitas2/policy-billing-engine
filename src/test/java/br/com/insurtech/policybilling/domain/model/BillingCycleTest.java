package br.com.insurtech.policybilling.domain.model;

import br.com.insurtech.policybilling.domain.exception.DomainException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import java.math.BigDecimal;
import java.time.*;
import java.util.UUID;
import static org.assertj.core.api.Assertions.*;

class BillingCycleTest {
    BillingCycle cycle = new BillingCycle(UUID.randomUUID(), UUID.randomUUID(),
            LocalDate.of(2026, 12, 10), new BigDecimal("99.90"), "BRL", null);

    @Test void dueDayIsNotYetOverdueAndSettledCycleNeverBecomesOverdue() {
        assertThat(cycle.isOverdue(cycle.dueDate())).isFalse();
        assertThat(cycle.isOverdue(cycle.dueDate().plusDays(1))).isTrue();
        var paid = cycle.settle(new BigDecimal("99.9"), "BRL", Instant.EPOCH);
        assertThat(paid.isOverdue(cycle.dueDate().plusYears(1))).isFalse();
        assertThat(paid.paidAt()).isEqualTo(Instant.EPOCH);
        assertThat(cycle.paidAt()).isNull();
    }

    @Test void cannotSettleTwiceOrWithWrongCurrencyOrAmount() {
        assertThatThrownBy(() -> cycle.settle(cycle.amount(), "USD", Instant.EPOCH)).isInstanceOf(DomainException.class);
        assertThatThrownBy(() -> cycle.settle(BigDecimal.ONE, "BRL", Instant.EPOCH)).isInstanceOf(DomainException.class);
        var paid = cycle.settle(cycle.amount(), "BRL", Instant.EPOCH);
        assertThatThrownBy(() -> paid.settle(cycle.amount(), "BRL", Instant.EPOCH)).isInstanceOf(DomainException.class);
    }

    @ParameterizedTest @ValueSource(strings = {"0", "-1", "0.001", "99999999.999", "100000000", "1E+20"})
    void moneyNeverSilentlyRoundsOrOverflowsPersistence(String amount) {
        assertThatThrownBy(() -> Money.positive(new BigDecimal(amount), "amount")).isInstanceOf(DomainException.class);
    }

    @ParameterizedTest @ValueSource(strings = {"0.01", "99.9", "99.900", "99999999.99"})
    void moneyPreservesExactCents(String amount) {
        assertThat(Money.positive(new BigDecimal(amount), "amount")).isEqualByComparingTo(amount).hasScaleOf(2);
    }
}
