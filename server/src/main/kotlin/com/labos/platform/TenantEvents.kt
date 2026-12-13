package com.labos.platform

import org.springframework.scheduling.annotation.Async
import org.springframework.transaction.event.TransactionalEventListener
import java.time.Instant
import java.util.UUID

/**
 * An event about one tenant's data (implementation guide §5.4). Publish it with Spring's
 * `ApplicationEventPublisher` inside the use case's transaction: Spring Modulith stores it in the
 * same transaction and redelivers it to any listener that didn't finish.
 *
 * Names are in the past tense, and payloads carry IDs and the minimum else needed, never patient
 * details, because every tenant's events share the publication table.
 */
interface TenantEvent {
    /** UUIDv7, so listeners can recognise an event they already handled. */
    val eventId: UUID
    val tenantId: TenantId
    val occurredAt: Instant
}

/**
 * Handles a [TenantEvent] after the publishing transaction commits, on another thread, inside the
 * event's tenant and as the system actor (guide §5.4). The method then calls a use case, which
 * opens its own transaction.
 *
 * Listeners must be idempotent: an event is delivered at least once.
 */
@Target(AnnotationTarget.FUNCTION)
@Retention(AnnotationRetention.RUNTIME)
@MustBeDocumented
@Async
@TransactionalEventListener
annotation class TenantEventListener
