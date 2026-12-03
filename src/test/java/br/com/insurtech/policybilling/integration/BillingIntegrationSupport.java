package br.com.insurtech.policybilling.integration;

import br.com.insurtech.policybilling.TestFixtures;
import br.com.insurtech.policybilling.application.port.in.*;
import br.com.insurtech.policybilling.application.port.out.*;
import br.com.insurtech.policybilling.domain.model.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.context.annotation.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.HexFormat;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

@SpringBootTest
@AutoConfigureMockMvc
@Import(BillingIntegrationSupport.TimeConfiguration.class)
public abstract class BillingIntegrationSupport extends PostgresRabbitSupport {
    public static final String SECRET = "test-only-webhook-secret-at-least-32-characters";
    @Autowired protected JdbcTemplate jdbc;
    @Autowired protected MockMvc mvc;
    @Autowired protected ObjectMapper mapper;
    @Autowired protected MutableClock clock;
    @Autowired protected CreatePolicyUseCase create;
    @Autowired protected ConfirmPaymentUseCase confirm;
    @Autowired protected ProcessDailyBillingUseCase billing;
    @Autowired protected SuspendOverduePoliciesUseCase suspend;
    @Autowired protected CancelOverduePoliciesUseCase cancel;
    @Autowired protected PolicyRepositoryPort policies;
    @Autowired protected BillingCycleRepositoryPort cycles;
    @MockitoBean protected JwtDecoder jwtDecoder;

    @BeforeEach void resetDatabase() {
        jdbc.execute("TRUNCATE payment_receipts, billing_cycles, outbox_events, policies");
        clock.setDate(LocalDate.of(2026, 6, 10));
    }

    protected Policy issueAndBill() {
        Policy policy = create.execute(TestFixtures.validCreatePolicyCommand());
        billing.execute(LocalDate.now(clock));
        return policies.findById(policy.id()).orElseThrow();
    }

    protected BillingCycle cycle(UUID policyId) {
        return cycles.findByPolicy(policyId, null, 1).getFirst();
    }

    protected ConfirmPaymentCommand payment(UUID policyId, BillingCycle cycle, String transaction) {
        return new ConfirmPaymentCommand(policyId, cycle.id(), transaction,
                cycle.amount(), cycle.currency(), SuccessfulPaymentStatus.SUCCEEDED);
    }

    protected MockHttpServletRequestBuilder signed(Object body) throws Exception {
        byte[] payload = mapper.writeValueAsBytes(body);
        String timestamp = Long.toString(clock.instant().getEpochSecond());
        return post("/api/v1/webhooks/payments").contentType("application/json").content(payload)
                .header("X-Payment-Timestamp", timestamp)
                .header("X-Payment-Signature", signature(payload, timestamp));
    }

    public static String signature(byte[] payload, String timestamp) throws Exception {
        Mac hmac = Mac.getInstance("HmacSHA256");
        hmac.init(new SecretKeySpec(SECRET.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        hmac.update((timestamp + ".").getBytes(StandardCharsets.UTF_8));
        return "sha256=" + HexFormat.of().formatHex(hmac.doFinal(payload));
    }

    @TestConfiguration
    static class TimeConfiguration {
        @Bean @Primary MutableClock testClock() { return new MutableClock(); }
    }

    public static class MutableClock extends Clock {
        private final AtomicReference<Instant> time = new AtomicReference<>(Instant.parse("2026-06-10T15:00:00Z"));
        public void setDate(LocalDate date) { time.set(date.atTime(12, 0).atZone(getZone()).toInstant()); }
        public void advanceSeconds(long seconds) { time.updateAndGet(t -> t.plusSeconds(seconds)); }
        @Override public ZoneId getZone() { return ZoneId.of("America/Recife"); }
        @Override public Clock withZone(ZoneId zone) { return Clock.fixed(instant(), zone); }
        @Override public Instant instant() { return time.get(); }
    }
}
