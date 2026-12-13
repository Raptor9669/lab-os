package com.labos.platform.internal.idempotency

import org.springframework.boot.context.properties.ConfigurationProperties
import java.time.Duration

/** Settings for idempotency keys (implementation guide §7.2), under `labos.platform.idempotency`. */
@ConfigurationProperties("labos.platform.idempotency")
data class IdempotencyProperties(
    /** How long a key and its response are kept, so retries within it are recognised. */
    val retention: Duration = DEFAULT_RETENTION,
    /** How often expired keys are deleted. */
    val cleanupInterval: Duration = DEFAULT_CLEANUP_INTERVAL,
) {
    init {
        require(!retention.isNegative && !retention.isZero) { "retention must be positive" }
        require(!cleanupInterval.isNegative && !cleanupInterval.isZero) { "cleanup-interval must be positive" }
    }

    private companion object {
        val DEFAULT_RETENTION: Duration = Duration.ofHours(72)
        val DEFAULT_CLEANUP_INTERVAL: Duration = Duration.ofHours(1)
    }
}
