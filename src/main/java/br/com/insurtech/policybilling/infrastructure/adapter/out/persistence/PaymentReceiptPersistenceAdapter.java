package br.com.insurtech.policybilling.infrastructure.adapter.out.persistence;

import br.com.insurtech.policybilling.application.port.out.PaymentReceiptRepositoryPort;
import br.com.insurtech.policybilling.domain.model.PaymentReceipt;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import java.sql.Timestamp;
import java.util.Optional;
import java.util.UUID;

@Component
public class PaymentReceiptPersistenceAdapter implements PaymentReceiptRepositoryPort {
    private final JdbcTemplate jdbc;

    public PaymentReceiptPersistenceAdapter(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    @Override
    public Optional<PaymentReceipt> findByTransactionId(String transactionId) {
        return jdbc.query("SELECT * FROM payment_receipts WHERE transaction_id = ?", (rs, row) ->
                new PaymentReceipt(rs.getString("transaction_id"), rs.getObject("policy_id", UUID.class),
                        rs.getObject("billing_cycle_id", UUID.class), rs.getBigDecimal("amount"),
                        rs.getString("currency"), rs.getTimestamp("received_at").toInstant()),
                transactionId).stream().findFirst();
    }

    @Override
    public void save(PaymentReceipt receipt) {
        jdbc.update("""
                INSERT INTO payment_receipts
                (transaction_id, policy_id, billing_cycle_id, amount, currency, received_at)
                VALUES (?, ?, ?, ?, ?, ?)
                """, receipt.transactionId(), receipt.policyId(), receipt.billingCycleId(),
                receipt.amount(), receipt.currency(), Timestamp.from(receipt.receivedAt()));
    }
}
