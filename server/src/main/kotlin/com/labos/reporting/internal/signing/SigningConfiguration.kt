package com.labos.reporting.internal.signing

import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import java.time.Clock

/** Signing reports (ADR-048): the PKI the deployment names, the PAdES signer and the certificate checks. */
@Configuration(proxyBeanMethods = false)
internal class SigningConfiguration {
    @Bean
    fun signingPki(
        properties: SigningProperties,
        clock: Clock,
    ): SigningPki {
        val pki = properties.pki
        return when (pki.type) {
            SigningProperties.PkiType.LOCAL -> {
                LocalSigningPki(requireNotNull(pki.directory), clock)
            }

            SigningProperties.PkiType.ONLINE -> {
                OnlineSigningPki(requireNotNull(pki.trustAnchors), pki.intermediates, requireNotNull(pki.timestampUrl))
            }
        }
    }

    @Bean
    fun padesSigner(pki: SigningPki): PadesSigner = PadesSigner(pki)

    @Bean
    fun certificateChecks(
        pki: SigningPki,
        properties: SigningProperties,
    ): CertificateChecks = CertificateChecks(pki, properties.acceptedPolicies.toSet())
}
