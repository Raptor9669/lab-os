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

/** Listens to every tenant event, the way another module would, and records each delivery. */
@Component
class ProbeEventListener {
    private val deliveries = ConcurrentLinkedQueue<ProbeDelivery>()

    @TenantEventListener
    fun on(event: TenantEvent) {
        deliveries += ProbeDelivery(event, TenantContext.currentOrNull(), ActorContext.currentOrNull(), Thread.currentThread())
    }

    /** The deliveries of events with [eventId]. */
    fun deliveriesOf(eventId: UUID): List<ProbeDelivery> = deliveries.filter { it.event.eventId == eventId }

    /** Every delivery of an event of [type] for [tenantId]. */
    fun <T : TenantEvent> deliveredTo(
        tenantId: TenantId,
        type: Class<T>,
    ): List<T> =
        deliveries.mapNotNull { delivery ->
            type.cast(delivery.event).takeIf {
                type.isInstance(delivery.event) &&
                    delivery.event.tenantId == tenantId
            }
        }
}
