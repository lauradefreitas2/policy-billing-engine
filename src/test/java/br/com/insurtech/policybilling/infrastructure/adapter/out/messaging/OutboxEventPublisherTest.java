package br.com.insurtech.policybilling.infrastructure.adapter.out.messaging;

import br.com.insurtech.policybilling.application.port.out.PolicyCanceledEvent;
import br.com.insurtech.policybilling.application.port.out.PolicyEventPublisherPort;
import br.com.insurtech.policybilling.infrastructure.adapter.out.persistence.OutboxClaimStore;
import br.com.insurtech.policybilling.infrastructure.config.OutboxProperties;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import java.time.Instant;
import java.util.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

class OutboxEventPublisherTest {
    OutboxClaimStore claims = mock(OutboxClaimStore.class);
    PolicyEventPublisherPort broker = mock(PolicyEventPublisherPort.class);
    ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();
    OutboxProperties properties = new OutboxProperties();
    SimpleMeterRegistry metrics = new SimpleMeterRegistry();
    OutboxEventPublisher publisher = new OutboxEventPublisher(claims, broker, mapper, metrics, properties);

    @Test void completesOnlyAfterBrokerConfirms() throws Exception {
        var event = new PolicyCanceledEvent(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), Instant.now());
        var claim = claim("PolicyCanceledEvent", mapper.writeValueAsString(event));
        when(claims.claimNext()).thenReturn(Optional.of(claim), Optional.empty());
        when(claims.complete(claim, null)).thenReturn("published");
        assertThat(publisher.publishPendingEvents()).isEqualTo(1);
        var order = inOrder(claims, broker);
        order.verify(claims).claimNext();
        order.verify(broker).publishPolicyCanceledEvent(event);
        order.verify(claims).complete(claim, null);
        assertThat(metrics.counter("outbox.events", "result", "published").count()).isEqualTo(1);
    }

    @Test void malformedPayloadIsRetriedWithoutCallingBroker() {
        var claim = claim("PolicyCanceledEvent", "{broken");
        when(claims.claimNext()).thenReturn(Optional.of(claim), Optional.empty());
        when(claims.complete(eq(claim), anyString())).thenReturn("retry");
        publisher.publishPendingEvents();
        verifyNoInteractions(broker);
        verify(claims).complete(eq(claim), anyString());
    }

    @Test void persistenceFailureAfterConfirmLeavesLeaseForRecovery() throws Exception {
        var claim = claim("PolicyCanceledEvent", mapper.writeValueAsString(
                new PolicyCanceledEvent(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), Instant.now())));
        when(claims.claimNext()).thenReturn(Optional.of(claim));
        when(claims.complete(claim, null)).thenThrow(new IllegalStateException("database unavailable"));
        assertThatThrownBy(publisher::publishPendingEvents).hasMessage("database unavailable");
        verify(claims, times(1)).complete(any(), any());
        verify(broker).publishPolicyCanceledEvent(any());
    }

    @Test void batchSizeBoundsBrokerCalls() throws Exception {
        properties.setBatchSize(2);
        var claim = claim("PolicyCanceledEvent", mapper.writeValueAsString(
                new PolicyCanceledEvent(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), Instant.now())));
        when(claims.claimNext()).thenReturn(Optional.of(claim));
        when(claims.complete(claim, null)).thenReturn("published");
        assertThat(publisher.publishPendingEvents()).isEqualTo(2);
        verify(broker, times(2)).publishPolicyCanceledEvent(any());
    }

    private OutboxClaimStore.Claim claim(String type, String payload) {
        return new OutboxClaimStore.Claim(UUID.randomUUID(), UUID.randomUUID(), type, payload);
    }
}
