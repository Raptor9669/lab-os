package com.labos.connect.internal.ca

import com.labos.connect.internal.ConnectProperties
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import java.time.Clock

/** The device CA the configuration names (ADR-042): the local one, until the KMS-backed CA comes with AWS. */
@Configuration(proxyBeanMethods = false)
internal class CertificateAuthorityConfiguration {
    @Bean
    fun deviceCertificateAuthority(
        properties: ConnectProperties,
        clock: Clock,
    ): DeviceCertificateAuthority {
        val authority = properties.certificates.authority
        return when (authority.type) {
            ConnectProperties.AuthorityType.LOCAL -> LocalDeviceCertificateAuthority(checkNotNull(authority.directory), clock)
        }
    }

    @Bean
    fun deviceCertificates(authority: DeviceCertificateAuthority): DeviceCertificates = DeviceCertificates(authority)
}
