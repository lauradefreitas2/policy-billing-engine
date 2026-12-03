package br.com.insurtech.policybilling.application.port.out;

import br.com.insurtech.policybilling.domain.model.PaymentReceipt;
import java.util.Optional;

public interface PaymentReceiptRepositoryPort {
    Optional<PaymentReceipt> findByTransactionId(String transactionId);
    void save(PaymentReceipt receipt);
}

