package com.labos.results.internal.db

import com.labos.catalog.TestId
import com.labos.orders.OrderItemId
import com.labos.orders.VisitId
import com.labos.platform.SiteId
import com.labos.platform.TenantContext
import com.labos.platform.UserId
import com.labos.platform.atUtc
import com.labos.results.TestResultId
import com.labos.results.internal.db.jooq.Tables.REFLEX_ORDER
import com.labos.results.internal.db.jooq.tables.records.ReflexOrderRecord
import com.labos.results.internal.domain.ReflexOrder
import com.labos.results.internal.domain.ReflexOrderId
import com.labos.results.internal.domain.ReflexStatus
import org.jooq.DSLContext
import org.springframework.stereotype.Repository

/** The current lab's reflex tests: those waiting for a decision, and what was decided (ADR-112). */
@Repository
internal class ReflexOrderRepository(
    private val dsl: DSLContext,
) {
    /** Records [reflex]; false when its visit already waits on a decision about the test. */
    fun propose(reflex: ReflexOrder): Boolean =
        dsl
            .insertInto(REFLEX_ORDER)
            .set(REFLEX_ORDER.ID, reflex.id.value)
            .set(REFLEX_ORDER.TENANT_ID, TenantContext.current().value)
            .set(REFLEX_ORDER.TEST_RESULT_ID, reflex.testResultId.value)
            .set(REFLEX_ORDER.RESULT_ID, reflex.resultId)
            .set(REFLEX_ORDER.REVISION, reflex.revision)
            .set(REFLEX_ORDER.SITE_ID, reflex.siteId.value)
            .set(REFLEX_ORDER.VISIT_ID, reflex.visitId.value)
            .set(REFLEX_ORDER.PARAMETER_CODE, reflex.parameterCode)
            .set(REFLEX_ORDER.TEST_ID, reflex.testId.value)
            .set(REFLEX_ORDER.STATUS, reflex.status.code)
            .set(REFLEX_ORDER.PROPOSED_AT, reflex.proposedAt.atUtc())
            .set(REFLEX_ORDER.VERSION, reflex.version)
            .onConflictDoNothing()
            .execute() == 1

    /** Reflex test [id], held until the transaction ends. */
    fun lockAndFind(id: ReflexOrderId): ReflexOrder? =
        dsl
            .selectFrom(REFLEX_ORDER)
            .where(REFLEX_ORDER.ID.eq(id.value))
            .forUpdate()
            .fetchOne()
            ?.let(::toReflex)

    /** Those of the validated [tests] that still wait for a decision, held until the transaction ends. */
    fun lockWaitingOf(tests: Collection<TestResultId>): List<ReflexOrder> =
        if (tests.isEmpty()) {
            emptyList()
        } else {
            dsl
                .selectFrom(REFLEX_ORDER)
                .where(REFLEX_ORDER.TEST_RESULT_ID.`in`(tests.map { it.value }), REFLEX_ORDER.STATUS.eq(ReflexStatus.PROPOSED.code))
                .orderBy(REFLEX_ORDER.ID)
                .forUpdate()
                .fetch()
                .map(::toReflex)
        }

    /** The oldest waiting at [sites], only [visit]'s when given; at most [limit]. */
    fun waiting(
        sites: Collection<SiteId>,
        visit: VisitId?,
        limit: Int,
    ): List<ReflexOrder> =
        dsl
            .selectFrom(REFLEX_ORDER)
            .where(REFLEX_ORDER.STATUS.eq(ReflexStatus.PROPOSED.code), REFLEX_ORDER.SITE_ID.`in`(sites.map { it.value }))
            .apply { if (visit != null) and(REFLEX_ORDER.VISIT_ID.eq(visit.value)) }
            .orderBy(REFLEX_ORDER.PROPOSED_AT, REFLEX_ORDER.ID)
            .limit(limit)
            .fetch()
            .map(::toReflex)

    /** Records what was decided of [reflex], whose row the caller holds. */
    fun decide(reflex: ReflexOrder) {
        dsl
            .update(REFLEX_ORDER)
            .set(REFLEX_ORDER.STATUS, reflex.status.code)
            .set(REFLEX_ORDER.DECIDED_AT, checkNotNull(reflex.decidedAt).atUtc())
            .set(REFLEX_ORDER.DECIDED_BY, reflex.decidedBy?.value)
            .set(REFLEX_ORDER.NOTE, reflex.note)
            .set(REFLEX_ORDER.ORDER_ITEM_ID, reflex.orderItemId?.value)
            .set(REFLEX_ORDER.VERSION, reflex.version)
            .where(REFLEX_ORDER.ID.eq(reflex.id.value), REFLEX_ORDER.STATUS.eq(ReflexStatus.PROPOSED.code))
            .execute()
            .also { check(it == 1) { "Only a waiting reflex test is decided" } }
    }

    private fun toReflex(record: ReflexOrderRecord): ReflexOrder =
        ReflexOrder(
            id = ReflexOrderId(record.id),
            testResultId = TestResultId(record.testResultId),
            resultId = record.resultId,
            revision = record.revision,
            siteId = SiteId(record.siteId),
            visitId = VisitId(record.visitId),
            parameterCode = record.parameterCode,
            testId = TestId(record.testId),
            status = ReflexStatus.fromCode(record.status),
            proposedAt = record.proposedAt.toInstant(),
            decidedAt = record.decidedAt?.toInstant(),
            decidedBy = record.decidedBy?.let(::UserId),
            note = record.note,
            orderItemId = record.orderItemId?.let(::OrderItemId),
            version = record.version,
        )
}
