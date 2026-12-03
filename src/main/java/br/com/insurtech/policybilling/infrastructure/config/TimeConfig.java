package br.com.insurtech.policybilling.infrastructure.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.boot.context.properties.EnableConfigurationProperties;

import java.time.Clock;
import java.time.ZoneId;
import org.springframework.beans.factory.annotation.Value;

@Configuration
@EnableConfigurationProperties(OutboxProperties.class)
public class TimeConfig {

    @Bean
    public Clock clock(@Value("${app.billing.zone:America/Recife}") String zone) {
        return Clock.system(ZoneId.of(zone));
    }
}
