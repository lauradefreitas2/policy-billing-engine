package br.com.insurtech.policybilling.infrastructure.adapter.in.web.config;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Instant;
import java.util.HexFormat;

public final class PaymentSignatureVerifier {
    private final byte[] secret;
    private final Clock clock;

    public PaymentSignatureVerifier(String secret, Clock clock) {
        this.secret = secret.getBytes(StandardCharsets.UTF_8);
        this.clock = clock;
    }

    public boolean isValid(String timestamp, String signature, byte[] body) {
        if (timestamp == null || signature == null || !timestamp.matches("[0-9]{1,12}")
                || !signature.matches("sha256=[a-fA-F0-9]{64}")) return false;
        try {
            Instant sentAt = Instant.ofEpochSecond(Long.parseLong(timestamp));
            Instant now = clock.instant();
            if (sentAt.isBefore(now.minusSeconds(300)) || sentAt.isAfter(now.plusSeconds(300))) return false;
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret, "HmacSHA256"));
            mac.update((timestamp + ".").getBytes(StandardCharsets.UTF_8));
            byte[] expected = mac.doFinal(body);
            return MessageDigest.isEqual(expected, HexFormat.of().parseHex(signature.substring(7)));
        } catch (IllegalArgumentException | java.time.DateTimeException ex) {
            return false;
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException("HMAC-SHA256 unavailable", ex);
        }
    }
}
