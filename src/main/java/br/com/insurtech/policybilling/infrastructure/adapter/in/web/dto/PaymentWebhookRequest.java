package br.com.insurtech.policybilling.infrastructure.adapter.in.web.dto;

import br.com.insurtech.policybilling.application.port.in.SuccessfulPaymentStatus;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.util.UUID;

public record PaymentWebhookRequest(
        @NotNull UUID policyId,
        @NotNull UUID billingCycleId,
        @NotBlank @Size(max = 128) @Schema(example = "provider-tx-0001") String transactionId,
        @NotNull @Positive @Digits(integer = 8, fraction = 2) @Schema(example = "99.90") BigDecimal amount,
        @NotNull @Pattern(regexp = "BRL") @Schema(example = "BRL") String currency,
        @NotNull SuccessfulPaymentStatus status
) {}
