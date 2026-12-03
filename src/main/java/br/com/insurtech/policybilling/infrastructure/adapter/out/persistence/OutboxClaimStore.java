package br.com.insurtech.policybilling.infrastructure.adapter.out.persistence;

import br.com.insurtech.policybilling.infrastructure.config.OutboxProperties;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Duration;
import java.util.Optional;
import java.util.UUID;

@Component
public class OutboxClaimStore {
    private final SpringDataOutboxEventRepository repository;
    private final Clock clock;
    private final OutboxProperties properties;

    public OutboxClaimStore(SpringDataOutboxEventRepository repository, Clock clock, OutboxProperties properties) {
        this.repository = repository;
        this.clock = clock;
        this.properties = properties;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW, timeout = 10)
    public Optional<Claim> claimNext() {
        return repository.claimNext(clock.instant()).map(event -> new Claim(
                event.getId(), event.claim(clock.instant(), Duration.ofSeconds(30)),
                event.getEventType(), event.getPayload()));
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW, timeout = 10)
    public String complete(Claim claim, String failure) {
        var event = repository.findLockedById(claim.id()).orElseThrow();
        if (!event.isOwnedBy(claim.token())) return "stale";
        if (failure == null) {
            event.markPublished(clock.instant());
            return "published";
        }
        event.markFailed(clock.instant(), properties.getMaxAttempts(), properties.getRetryDelay(), failure);
        return event.getStatus().toLowerCase(java.util.Locale.ROOT);
    }

    public record Claim(UUID id, UUID token, String eventType, String payload) {}
}
