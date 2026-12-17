package com.labos.platform.internal.secrets

import com.google.crypto.tink.aead.AeadConfig
import com.labos.platform.TenantSecrets
import org.jooq.DSLContext
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.transaction.PlatformTransactionManager
import java.time.Clock

/** Tenant secrets with the key-encryption key the configuration names (ADR-061): the local one, until KMS comes with AWS. */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(SecretsProperties::class)
internal class SecretsConfiguration {
    init {
        AeadConfig.register()
    }

    @Bean
    fun keyEncryptionKey(properties: SecretsProperties): KeyEncryptionKey =
        when (properties.key.type) {
            SecretsProperties.KeyType.LOCAL -> {
                LocalKeyEncryptionKey(
                    checkNotNull(properties.key.directory) {
                        "A local key names its directory"
                    },
                )
            }
        }

    @Bean
    fun tenantSecrets(
        dsl: DSLContext,
        key: KeyEncryptionKey,
        clock: Clock,
        transactionManager: PlatformTransactionManager,
    ): TenantSecrets = TenantKeysets(dsl, key, clock, transactionManager)
}
