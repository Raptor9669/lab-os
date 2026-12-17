package com.labos.platform.internal.secrets

import org.springframework.boot.context.properties.ConfigurationProperties
import java.nio.file.Path

/** Where the key that wraps every tenant's keyset comes from (ADR-061); each environment names one. */
@ConfigurationProperties("labos.platform.secrets")
internal data class SecretsProperties(
    val key: Key,
) {
    data class Key(
        val type: KeyType,
        /** For a [KeyType.LOCAL] key: the folder its file is made in on first start. */
        val directory: Path? = null,
    )

    enum class KeyType {
        /** A keyset in a file, for development and tests; production's is the tenant's KMS key. */
        LOCAL,
    }
}
