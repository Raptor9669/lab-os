package com.labos.connect.internal.web

import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.core.Ordered
import org.springframework.core.annotation.Order
import org.springframework.security.config.annotation.web.builders.HttpSecurity
import org.springframework.security.config.http.SessionCreationPolicy
import org.springframework.security.web.SecurityFilterChain
import org.springframework.security.web.context.RequestAttributeSecurityContextRepository

/**
 * What devices call (ADR-042): enrolment and the channel, under `/connect/v1`, in a filter chain
 * of their own, behind the ops console's and the patient pages'. Devices have no browser session:
 * an enrolment carries its one-time code, and the channel the device's certificate, which the use
 * case and the handshake check. With no credential a browser sends by itself, there is nothing
 * for a CSRF token to protect.
 */
@Configuration(proxyBeanMethods = false)
internal class ConnectSecurity {
    @Bean
    @Order(Ordered.HIGHEST_PRECEDENCE + 2)
    fun connectFilterChain(http: HttpSecurity): SecurityFilterChain {
        http
            .securityMatcher("/connect/v1/**")
            .authorizeHttpRequests { it.anyRequest().permitAll() }
            .sessionManagement { it.sessionCreationPolicy(SessionCreationPolicy.STATELESS) }
            .securityContext { it.securityContextRepository(RequestAttributeSecurityContextRepository()) }
            .requestCache { it.disable() }
            .csrf { it.disable() }
            .headers { headers -> headers.httpStrictTransportSecurity { it.includeSubDomains(true).maxAgeInSeconds(HSTS_MAX_AGE_SECONDS) } }
        return http.build()
    }

    private companion object {
        const val HSTS_MAX_AGE_SECONDS = 31_536_000L
    }
}
