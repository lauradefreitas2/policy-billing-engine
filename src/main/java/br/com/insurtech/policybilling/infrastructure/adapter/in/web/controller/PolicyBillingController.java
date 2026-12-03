package br.com.insurtech.policybilling.infrastructure.adapter.in.web.controller;

import br.com.insurtech.policybilling.application.port.in.GetPolicyBillingUseCase;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.Instant;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/policies")
@Tag(name = "Ciclos de cobranca")
public class PolicyBillingController {
    private final GetPolicyBillingUseCase useCase;

    public PolicyBillingController(GetPolicyBillingUseCase useCase) { this.useCase = useCase; }

    @GetMapping("/{id}")
    @Operation(summary = "Consultar estado e proximo vencimento da apolice")
    public PolicyDetails find(@PathVariable UUID id) {
        var policy = useCase.findPolicy(id);
        return new PolicyDetails(id, policy.status().name(), policy.suspendedAt(), policy.nextBillingDate());
    }

    @GetMapping("/{id}/billing-cycles")
    @Operation(summary = "Consultar ciclos por vencimento decrescente",
            description = "Paginacao por cursor: envie before igual ao dueDate do ultimo item da pagina anterior.")
    public List<BillingCycleDetails> cycles(@PathVariable UUID id,
            @RequestParam(required = false) LocalDate before, @RequestParam(defaultValue = "50") int limit) {
        return useCase.findCycles(id, before, limit).stream()
                .map(c -> new BillingCycleDetails(c.id(), c.policyId(), c.dueDate(), c.amount(), c.currency(), c.paidAt()))
                .toList();
    }

    public record PolicyDetails(UUID policyId, String status, LocalDateTime suspendedAt, LocalDate nextBillingDate) {}

    public record BillingCycleDetails(UUID id, UUID policyId, LocalDate dueDate,
            BigDecimal amount, String currency, Instant paidAt) {}
}
