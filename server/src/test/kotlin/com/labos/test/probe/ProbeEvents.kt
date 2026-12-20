package com.labos.test.probe

import com.labos.platform.Actor
import com.labos.platform.ActorContext
import com.labos.platform.TenantContext
import com.labos.platform.TenantEvent
import com.labos.platform.TenantEventListener
import com.labos.platform.TenantId
import org.springframework.stereotype.Component
import java.time.Instant
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue

/** A test-only event of the "probe" module. */
data class ProbeRecorded(
    override val eventId: UUID,
    override val tenantId: TenantId,
    override val occurredAt: Instant,
    val recordId: UUID,
) : TenantEvent

/** One delivery of a tenant event, with the context the listener ran in. */
data class ProbeDelivery(
    val event: TenantEvent,
    val tenant: TenantId?,
    val actor: Actor?,
    val thread: Thread,
)

/**
 * Listens to every tenant event, the way another module would, and records each delivery. A test
 * can make the next delivery of one event fail, as a listener that hits a fault would.
 */
@Component
class ProbeEventListener {
    private val deliveries = ConcurrentLinkedQueue<ProbeDelivery>()
    private val failing = ConcurrentHashMap.newKeySet<UUID>()

    @TenantEventListener
    fun on(event: TenantEvent) {
        check(!failing.remove(event.eventId)) { "The probe listener was told to fail this delivery of ${event.eventId}" }
        deliveries += ProbeDelivery(event, TenantContext.currentOrNull(), ActorContext.currentOrNull(), Thread.currentThread())
    }

    /** Makes the next delivery of the event with [eventId] fail. */
    fun failNext(eventId: UUID) {
        failing += eventId
    }

    /** The deliveries of events with [eventId]. */
    fun deliveriesOf(eventId: UUID): List<ProbeDelivery> = deliveries.filter { it.event.eventId == eventId }

    /** Every delivery of an event of [type] for [tenantId]. */
    fun <T : TenantEvent> deliveredTo(
        tenantId: TenantId,
        type: Class<T>,
    ): List<T> =
        deliveries
            .map { it.event }
            .filter { type.isInstance(it) && it.tenantId == tenantId }
            .map { type.cast(it) }
}
