package br.com.insurtech.policybilling.infrastructure.adapter.out.messaging;

import br.com.insurtech.policybilling.application.port.out.PolicyCanceledEvent;
import br.com.insurtech.policybilling.application.port.out.PolicyEventPublisherPort;
import br.com.insurtech.policybilling.infrastructure.adapter.out.persistence.OutboxClaimStore;
import br.com.insurtech.policybilling.infrastructure.adapter.out.persistence.PolicyEventOutboxPersistenceAdapter;
import br.com.insurtech.policybilling.infrastructure.config.OutboxProperties;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Component
public class OutboxEventPublisher {
    private static final Logger log = LoggerFactory.getLogger(OutboxEventPublisher.class);
    private final OutboxClaimStore claims;
    private final PolicyEventPublisherPort publisher;
    private final ObjectMapper mapper;
    private final MeterRegistry metrics;
    private final OutboxProperties properties;

    public OutboxEventPublisher(OutboxClaimStore claims, PolicyEventPublisherPort publisher,
            ObjectMapper mapper, MeterRegistry metrics, OutboxProperties properties) {
        this.claims = claims;
        this.publisher = publisher;
        this.mapper = mapper;
        this.metrics = metrics;
        this.properties = properties;
    }

    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public int publishPendingEvents() {
        int processed = 0;
        while (processed < properties.getBatchSize()) {
            var claim = claims.claimNext();
            if (claim.isEmpty()) break;
            publish(claim.get());
            processed++;
        }
        return processed;
    }

    private void publish(OutboxClaimStore.Claim claim) {
        String failure = null;
        try {
            if (!PolicyEventOutboxPersistenceAdapter.POLICY_CANCELED_EVENT_TYPE.equals(claim.eventType())) {
                throw new IllegalArgumentException("Unsupported event type: " + claim.eventType());
            }
            publisher.publishPolicyCanceledEvent(mapper.readValue(claim.payload(), PolicyCanceledEvent.class));
        } catch (RuntimeException | JsonProcessingException ex) {
            failure = ex.getMessage() == null ? ex.getClass().getSimpleName() : ex.getMessage();
            log.warn("Publication failed for event {}", claim.id(), ex);
        }
        // A failed completion must leave the lease reclaimable, never pretend the broker call was undone.
        String result = claims.complete(claim, failure);
        metrics.counter("outbox.events", "result", result).increment();
    }
}
