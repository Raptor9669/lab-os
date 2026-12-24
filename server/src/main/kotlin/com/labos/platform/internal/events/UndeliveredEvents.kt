package com.labos.platform.internal.events

import com.labos.platform.AuditEntry
import com.labos.platform.AuditLog
import com.labos.platform.Listing
import com.labos.platform.Policy
import com.labos.platform.Purpose
import com.labos.platform.ResourceNotFound
import com.labos.platform.TenantContext
import com.labos.platform.TenantId
import com.labos.platform.Tenants
import com.labos.platform.atUtc
import com.labos.platform.internal.PlatformPermissions
import com.labos.platform.nowMicros
import org.jooq.DSLContext
import org.jooq.Record
import org.jooq.impl.DSL
import org.jooq.impl.SQLDataType
import org.springframework.stereotype.Repository
import org.springframework.stereotype.Service
import org.springframework.transaction.support.TransactionTemplate
import java.time.Clock
import java.time.Instant
import java.util.UUID

/** An event [listener] didn't finish within a day, so nobody tries it any more. It names no patient. */
internal data class UndeliveredEvent(
    val id: UUID,
    val lab: TenantId,
    /** The event's name, such as `SampleAccepted`. */
    val event: String,
    /** The listener's class and method, without its package. */
    val listener: String,
    val publishedAt: Instant,
    val labName: String? = null,
)

/** Abandoned deliveries in the publication table, which Spring Modulith owns and every lab shares. */
@Repository
internal class UndeliveredEventRepository(
    private val dsl: DSLContext,
) {
    /** The first [limit], the oldest first. */
    fun first(limit: Int): List<UndeliveredEvent> = select().orderBy(PUBLISHED_AT, ID).limit(limit).fetch(::toEvent)

    fun find(id: UUID): UndeliveredEvent? = select().and(ID.eq(id)).fetchOne(::toEvent)

    /** Lets the retry job deliver [id] again, for a day from [at]; false when it isn't abandoned any more. */
    fun retry(
        id: UUID,
        at: Instant,
    ): Boolean =
        dsl
            .update(PUBLICATION)
            .set(STATUS, "FAILED")
            .set(PUBLISHED_AT, at.atUtc())
            .where(ID.eq(id), ABANDONED)
            .execute() == 1

    private fun select() = dsl.select(ID, EVENT_TYPE, LISTENER, LAB, PUBLISHED_AT).from(PUBLICATION).where(ABANDONED)

    private fun toEvent(row: Record): UndeliveredEvent =
        UndeliveredEvent(
            id = row[ID],
            lab = TenantId(row[LAB]),
            event = row[EVENT_TYPE].substringAfterLast('.'),
            listener = row[LISTENER].substringBefore('(').split('.').takeLast(2).joinToString("."),
            publishedAt = row[PUBLISHED_AT].toInstant(),
        )

    private companion object {
        val PUBLICATION = DSL.table(DSL.name("framework", "event_publication"))
        val ID = DSL.field(DSL.name("id"), SQLDataType.UUID.notNull())
        val EVENT_TYPE = DSL.field(DSL.name("event_type"), SQLDataType.CLOB.notNull())
        val LISTENER = DSL.field(DSL.name("listener_id"), SQLDataType.CLOB.notNull())
        val STATUS = DSL.field(DSL.name("status"), SQLDataType.CLOB)
        val PUBLISHED_AT = DSL.field(DSL.name("publication_date"), SQLDataType.TIMESTAMPWITHTIMEZONE.notNull())

        /** Every event of ours is a [com.labos.platform.TenantEvent], so it names its lab. */
        val LAB = DSL.field("(serialized_event::jsonb ->> 'tenantId')::uuid", SQLDataType.UUID.notNull())
        val ABANDONED = STATUS.eq("ABANDONED")
    }
}

/**
 * The events given up on after a day (REQ-PLAT-033, ADR-150), for our own team in the ops console: each is work a
 * lab is missing, such as an accepted sample that never reached the worklist. Once its cause is fixed, an
 * operator has it delivered again. Listeners are idempotent, so that is safe.
 */
@Service
internal class UndeliveredEvents(
    private val policy: Policy,
    private val events: UndeliveredEventRepository,
    private val tenants: Tenants,
    private val auditLog: AuditLog,
    private val transactions: TransactionTemplate,
    private val clock: Clock,
) {
    fun oldest(): Listing<UndeliveredEvent> {
        policy.require(PlatformPermissions.RECOVER_EVENTS, Purpose.SUPPORT)
        return Listing.first(LISTED, events::first).map { found ->
            val names = found.map { it.lab }.distinct().associateWith { tenants.find(it)?.displayName }
            found.map { it.copy(labName = names[it.lab]) }
        }
    }

    /** Has [id] delivered again within a minute or two. */
    fun retry(id: UUID) {
        policy.require(PlatformPermissions.RECOVER_EVENTS, Purpose.SUPPORT)
        val event = events.find(id) ?: throw ResourceNotFound("platform.undelivered-event")
        TenantContext.runAs(event.lab) {
            transactions.executeWithoutResult {
                if (!events.retry(id, clock.nowMicros())) throw ResourceNotFound("platform.undelivered-event")
                auditLog.record(AuditEntry("platform.undelivered-event.retried", "platform.undelivered-event", id, Purpose.SUPPORT))
            }
        }
    }

    private companion object {
        const val LISTED = 100
    }
}
