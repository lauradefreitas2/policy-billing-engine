package br.com.insurtech.policybilling.domain.model;

import br.com.insurtech.policybilling.domain.exception.DomainException;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Objects;
import java.util.UUID;

public record BillingCycle(UUID id, UUID policyId, LocalDate dueDate,
                           BigDecimal amount, String currency, Instant paidAt) {
    public BillingCycle {
        Objects.requireNonNull(id);
        Objects.requireNonNull(policyId);
        Objects.requireNonNull(dueDate);
        amount = Money.positive(amount, "amount");
        if (!"BRL".equals(currency)) {
            throw new DomainException("Only BRL billing is supported");
        }
    }

    public boolean isOverdue(LocalDate today) {
        return paidAt == null && dueDate.isBefore(today);
    }

    public BillingCycle settle(BigDecimal paidAmount, String paidCurrency, Instant now) {
        if (paidAt != null) {
            throw new DomainException("Billing cycle already paid by another transaction");
        }
        if (amount.compareTo(Money.positive(paidAmount, "amount")) != 0 || !currency.equals(paidCurrency)) {
            throw new DomainException("Payment amount or currency does not match billing cycle");
        }
        return new BillingCycle(id, policyId, dueDate, amount, currency, Objects.requireNonNull(now));
    }
}

