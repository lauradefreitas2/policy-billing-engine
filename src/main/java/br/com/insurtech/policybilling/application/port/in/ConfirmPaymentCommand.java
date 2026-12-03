package br.com.insurtech.policybilling.application.port.in;

import java.math.BigDecimal;
import java.util.UUID;

public record ConfirmPaymentCommand(UUID policyId, UUID billingCycleId, String transactionId,
                                    BigDecimal amount, String currency, SuccessfulPaymentStatus status) {}
