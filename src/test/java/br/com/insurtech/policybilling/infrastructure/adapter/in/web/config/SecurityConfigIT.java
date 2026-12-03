package br.com.insurtech.policybilling.infrastructure.adapter.in.web.config;

import br.com.insurtech.policybilling.integration.BillingIntegrationSupport;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import java.nio.charset.StandardCharsets;
import static org.assertj.core.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class SecurityConfigIT extends BillingIntegrationSupport {
    @org.springframework.beans.factory.annotation.Autowired
    org.springframework.boot.info.BuildProperties buildProperties;
    @Test void keycloakRealmPermissionsAreMappedAndUnrelatedRolesAreNot() throws Exception {
        var jwt = org.springframework.security.oauth2.jwt.Jwt.withTokenValue("operator").header("alg", "RS256")
                .subject("test-operator").claim("realm_access", java.util.Map.of("roles", java.util.List.of("policies.write")))
                .build();
        org.mockito.Mockito.when(jwtDecoder.decode("operator")).thenReturn(jwt);
        mvc.perform(post("/api/v1/policies").header("Authorization", "Bearer operator")
                .contentType("application/json").content("{}")).andExpect(status().isBadRequest());
        mvc.perform(get("/actuator/info").header("Authorization", "Bearer operator"))
                .andExpect(status().isForbidden());
    }
    @Test void docsAndHealthArePublicButMetricsRequireOperationsPermission() throws Exception {
        mvc.perform(get("/v3/api-docs")).andExpect(status().isOk())
                .andExpect(jsonPath("$.components.securitySchemes.keycloakOAuth2.type").value("oauth2"))
                .andExpect(jsonPath("$.paths['/api/v1/webhooks/payments'].post.parameters[0].name").value("X-Payment-Timestamp"));
        mvc.perform(get("/actuator/health")).andExpect(status().isOk());
        mvc.perform(get("/actuator/info")).andExpect(status().isUnauthorized());
        mvc.perform(get("/actuator/info").with(jwt())).andExpect(status().isForbidden());
        mvc.perform(get("/actuator/info").with(jwt().authorities(new SimpleGrantedAuthority("SCOPE_operations.read"))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.build.version").value(buildProperties.getVersion()));
    }

    @Test void authenticationWithoutWritePermissionCannotIssuePolicy() throws Exception {
        mvc.perform(post("/api/v1/policies").contentType("application/json").content("{}"))
                .andExpect(status().isUnauthorized());
        mvc.perform(post("/api/v1/policies").with(jwt()).contentType("application/json").content("{}"))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/v1/policies").with(jwt().authorities(new SimpleGrantedAuthority("SCOPE_policies.read")))
                .contentType("application/json").content("{}")).andExpect(status().isForbidden());
        mvc.perform(post("/api/v1/policies").with(jwt().authorities(new SimpleGrantedAuthority("SCOPE_policies.write")))
                .contentType("application/json").content("{}")).andExpect(status().isBadRequest());
    }

    @Test void unsignedPaymentCannotBeAuthorizedByJwtInstead() throws Exception {
        var policy = issueAndBill();
        var payload = mapper.writeValueAsBytes(payment(policy.id(), cycle(policy.id()), "secure"));
        mvc.perform(post("/api/v1/webhooks/payments").contentType("application/json").content(payload))
                .andExpect(status().isUnauthorized());
        mvc.perform(post("/api/v1/webhooks/payments").with(jwt()).contentType("application/json").content(payload))
                .andExpect(status().isUnauthorized());
        assertThat(cycle(policy.id()).paidAt()).isNull();
    }

    @Test void tamperedBodyAndStaleOrFutureTimestampAreRejectedBeforePersistence() throws Exception {
        var p = issueAndBill();
        var body = mapper.writeValueAsBytes(payment(p.id(), cycle(p.id()), "secure"));
        String now = Long.toString(clock.instant().getEpochSecond());
        mvc.perform(post("/api/v1/webhooks/payments").contentType("application/json")
                .header("X-Payment-Timestamp", now).header("X-Payment-Signature", signature(body, now))
                .content(new String(body, StandardCharsets.UTF_8).replace("99.90", "99.91")))
                .andExpect(status().isUnauthorized());
        for (long offset : new long[] {-301, 301}) {
            String timestamp = Long.toString(clock.instant().getEpochSecond() + offset);
            mvc.perform(post("/api/v1/webhooks/payments").contentType("application/json")
                    .header("X-Payment-Timestamp", timestamp).header("X-Payment-Signature", signature(body, timestamp))
                    .content(body)).andExpect(status().isUnauthorized());
        }
        assertThat(cycle(p.id()).paidAt()).isNull();
        assertThat(jdbc.queryForObject("select count(*) from payment_receipts", Integer.class)).isZero();
    }

    @Test void oversizedBodyIsRejectedAndNumericStatusesAreNotEnumOrdinals() throws Exception {
        mvc.perform(post("/api/v1/webhooks/payments").contentType("application/json").content("x".repeat(65_537)))
                .andExpect(status().isPayloadTooLarge());
        mvc.perform(signed(java.util.Map.of("status", 0))).andExpect(status().isBadRequest());
    }

    @Test void validSignatureWorksWithoutJwtAndMalformedSignedJsonDoesNotReachUseCase() throws Exception {
        mvc.perform(signed(java.util.Map.of())).andExpect(status().isBadRequest());
        var p = issueAndBill();
        mvc.perform(signed(payment(p.id(), cycle(p.id()), "secure"))).andExpect(status().isOk());
        assertThat(cycle(p.id()).paidAt()).isEqualTo(clock.instant());
    }
}
