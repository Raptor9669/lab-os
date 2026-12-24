package com.labos.platform.internal.retention

import org.springframework.boot.context.properties.ConfigurationProperties

/** The retention engine's settings (ADR-115), under `labos.platform.retention`. */
@ConfigurationProperties("labos.platform.retention")
data class RetentionProperties(
    /**
     * Whether runs delete records whose period has ended. Off until counsel has confirmed the
     * schedule; even then, only entries marked confirmed are applied.
     */
    val delete: Boolean,
    /** How many records are looked at, and deleted, in one transaction. */
    val batchSize: Int,
) {
    init {
        require(batchSize in 1..MAX_BATCH) { "labos.platform.retention.batch-size is from 1 to $MAX_BATCH" }
    }

    private companion object {
        const val MAX_BATCH = 1000
    }
}
