package com.labos.specimen.internal.db

import com.labos.platform.SiteId
import com.labos.platform.TenantContext
import com.labos.platform.atUtc
import com.labos.specimen.internal.db.jooq.Tables.REJECTION
import com.labos.specimen.internal.domain.Rejection
import com.labos.specimen.internal.domain.RejectionReason
import org.jooq.DSLContext
import org.jooq.impl.DSL
import org.springframework.stereotype.Repository
import java.time.Instant
import com.labos.specimen.internal.db.jooq.Tables.SPECIMEN_ as SPECIMEN

/** The current lab's rejections and their recollection tasks (ADR-063); samples load their own with them. */
@Repository
internal class RejectionRepository(
    private val dsl: DSLContext,
) {
    fun insert(rejection: Rejection) {
        dsl
            .insertInto(REJECTION)
            .set(REJECTION.TENANT_ID, TenantContext.current().value)
            .set(REJECTION.SPECIMEN_ID, rejection.specimenId.value)
            .set(REJECTION.REASON, rejection.reason.code)
            .set(REJECTION.NOTE, rejection.note)
            .set(REJECTION.REJECTED_AT, rejection.rejected.at.atUtc())
            .set(REJECTION.REJECTED_BY, rejection.rejected.by?.value)
            .set(REJECTION.TASK_STATUS, rejection.task.code)
            .execute()
    }

    /** Records the message [rejection]'s task sent (ADR-087). */
    fun messaged(rejection: Rejection) {
        val message = checkNotNull(rejection.message)
        dsl
            .update(REJECTION)
            .set(REJECTION.MESSAGE_CHANNEL, message.channel)
            .set(REJECTION.MESSAGE_ID, message.messageId)
            .set(REJECTION.MESSAGED_AT, message.sent.at.atUtc())
            .set(REJECTION.MESSAGED_BY, message.sent.by?.value)
            .where(REJECTION.SPECIMEN_ID.eq(rejection.specimenId.value))
            .execute()
    }

    /** Records how [rejection]'s open task was settled; the database refuses settling it twice. */
    fun settle(rejection: Rejection) {
        val settled = checkNotNull(rejection.settled) { "A task is settled when it is recorded so" }
        dsl
            .update(REJECTION)
            .set(REJECTION.TASK_STATUS, rejection.task.code)
            .set(REJECTION.RECOLLECTED_AS, rejection.recollectedAs?.id?.value)
            .set(REJECTION.CLOSING_NOTE, rejection.closingNote)
            .set(REJECTION.SETTLED_AT, settled.at.atUtc())
            .set(REJECTION.SETTLED_BY, settled.by?.value)
            .where(REJECTION.SPECIMEN_ID.eq(rejection.specimenId.value))
            .execute()
    }

    /** How many samples [sites] received from [start] until [end]. */
    fun received(
        sites: Collection<SiteId>,
        start: Instant,
        end: Instant,
    ): Int =
        dsl.fetchCount(
            SPECIMEN,
            SPECIMEN.SITE_ID.`in`(sites.map { it.value }),
            SPECIMEN.RECEIVED_AT.ge(start.atUtc()),
            SPECIMEN.RECEIVED_AT.lt(end.atUtc()),
        )

    /** The rejections of the samples [sites] received from [start] until [end], by reason. */
    fun rejectedByReason(
        sites: Collection<SiteId>,
        start: Instant,
        end: Instant,
    ): Map<RejectionReason, Int> =
        dsl
            .select(REJECTION.REASON, DSL.count())
            .from(REJECTION)
            .join(SPECIMEN)
            .on(SPECIMEN.TENANT_ID.eq(REJECTION.TENANT_ID), SPECIMEN.ID.eq(REJECTION.SPECIMEN_ID))
            .where(
                SPECIMEN.SITE_ID.`in`(sites.map { it.value }),
                SPECIMEN.RECEIVED_AT.ge(start.atUtc()),
                SPECIMEN.RECEIVED_AT.lt(end.atUtc()),
            ).groupBy(REJECTION.REASON)
            .fetchMap({ RejectionReason.fromCode(it.value1()) }, { it.value2() })
}
