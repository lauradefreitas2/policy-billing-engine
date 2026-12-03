package br.com.insurtech.policybilling.infrastructure.config;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;

class ProductionConfigurationTest {
    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withInitializer(new ConfigDataApplicationContextInitializer())
            .withPropertyValues("spring.profiles.active=prod");

    @Test
    void productionDoesNotInheritPublicDevelopmentDocumentation() {
        runner.run(context -> {
            assertThat(context).hasNotFailed();
            var environment = context.getEnvironment();
            assertThat(environment.getProperty("springdoc.api-docs.enabled", Boolean.class)).isFalse();
            assertThat(environment.getProperty("springdoc.swagger-ui.enabled", Boolean.class)).isFalse();
            assertThat(environment.getProperty("app.openapi.server-description")).isEqualTo("Producao");
        });
    }

    @Test
    void productionDocumentationRequiresExplicitOptIn() {
        runner.withPropertyValues("API_DOCS_ENABLED=true").run(context -> {
            assertThat(context.getEnvironment().getProperty("springdoc.api-docs.enabled", Boolean.class)).isTrue();
            assertThat(context.getEnvironment().getProperty("springdoc.swagger-ui.enabled", Boolean.class)).isTrue();
        });
    }
}
