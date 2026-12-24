package com.labos.orders.internal.db

import com.labos.identity.PatientId
import com.labos.orders.VisitId
import com.labos.orders.internal.db.jooq.Tables.ORDER_ITEM
import com.labos.orders.internal.db.jooq.Tables.TESTING_WITHDRAWAL
import com.labos.orders.internal.db.jooq.Tables.VISIT
import com.labos.orders.internal.domain.OrderItemStatus
import com.labos.platform.Ids
import com.labos.platform.TenantContext
import com.labos.platform.atUtc
import org.jooq.Condition
import org.jooq.DSLContext
import org.jooq.impl.DSL
import org.springframework.stereotype.Repository
import java.time.Instant
import java.util.UUID

/** The visits whose patient withdrew their consent to testing (ADR-133). Row-level security limits every query to the current lab. */
@Repository
internal class TestingWithdrawalRepository(
    private val dsl: DSLContext,
) {
    /**
     * Marks each of [patients]' visits made by [at] that has unfinished tests, from [at], unless it
     * is marked already; returns those it marked.
     */
    fun open(
        patients: Collection<PatientId>,
        at: Instant,
    ): List<VisitId> {
        val visits =
            dsl
                .select(VISIT.ID)
                .from(VISIT)
                .where(VISIT.PATIENT_ID.`in`(patients.map { it.value }), VISIT.CREATED_AT.le(at.atUtc()), hasCancellableTests)
                .orderBy(VISIT.ID)
                .fetch(VISIT.ID)
        return visits.filterNotNull().filter { insert(it, at) }.map(::VisitId)
    }

    private fun insert(
        visit: UUID,
        at: Instant,
    ): Boolean =
        dsl
            .insertInto(TESTING_WITHDRAWAL)
            .set(TESTING_WITHDRAWAL.ID, Ids.new())
            .set(TESTING_WITHDRAWAL.TENANT_ID, TenantContext.current().value)
            .set(TESTING_WITHDRAWAL.VISIT_ID, visit)
            .set(TESTING_WITHDRAWAL.WITHDRAWN_AT, at.atUtc())
            .onConflictDoNothing()
            .execute() == 1

    /** Ends, at [at], what is open on [patients]' visits from before it; returns those visits. */
    fun end(
        patients: Collection<PatientId>,
        at: Instant,
    ): List<VisitId> =
        dsl
            .update(TESTING_WITHDRAWAL)
            .set(TESTING_WITHDRAWAL.ENDED_AT, at.atUtc())
            .where(
                TESTING_WITHDRAWAL.ENDED_AT.isNull,
                TESTING_WITHDRAWAL.WITHDRAWN_AT.le(at.atUtc()),
                TESTING_WITHDRAWAL.VISIT_ID.`in`(
                    DSL.select(VISIT.ID).from(VISIT).where(VISIT.PATIENT_ID.`in`(patients.map { it.value })),
                ),
            ).returning(TESTING_WITHDRAWAL.VISIT_ID)
            .fetch { VisitId(it.visitId) }

    /** When the patient of each of [visits] withdrew; a visit whose patient didn't is left out. */
    fun openOn(visits: Collection<UUID>): Map<UUID, Instant> =
        if (visits.isEmpty()) {
            emptyMap()
        } else {
            dsl
                .select(TESTING_WITHDRAWAL.VISIT_ID, TESTING_WITHDRAWAL.WITHDRAWN_AT)
                .from(TESTING_WITHDRAWAL)
                .where(TESTING_WITHDRAWAL.VISIT_ID.`in`(visits), TESTING_WITHDRAWAL.ENDED_AT.isNull)
                .fetch()
                .associate { (visit, at) -> visit to at.toInstant() }
        }

    companion object {
        /** Whether the query's visit has a test that can still be cancelled: no signed report has carried it. */
        val hasCancellableTests: Condition =
            DSL.exists(
                DSL
                    .selectOne()
                    .from(ORDER_ITEM)
                    .where(
                        ORDER_ITEM.VISIT_ID.eq(VISIT.ID),
                        ORDER_ITEM.STATUS.ne(OrderItemStatus.CANCELLED.code),
                        ORDER_ITEM.REPORTED.isFalse,
                    ),
            )
    }
}
