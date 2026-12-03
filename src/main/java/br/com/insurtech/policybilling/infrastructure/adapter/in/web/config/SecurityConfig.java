package br.com.insurtech.policybilling.infrastructure.adapter.in.web.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpMethod;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.oauth2.server.resource.authentication.JwtGrantedAuthoritiesConverter;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.intercept.AuthorizationFilter;
import java.time.Clock;

@Configuration
@EnableConfigurationProperties(PaymentWebhookProperties.class)
public class SecurityConfig {
    @Bean
    @Order(1)
    public SecurityFilterChain webhookSecurity(HttpSecurity http, PaymentWebhookProperties properties,
            Clock clock, ObjectMapper mapper) throws Exception {
        return http.securityMatcher("/api/v1/webhooks/payments")
                .csrf(AbstractHttpConfigurer::disable)
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .addFilterBefore(new PaymentWebhookSignatureFilter(
                        new PaymentSignatureVerifier(properties.secret(), clock), mapper), AuthorizationFilter.class)
                .authorizeHttpRequests(auth -> auth.requestMatchers(HttpMethod.POST, "/api/v1/webhooks/payments")
                        .permitAll().anyRequest().denyAll())
                .build();
    }

    @Bean
    @Order(2)
    public SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
        return http.csrf(AbstractHttpConfigurer::disable)
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers("/v3/api-docs/**", "/swagger-ui/**", "/swagger-ui.html",
                                "/actuator/health", "/actuator/health/**").permitAll()
                        .requestMatchers(HttpMethod.POST, "/api/v1/policies").hasAuthority("SCOPE_policies.write")
                        .requestMatchers(HttpMethod.GET, "/api/v1/policies/**").hasAuthority("SCOPE_policies.read")
                        .requestMatchers(HttpMethod.GET, "/actuator/**").hasAuthority("SCOPE_operations.read")
                        .anyRequest().denyAll())
                .oauth2ResourceServer(oauth2 -> oauth2.jwt(jwt -> jwt.jwtAuthenticationConverter(permissionConverter())))
                .build();
    }

    private static JwtAuthenticationConverter permissionConverter() {
        var converter = new JwtAuthenticationConverter();
        var scopes = new JwtGrantedAuthoritiesConverter();
        var permissions = java.util.Set.of("policies.read", "policies.write", "operations.read");
        converter.setJwtGrantedAuthoritiesConverter(jwt -> {
            var authorities = new java.util.HashSet<>(scopes.convert(jwt));
            Object realmAccess = jwt.getClaim("realm_access");
            if (realmAccess instanceof java.util.Map<?, ?> realm
                    && realm.get("roles") instanceof java.util.Collection<?> roles) {
                roles.stream().filter(permissions::contains).map(Object::toString)
                        .map(role -> new SimpleGrantedAuthority("SCOPE_" + role)).forEach(authorities::add);
            }
            return authorities;
        });
        return converter;
    }
}
