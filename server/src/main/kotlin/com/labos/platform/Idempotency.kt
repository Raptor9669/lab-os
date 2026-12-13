package com.labos.platform

import org.springframework.http.ResponseEntity
import java.util.UUID

/**
 * Makes requests that create something safe to retry (implementation guide §7.2).
 *
 * The client sends a UUID in the `Idempotency-Key` header, the same one on every retry of one
 * action. The first request runs the action; the key, a hash of the request and the response are
 * stored in the same transaction as the work, for 72 hours. A retry with the same key and body
 * gets the stored response without running the action again. Reusing the key with a different
 * body is refused (422), as is a retry while the first request is still running (409).
 */
interface Idempotency {
    /**
     * Runs [action] in a transaction, unless [key] was already used for this tenant.
     *
     * @param operation names the action, `<module>.<resource>.<verb>`. It is part of the request
     *   hash, so a key used for one action is refused for another.
     * @param request the request body, hashed as canonical JSON.
     * @param responseType the response body's class, to read a stored response back.
     * @param action the use case. Its transaction joins this one, so the key is stored exactly
     *   when the work commits, and an action that fails stores nothing.
     */
    fun <T : Any> execute(
        key: UUID,
        operation: String,
        request: Any,
        responseType: Class<T>,
        action: () -> IdempotentResponse<T>,
    ): IdempotentResponse<T>
}

/** Runs [action] once per [key]; see [Idempotency.execute]. */
inline fun <reified T : Any> Idempotency.execute(
    key: UUID,
    operation: String,
    request: Any,
    noinline action: () -> IdempotentResponse<T>,
): IdempotentResponse<T> = execute(key, operation, request, T::class.java, action)

/** A successful response to a create request, as it is stored and replayed. */
data class IdempotentResponse<T : Any>(
    val status: Int,
    val body: T,
    /** Whether an earlier request with the same key produced this response. */
    val replayed: Boolean = false,
) {
    init {
        require(status in SUCCESS) { "Only successful responses are stored, not $status" }
    }

    /** The HTTP response, marked with `Idempotent-Replayed: true` when it is a replay. */
    fun toResponseEntity(headers: ResponseEntity.BodyBuilder.(T) -> Unit = {}): ResponseEntity<T> {
        val builder = ResponseEntity.status(status)
        if (replayed) builder.header(REPLAYED_HEADER, "true")
        builder.headers(body)
        return builder.body(body)
    }

    companion object {
        const val REPLAYED_HEADER = "Idempotent-Replayed"
        private const val OK = 200
        private const val CREATED = 201
        private val SUCCESS = 200..299

        fun <T : Any> created(body: T): IdempotentResponse<T> = IdempotentResponse(CREATED, body)

        fun <T : Any> ok(body: T): IdempotentResponse<T> = IdempotentResponse(OK, body)
    }
}
