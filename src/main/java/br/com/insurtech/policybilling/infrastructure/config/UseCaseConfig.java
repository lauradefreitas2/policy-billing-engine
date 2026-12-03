package br.com.insurtech.policybilling.infrastructure.config;

import br.com.insurtech.policybilling.application.port.in.CancelOverduePoliciesUseCase;
import br.com.insurtech.policybilling.application.port.in.ConfirmPaymentUseCase;
import br.com.insurtech.policybilling.application.port.in.CreatePolicyUseCase;
import br.com.insurtech.policybilling.application.port.in.GetPolicyBillingUseCase;
import br.com.insurtech.policybilling.application.port.in.ProcessDailyBillingUseCase;
import br.com.insurtech.policybilling.application.port.in.SuspendOverduePoliciesUseCase;
import br.com.insurtech.policybilling.application.port.out.BillingCycleRepositoryPort;
import br.com.insurtech.policybilling.application.port.out.PaymentReceiptRepositoryPort;
import br.com.insurtech.policybilling.application.port.out.PolicyEventOutboxPort;
import br.com.insurtech.policybilling.application.port.out.PolicyRepositoryPort;
import br.com.insurtech.policybilling.application.port.out.UnitOfWork;
import br.com.insurtech.policybilling.application.usecase.CancelOverduePoliciesUseCaseImpl;
import br.com.insurtech.policybilling.application.usecase.ConfirmPaymentUseCaseImpl;
import br.com.insurtech.policybilling.application.usecase.CreatePolicyUseCaseImpl;
import br.com.insurtech.policybilling.application.usecase.GetPolicyBillingUseCaseImpl;
import br.com.insurtech.policybilling.application.usecase.PolicyBatchProcessor;
import br.com.insurtech.policybilling.application.usecase.ProcessDailyBillingUseCaseImpl;
import br.com.insurtech.policybilling.application.usecase.SuspendOverduePoliciesUseCaseImpl;
import br.com.insurtech.policybilling.infrastructure.observability.ObservedCreatePolicyUseCase;
import br.com.insurtech.policybilling.infrastructure.transaction.TransactionalConfirmPaymentUseCase;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import java.time.Clock;

@Configuration
public class UseCaseConfig {
    @Bean
    public GetPolicyBillingUseCase getPolicyBillingUseCase(PolicyRepositoryPort policies, BillingCycleRepositoryPort cycles) {
        return new GetPolicyBillingUseCaseImpl(policies, cycles);
    }
    @Bean
    public CreatePolicyUseCase createPolicyUseCase(PolicyRepositoryPort policies, MeterRegistry meters, Clock clock) {
        return new ObservedCreatePolicyUseCase(new CreatePolicyUseCaseImpl(policies, clock), meters);
    }

    @Bean
    public PolicyBatchProcessor policyBatchProcessor(UnitOfWork work, @Value("${app.billing.batch-size:100}") int size) {
        return new PolicyBatchProcessor(work, size);
    }

    @Bean
    public ProcessDailyBillingUseCase processDailyBillingUseCase(PolicyRepositoryPort policies,
            BillingCycleRepositoryPort cycles, PolicyBatchProcessor batches) {
        return new ProcessDailyBillingUseCaseImpl(policies, cycles, batches);
    }

    @Bean
    public SuspendOverduePoliciesUseCase suspendOverduePoliciesUseCase(PolicyRepositoryPort policies,
            BillingCycleRepositoryPort cycles, PolicyBatchProcessor batches) {
        return new SuspendOverduePoliciesUseCaseImpl(policies, cycles, batches);
    }

    @Bean
    public CancelOverduePoliciesUseCase cancelOverduePoliciesUseCase(PolicyRepositoryPort policies,
            BillingCycleRepositoryPort cycles, PolicyEventOutboxPort outbox, PolicyBatchProcessor batches, Clock clock) {
        return new CancelOverduePoliciesUseCaseImpl(policies, cycles, outbox, batches, clock);
    }

    @Bean
    public ConfirmPaymentUseCase confirmPaymentUseCase(PolicyRepositoryPort policies,
            BillingCycleRepositoryPort cycles, PaymentReceiptRepositoryPort receipts, Clock clock) {
        return new TransactionalConfirmPaymentUseCase(new ConfirmPaymentUseCaseImpl(policies, cycles, receipts, clock));
    }
}
