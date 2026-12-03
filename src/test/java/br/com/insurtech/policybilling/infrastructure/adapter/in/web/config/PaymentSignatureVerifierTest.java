package br.com.insurtech.policybilling.infrastructure.adapter.in.web.config;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.api.Test;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.nio.charset.StandardCharsets;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.util.HexFormat;
import static org.assertj.core.api.Assertions.assertThat;

class PaymentSignatureVerifierTest {
    static final String SECRET = "test-secret-longer-than-32-characters";
    static final Instant NOW = Instant.parse("2026-12-02T12:00:00Z");
    byte[] body = "{}".getBytes(StandardCharsets.UTF_8);
    PaymentSignatureVerifier verifier = new PaymentSignatureVerifier(SECRET, Clock.fixed(NOW, ZoneOffset.UTC));

    @ParameterizedTest @CsvSource({"-301,false", "-300,true", "0,true", "300,true", "301,false"})
    void enforcesReplayWindowInBothDirections(long offset, boolean valid) throws Exception {
        String timestamp = Long.toString(NOW.getEpochSecond() + offset);
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(SECRET.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        mac.update((timestamp + ".").getBytes(StandardCharsets.UTF_8));
        assertThat(verifier.isValid(timestamp, "sha256=" + HexFormat.of().formatHex(mac.doFinal(body)), body))
                .isEqualTo(valid);
    }

    @ParameterizedTest @NullSource @ValueSource(strings = {"", "-1", "abc", "9999999999999999999999"})
    void malformedTimestampIsAnAuthenticationFailure(String timestamp) {
        assertThat(verifier.isValid(timestamp, "sha256=" + "0".repeat(64), body)).isFalse();
    }

    @Test void malformedSignatureDoesNotThrowOrAuthorize() {
        assertThat(verifier.isValid(Long.toString(NOW.getEpochSecond()), null, body)).isFalse();
        assertThat(verifier.isValid(Long.toString(NOW.getEpochSecond()), "sha256=xyz", body)).isFalse();
    }
}
