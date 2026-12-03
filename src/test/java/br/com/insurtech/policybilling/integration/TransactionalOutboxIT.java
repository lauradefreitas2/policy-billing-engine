package br.com.insurtech.policybilling.integration;

import br.com.insurtech.policybilling.application.port.out.PolicyCanceledEvent;
import br.com.insurtech.policybilling.infrastructure.adapter.out.messaging.OutboxEventPublisher;
import br.com.insurtech.policybilling.infrastructure.adapter.out.persistence.OutboxClaimStore;
import br.com.insurtech.policybilling.infrastructure.config.RabbitMQConfig;
import br.com.insurtech.policybilling.domain.model.PolicyStatus;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.amqp.core.AmqpAdmin;
import org.springframework.amqp.core.Binding;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import java.time.LocalDate;
import static org.assertj.core.api.Assertions.*;

class TransactionalOutboxIT extends BillingIntegrationSupport {
    @Autowired OutboxEventPublisher publisher;
    @Autowired OutboxClaimStore claims;
    @Autowired RabbitTemplate rabbit;
    @Autowired AmqpAdmin admin;
    @Autowired Binding policyCanceledBinding;
    @org.springframework.test.context.bean.override.mockito.MockitoSpyBean
    br.com.insurtech.policybilling.infrastructure.adapter.out.messaging.RabbitMQPolicyEventPublisherAdapter broker;

    @Test void cancellationRollsBackWhenOutboxInsertFailsButOtherPoliciesContinue() {
        var p = issueAndBill();
        var other = issueAndBill();
        clock.setDate(LocalDate.of(2026, 6, 11));
        suspend.execute(LocalDate.now(clock));
        clock.setDate(LocalDate.of(2026, 6, 21));
        jdbc.execute("ALTER TABLE outbox_events ADD CONSTRAINT test_reject CHECK (aggregate_id <> '" + p.id() + "')");
        try {
            assertThatThrownBy(() -> cancel.execute(LocalDate.now(clock))).isInstanceOf(RuntimeException.class);
            assertThat(policies.findById(p.id()).orElseThrow().status()).isEqualTo(PolicyStatus.SUSPENDED);
            assertThat(policies.findById(other.id()).orElseThrow().status()).isEqualTo(PolicyStatus.CANCELED);
            assertThat(jdbc.queryForObject("select count(*) from outbox_events", Integer.class)).isEqualTo(1);
        } finally {
            jdbc.execute("ALTER TABLE outbox_events DROP CONSTRAINT test_reject");
        }
    }

    @Test void publishesRealConfirmedPersistentMessageWithSameEventId() throws Exception {
        canceledEvent();
        org.mockito.Mockito.doAnswer(invocation -> {
            assertThat(org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive())
                    .as("No database transaction may span the broker round trip").isFalse();
            return invocation.callRealMethod();
        }).when(broker).publishPolicyCanceledEvent(org.mockito.ArgumentMatchers.any());
        admin.purgeQueue(RabbitMQConfig.POLICY_CANCELED_QUEUE);
        assertThat(publisher.publishPendingEvents()).isEqualTo(1);
        var message = rabbit.receive(RabbitMQConfig.POLICY_CANCELED_QUEUE, 5000);
        assertThat(message).isNotNull();
        var event = mapper.readValue(message.getBody(), PolicyCanceledEvent.class);
        assertThat(message.getMessageProperties().getMessageId()).isEqualTo(event.eventId().toString());
        assertThat(message.getMessageProperties().getReceivedDeliveryMode().name()).isEqualTo("PERSISTENT");
        assertThat(jdbc.queryForObject("select status from outbox_events", String.class)).isEqualTo("PUBLISHED");
        assertThat(publisher.publishPendingEvents()).isZero();
    }

    @Test void unroutableMessageRetriesWithBackoffThenDeadLettersWithoutMarkingPublished() {
        canceledEvent();
        // Connect and declare the configured topology before deliberately removing its binding.
        admin.initialize();
        admin.removeBinding(policyCanceledBinding);
        try {
            for (int attempt = 1; attempt <= 5; attempt++) {
                assertThat(publisher.publishPendingEvents()).isEqualTo(1);
                assertThat(jdbc.queryForObject("select attempts from outbox_events", Integer.class)).isEqualTo(attempt);
                assertThat(jdbc.queryForObject("select status from outbox_events", String.class))
                        .isEqualTo(attempt == 5 ? "DEAD" : "RETRY");
                assertThat(publisher.publishPendingEvents()).isZero();
                clock.advanceSeconds(10L << (attempt - 1));
            }
            assertThat(jdbc.queryForObject("select published_at from outbox_events", java.sql.Timestamp.class)).isNull();
        } finally {
            admin.declareBinding(policyCanceledBinding);
        }
    }

    @Test void expiredLeaseIsRecoveredAndStaleWorkerCannotOverwriteNewOwner() {
        canceledEvent();
        var first = claims.claimNext().orElseThrow();
        assertThat(claims.claimNext()).isEmpty();
        clock.advanceSeconds(31);
        var second = claims.claimNext().orElseThrow();
        assertThat(second.id()).isEqualTo(first.id());
        assertThat(second.token()).isNotEqualTo(first.token());
        assertThat(claims.complete(first, null)).isEqualTo("stale");
        assertThat(jdbc.queryForObject("select status from outbox_events", String.class)).isEqualTo("PUBLISHING");
        assertThat(claims.complete(second, null)).isEqualTo("published");
    }

    private void canceledEvent() {
        issueAndBill();
        clock.setDate(LocalDate.of(2026, 6, 11));
        suspend.execute(LocalDate.now(clock));
        clock.setDate(LocalDate.of(2026, 6, 21));
        cancel.execute(LocalDate.now(clock));
    }
}
