package br.com.insurtech.policybilling.infrastructure.adapter.in.web.api;

import br.com.insurtech.policybilling.infrastructure.adapter.in.web.dto.PaymentWebhookRequest;
import br.com.insurtech.policybilling.infrastructure.adapter.in.web.dto.PaymentWebhookResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirements;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestBody;

@RequestMapping("/api/v1/webhooks/payments")
@Tag(name = "Webhooks de pagamento")
public interface PaymentWebhookApi {
    @PostMapping(consumes = "application/json", produces = "application/json")
    @SecurityRequirements
    @Operation(summary = "Liquidar um ciclo de cobranca",
            description = """
                    Assinatura HMAC-SHA256 obrigatoria sobre timestamp + "." + bytes exatos do JSON.
                    Janela de validade de 5 minutos. Reenvios usam o mesmo transactionId e nova assinatura.
                    Uma notificacao antiga nunca reativa uma apolice com outra mensalidade em aberto.
                    """,
            parameters = {
                    @Parameter(name = "X-Payment-Timestamp", in = ParameterIn.HEADER, required = true,
                            description = "Unix timestamp em segundos"),
                    @Parameter(name = "X-Payment-Signature", in = ParameterIn.HEADER, required = true,
                            description = "sha256=<HMAC hexadecimal>")
            })
    @ApiResponse(responseCode = "200", description = "Ciclo liquidado ou recibo ja processado; retorna o estado atual")
    @ApiResponse(responseCode = "400", description = "Payload invalido")
    @ApiResponse(responseCode = "401", description = "Assinatura ausente, invalida ou expirada")
    @ApiResponse(responseCode = "404", description = "Apolice inexistente")
    @ApiResponse(responseCode = "409", description = "Conflito concorrente; repetir com a mesma transacao")
    @ApiResponse(responseCode = "413", description = "Payload excede 64 KiB")
    @ApiResponse(responseCode = "422", description = "Valor, moeda, ciclo ou transacao inconsistentes; ou apolice cancelada")
    ResponseEntity<PaymentWebhookResponse> confirmPayment(@Valid @RequestBody PaymentWebhookRequest request);
}
