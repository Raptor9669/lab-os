package com.labos.platform.internal.audit

import org.springframework.boot.context.properties.ConfigurationProperties
import java.nio.file.Path
import java.time.Duration

/** Settings for the audit chain (implementation guide §6.6), under `labos.platform.audit`. */
@ConfigurationProperties("labos.platform.audit")
data class AuditProperties(
    /** How often the sealing job runs. */
    val sealingInterval: Duration = DEFAULT_SEALING_INTERVAL,
    /** How many events one sealing transaction takes; the job repeats until a tenant is done. */
    val sealingBatchSize: Int = DEFAULT_SEALING_BATCH_SIZE,
    /**
     * Where daily anchors are written. Deliberately without a default: production must name its
     * write-once store, and starting without one fails.
     */
    val anchorStore: AnchorStore,
) {
    init {
        require(sealingBatchSize in 1..MAX_SEALING_BATCH_SIZE) { "sealing-batch-size must be between 1 and $MAX_SEALING_BATCH_SIZE" }
        require(!sealingInterval.isNegative && !sealingInterval.isZero) { "sealing-interval must be positive" }
    }

    data class AnchorStore(
        val type: AnchorStoreType,
        /** For [AnchorStoreType.FILESYSTEM]: the folder anchors are written to. */
        val directory: Path? = null,
    ) {
        init {
            require(type != AnchorStoreType.FILESYSTEM || directory != null) {
                "labos.platform.audit.anchor-store.directory is required for the filesystem store"
            }
        }
    }

    private companion object {
        val DEFAULT_SEALING_INTERVAL: Duration = Duration.ofSeconds(5)
        const val DEFAULT_SEALING_BATCH_SIZE = 500

        /** Keeps one sealing transaction, and the row locks it holds, short. */
        const val MAX_SEALING_BATCH_SIZE = 10_000
    }

    enum class AnchorStoreType {
        /**
         * Local files that are never overwritten. For development and tests only: production
         * uses S3 under Object Lock (guide §15.3), added with the AWS infrastructure.
         */
        FILESYSTEM,
    }
}
