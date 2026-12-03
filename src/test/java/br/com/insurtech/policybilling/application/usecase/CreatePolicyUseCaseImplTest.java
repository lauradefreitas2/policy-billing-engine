package br.com.insurtech.policybilling.application.usecase;

import br.com.insurtech.policybilling.TestFixtures;
import br.com.insurtech.policybilling.application.port.in.CreatePolicyCommand;
import br.com.insurtech.policybilling.application.port.out.PolicyRepositoryPort;
import br.com.insurtech.policybilling.domain.exception.DomainException;
import br.com.insurtech.policybilling.domain.model.CoverageType;
import br.com.insurtech.policybilling.domain.model.Policy;
import br.com.insurtech.policybilling.domain.model.PolicyStatus;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

@ExtendWith(MockitoExtension.class)
class CreatePolicyUseCaseImplTest {

    @Test
    void shouldUseBusinessDateInsteadOfUtcDateNearMidnight() {
        var command = new CreatePolicyCommand(TestFixtures.CUSTOMER_ID, TestFixtures.DEVICE_BRAND,
                TestFixtures.DEVICE_MODEL, TestFixtures.DEVICE_IMEI, TestFixtures.DEVICE_INVOICE_VALUE,
                TestFixtures.MONTHLY_PREMIUM, 9);
        doAnswer(invocation -> invocation.getArgument(0)).when(policyRepositoryPort).save(any());
        assertThat(createPolicyUseCase.execute(command).nextBillingDate())
                .isEqualTo(java.time.LocalDate.of(2026, 6, 9));
    }

    @Mock
    private PolicyRepositoryPort policyRepositoryPort;

    private CreatePolicyUseCaseImpl createPolicyUseCase;

    @org.junit.jupiter.api.BeforeEach
    void setUp() {
        createPolicyUseCase = new CreatePolicyUseCaseImpl(policyRepositoryPort,
                java.time.Clock.fixed(java.time.Instant.parse("2026-06-10T01:00:00Z"),
                        java.time.ZoneId.of("America/Recife")));
    }

    @Test
    @DisplayName("should issue active policy successfully")
    void shouldCreatePolicySuccessfully() {
        CreatePolicyCommand command = TestFixtures.validCreatePolicyCommand();
        doAnswer(invocation -> invocation.getArgument(0))
                .when(policyRepositoryPort)
                .save(any(Policy.class));

        Policy result = createPolicyUseCase.execute(command);

        assertThat(result.id()).isNotNull();
        assertThat(result.customerId()).isEqualTo(command.customerId());
        assertThat(result.device().brand()).isEqualTo(command.deviceBrand());
        assertThat(result.device().model()).isEqualTo(command.deviceModel());
        assertThat(result.device().imei()).isEqualTo(command.deviceImei());
        assertThat(result.device().invoiceValue()).isEqualByComparingTo(command.deviceInvoiceValue());
        assertThat(result.coverage()).isEqualTo(CoverageType.NEW_DEVICE_REPLACEMENT);
        assertThat(result.monthlyPremium()).isEqualByComparingTo(command.monthlyPremium());
        assertThat(result.dueDay()).isEqualTo(command.dueDay());
        assertThat(result.status()).isEqualTo(PolicyStatus.ACTIVE);
        assertThat(result.nextBillingDate()).isEqualTo(java.time.LocalDate.of(2026, 6, 10));
        ArgumentCaptor<Policy> policyCaptor = ArgumentCaptor.forClass(Policy.class);
        verify(policyRepositoryPort).save(policyCaptor.capture());

        Policy policyBeforePersistence = policyCaptor.getValue();
        assertThat(policyBeforePersistence.id()).isNotNull();
        assertThat(policyBeforePersistence.id()).isEqualTo(result.id());
        assertThat(policyBeforePersistence.status()).isEqualTo(PolicyStatus.ACTIVE);
    }

    @Test
    @DisplayName("should throw exception when command is null")
    void shouldThrowExceptionWhenCommandIsNull() {
        assertThatThrownBy(() -> createPolicyUseCase.execute(null))
                .isInstanceOf(DomainException.class)
                .hasMessage("create policy command must not be null");

        verifyNoInteractions(policyRepositoryPort);
    }

    @Test
    @DisplayName("should not save policy when due day violates domain rules")
    void shouldNotSavePolicyWhenDueDayViolatesDomainRules() {
        CreatePolicyCommand invalidCommand = new CreatePolicyCommand(
                UUID.randomUUID(),
                "Brand",
                "Model",
                "123456789012345",
                new BigDecimal("499.90"),
                new BigDecimal("99.90"),
                29
        );

        assertThatThrownBy(() -> createPolicyUseCase.execute(invalidCommand))
                .isInstanceOf(DomainException.class)
                .hasMessage("dueDay must be between 1 and 28");

        verifyNoInteractions(policyRepositoryPort);
    }

    @Test
    @DisplayName("should not save policy when mobile device violates domain rules")
    void shouldNotSavePolicyWhenMobileDeviceViolatesDomainRules() {
        CreatePolicyCommand invalidCommand = new CreatePolicyCommand(
                UUID.randomUUID(),
                "Brand",
                "Model",
                "12345678901234A",
                new BigDecimal("499.90"),
                new BigDecimal("99.90"),
                10
        );

        assertThatThrownBy(() -> createPolicyUseCase.execute(invalidCommand))
                .isInstanceOf(DomainException.class)
                .hasMessage("imei must contain exactly 15 digits");

        verifyNoInteractions(policyRepositoryPort);
    }

    @Test
    @DisplayName("should return repository result instead of assuming in-memory policy was persisted")
    void shouldReturnRepositoryResultInsteadOfAssumingInMemoryPolicyWasPersisted() {
        CreatePolicyCommand command = TestFixtures.validCreatePolicyCommand();
        Policy persistedPolicy = TestFixtures.activePolicy(UUID.randomUUID(), command.customerId(), command.dueDay());
        doAnswer(invocation -> persistedPolicy)
                .when(policyRepositoryPort)
                .save(any(Policy.class));

        Policy result = createPolicyUseCase.execute(command);

        assertThat(result).isSameAs(persistedPolicy);
    }

    @Test
    @DisplayName("should throw exception when instantiating with null repository")
    void shouldThrowExceptionWhenRepositoryIsNull() {
        assertThatThrownBy(() -> new CreatePolicyUseCaseImpl(null, java.time.Clock.systemUTC()))
                .isInstanceOf(NullPointerException.class)
                .hasMessage("policyRepositoryPort must not be null");
    }
}
