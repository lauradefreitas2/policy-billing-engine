package br.com.insurtech.policybilling.application.usecase;

import br.com.insurtech.policybilling.application.exception.PolicyNotFoundException;
import br.com.insurtech.policybilling.application.port.in.ConfirmPaymentCommand;
import br.com.insurtech.policybilling.application.port.in.ConfirmPaymentUseCase;
import br.com.insurtech.policybilling.application.port.out.BillingCycleRepositoryPort;
import br.com.insurtech.policybilling.application.port.out.PaymentReceiptRepositoryPort;
import br.com.insurtech.policybilling.application.port.out.PolicyRepositoryPort;
import br.com.insurtech.policybilling.domain.exception.DomainException;
import br.com.insurtech.policybilling.domain.model.BillingCycle;
import br.com.insurtech.policybilling.domain.model.Money;
import br.com.insurtech.policybilling.domain.model.PaymentReceipt;
import br.com.insurtech.policybilling.domain.model.Policy;
import br.com.insurtech.policybilling.domain.model.PolicyStatus;
import java.time.Clock;
import java.time.LocalDate;
import java.util.Objects;

public class ConfirmPaymentUseCaseImpl implements ConfirmPaymentUseCase {
    private final PolicyRepositoryPort policies;
    private final BillingCycleRepositoryPort cycles;
    private final PaymentReceiptRepositoryPort receipts;
    private final Clock clock;

    public ConfirmPaymentUseCaseImpl(PolicyRepositoryPort policies, BillingCycleRepositoryPort cycles,
            PaymentReceiptRepositoryPort receipts, Clock clock) {
        this.policies = Objects.requireNonNull(policies);
        this.cycles = Objects.requireNonNull(cycles);
        this.receipts = Objects.requireNonNull(receipts);
        this.clock = Objects.requireNonNull(clock);
    }

    @Override
    public Policy execute(ConfirmPaymentCommand command) {
        validate(command);
        Policy policy = policies.findByIdForUpdate(command.policyId())
                .orElseThrow(() -> new PolicyNotFoundException(command.policyId()));
        var previous = receipts.findByTransactionId(command.transactionId());
        if (previous.isPresent()) {
            if (!previous.get().matches(command.policyId(), command.billingCycleId(), command.amount(), command.currency())) {
                throw new DomainException("Transaction identity reused with different payment data");
            }
            // A replay acknowledges its receipt without changing a newer billing cycle.
            return policy;
        }
        BillingCycle cycle = cycles.findById(command.billingCycleId())
                .orElseThrow(() -> new DomainException("Billing cycle not found"));
        if (!cycle.policyId().equals(policy.id())) throw new DomainException("Billing cycle belongs to another policy");
        if (policy.status() == PolicyStatus.CANCELED) {
            throw new DomainException("Canceled policies cannot be activated after payment confirmation");
        }
        cycles.save(cycle.settle(command.amount(), command.currency(), clock.instant()));
        receipts.save(new PaymentReceipt(command.transactionId(), policy.id(), cycle.id(),
                cycle.amount(), cycle.currency(), clock.instant()));
        if (!cycles.hasOverdueCycles(policy.id(), LocalDate.now(clock))) {
            policy.confirmPayment();
            if (cycles.hasUnpaidCycles(policy.id())) policy.markAsPendingPayment();
        }
        return policies.save(policy);
    }

    private static void validate(ConfirmPaymentCommand command) {
        if (command == null || command.policyId() == null || command.billingCycleId() == null
                || command.status() == null || command.currency() == null
                || command.transactionId() == null || command.transactionId().isBlank()
                || command.transactionId().length() > 128) {
            throw new DomainException("Payment requires policy, cycle, transaction, currency and successful status");
        }
        Money.positive(command.amount(), "amount");
    }
}
