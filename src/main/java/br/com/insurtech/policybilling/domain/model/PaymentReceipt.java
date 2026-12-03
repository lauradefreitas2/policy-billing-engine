package br.com.insurtech.policybilling.domain.model;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record PaymentReceipt(String transactionId, UUID policyId, UUID billingCycleId,
                             BigDecimal amount, String currency, Instant receivedAt) {
    public boolean matches(UUID policy, UUID cycle, BigDecimal paidAmount, String paidCurrency) {
        return policyId.equals(policy) && billingCycleId.equals(cycle)
                && amount.compareTo(paidAmount) == 0 && currency.equals(paidCurrency);
    }
}

