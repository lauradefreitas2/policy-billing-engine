package br.com.insurtech.policybilling.integration;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import java.time.LocalDate;
import java.util.UUID;
import static org.assertj.core.api.Assertions.*;

class LegacyMigrationIT extends PostgresRabbitSupport {
    @Test void upgradesVersionThreeWithoutInventingPaidHistoryOrDeletingOutbox() {
        String schema = "legacy_upgrade";
        String url = POSTGRES.getJdbcUrl() + "&currentSchema=" + schema;
        var source = new DriverManagerDataSource(url, POSTGRES.getUsername(), POSTGRES.getPassword());
        var jdbc = new JdbcTemplate(source);
        Flyway.configure().dataSource(source).schemas(schema).target("3").load().migrate();
        UUID active = UUID.randomUUID();
        UUID pending = UUID.randomUUID();
        UUID suspended = UUID.randomUUID();
        for (var entry : java.util.Map.of(active, "ACTIVE", pending, "PENDING_PAYMENT", suspended, "SUSPENDED").entrySet()) {
            jdbc.update("""
                    insert into policies (id, customer_id, device_brand, device_model, device_imei,
                        device_invoice_value, coverage, monthly_premium, due_day, status, suspended_at)
                    values (?, ?, 'Apple', 'iPhone', '123456789012345', 1000, 'NEW_DEVICE_REPLACEMENT',
                        99.90, 10, ?, case when ? = 'SUSPENDED' then timestamp '2026-05-11 13:00:00' else null end)
                    """, entry.getKey(), UUID.randomUUID(), entry.getValue(), entry.getValue());
        }
        jdbc.update("""
                insert into outbox_events (id, aggregate_id, event_type, payload, status,
                    occurred_at, created_at, next_attempt_at)
                values (?, ?, 'PolicyCanceledEvent', '{}', 'PENDING', now(), now(), now())
                """, UUID.randomUUID(), UUID.randomUUID());
        Flyway.configure().dataSource(source).schemas(schema).load().migrate();
        assertThat(jdbc.queryForObject("select count(*) from policies", Integer.class)).isEqualTo(3);
        assertThat(jdbc.queryForObject("select count(*) from billing_cycles where policy_id = ?", Integer.class, active)).isZero();
        assertThat(jdbc.queryForObject("select count(*) from billing_cycles where paid_at is null", Integer.class)).isEqualTo(2);
        assertThat(jdbc.queryForObject("select due_date from billing_cycles where policy_id = ?", LocalDate.class, suspended))
                .isEqualTo(LocalDate.of(2026, 5, 10));
        assertThat(jdbc.queryForObject("select count(*) from payment_receipts", Integer.class)).isZero();
        assertThat(jdbc.queryForObject("select status from outbox_events", String.class)).isEqualTo("PENDING");
        assertThat(jdbc.queryForObject("select count(*) from policies where next_billing_date is null", Integer.class)).isZero();
    }
}
