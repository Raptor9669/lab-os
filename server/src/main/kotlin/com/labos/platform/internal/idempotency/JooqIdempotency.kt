package com.labos.platform.internal.idempotency

import com.labos.platform.BusinessRuleViolation
import com.labos.platform.Idempotency
import com.labos.platform.IdempotentResponse
import com.labos.platform.StateConflict
import com.labos.platform.atUtc
import com.labos.platform.internal.json.CanonicalJson
import com.labos.platform.nowMicros
import org.springframework.stereotype.Component
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import tools.jackson.databind.json.JsonMapper
import java.time.Clock
import java.time.Instant
import java.util.UUID

/**
 * Stores idempotency keys in `platform.idempotency_key`, in the same transaction as the work.
 *
 * A transaction-scoped advisory lock on the key decides between concurrent requests: the first
 * runs, and any other gets 409 at once instead of waiting. The lock is released when the first
 * commits, by which time its stored response is visible to the next retry.
 *
 * Responses are kept for the retention period only. They can contain patient details, and stay
 * in the tenant's rows under row-level security like any other record.
 */
@Component
internal class JooqIdempotency(
    private val keys: IdempotencyKeyRepository,
    private val mapper: JsonMapper,
    private val clock: Clock,
    private val properties: IdempotencyProperties,
    transactionManager: PlatformTransactionManager,
) : Idempotency {
    private val transactions = TransactionTemplate(transactionManager)

    override fun <T : Any> execute(
        key: UUID,
        operation: String,
        request: Any,
        responseType: Class<T>,
        action: () -> IdempotentResponse<T>,
    ): IdempotentResponse<T> {
        val requestHash = hashOf(operation, request)
        val response =
            transactions.execute {
                if (!keys.tryLock(key)) throw IdempotencyKeyInProgress()
                val now = clock.nowMicros()
                val stored = keys.find(key)
                when {
                    stored == null -> {
                        runAndStore(key, operation, requestHash, now, action)
                    }

                    !stored.expiresAt.toInstant().isAfter(now) -> {
                        keys.delete(key)
                        runAndStore(key, operation, requestHash, now, action)
                    }

                    !stored.requestHash.contentEquals(requestHash) -> {
                        throw IdempotencyKeyReused()
                    }

                    else -> {
                        IdempotentResponse(
                            stored.responseStatus,
                            mapper.readValue(stored.responseBody.data(), responseType),
                            replayed = true,
                        )
                    }
                }
            }
        return checkNotNull(response)
    }

    private fun <T : Any> runAndStore(
        key: UUID,
        operation: String,
        requestHash: ByteArray,
        now: Instant,
        action: () -> IdempotentResponse<T>,
    ): IdempotentResponse<T> {
        val response = action()
        keys.insert(
            key = key,
            operation = operation,
            requestHash = requestHash,
            responseStatus = response.status,
            responseBody = mapper.writeValueAsString(response.body),
            at = now.atUtc(),
            expiresAt = now.plus(properties.retention).atUtc(),
        )
        return response
    }

    /** SHA-256 of the operation and the request as canonical JSON, so field order never matters. */
    private fun hashOf(
        operation: String,
        request: Any,
    ): ByteArray {
        val json = mapper.writeValueAsString(mapOf("operation" to operation, "request" to request))
        return CanonicalJson.sha256(CanonicalJson.canonicalize(json))
    }
}

internal class IdempotencyKeyInProgress :
    StateConflict("PLATFORM_IDEMPOTENCY_KEY_IN_PROGRESS", "A request with this idempotency key is still in progress")

internal class IdempotencyKeyReused :
    BusinessRuleViolation("PLATFORM_IDEMPOTENCY_KEY_REUSED", "This idempotency key was already used for a different request")
