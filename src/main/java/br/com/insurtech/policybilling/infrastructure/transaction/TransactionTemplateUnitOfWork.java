package br.com.insurtech.policybilling.infrastructure.transaction;

import br.com.insurtech.policybilling.application.port.out.UnitOfWork;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

@Component
public class TransactionTemplateUnitOfWork implements UnitOfWork {
    private final TransactionTemplate transactions;

    public TransactionTemplateUnitOfWork(PlatformTransactionManager manager) {
        transactions = new TransactionTemplate(manager);
        transactions.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        transactions.setTimeout(30);
    }

    @Override
    public void run(Runnable work) {
        transactions.executeWithoutResult(status -> work.run());
    }
}

