package com.labos.instruments.internal.db

import com.labos.catalog.TestId
import com.labos.catalog.TestVersionId
import com.labos.instruments.internal.db.jooq.Tables.ACCEPTED_SAMPLE
import com.labos.instruments.internal.db.jooq.Tables.ACCEPTED_TEST
import com.labos.instruments.internal.domain.AcceptedSample
import com.labos.instruments.internal.domain.AcceptedTest
import com.labos.orders.OrderItemId
import com.labos.platform.SiteId
import com.labos.platform.TenantContext
import com.labos.platform.atUtc
import com.labos.specimen.SpecimenId
import org.jooq.Condition
import org.jooq.DSLContext
import org.springframework.stereotype.Repository
import java.time.Instant
import java.util.UUID

/** The samples the lab accepted, with their tests: what order caches and results are matched with. */
@Repository
internal class AcceptedSampleRepository(
    private val dsl: DSLContext,
) {
    /**
     * Records [sample], once: false when it was already recorded. A test belongs to the latest
     * accepted of the samples that carry it, since an aliquot is accepted after the sample it is
     * poured from (ADR-065): this sample takes those of its tests an earlier one has, and leaves
     * those a later one has. So the samples come out the same in whatever order they are heard of.
     */
    fun insert(
        sample: AcceptedSample,
        visitId: UUID,
    ): Boolean {
        if (!insertSample(sample, visitId)) return false
        val items = sample.tests.map { it.orderItemId.value }
        val holders =
            dsl
                .select(ACCEPTED_TEST.ORDER_ITEM_ID, ACCEPTED_SAMPLE.ACCEPTED_AT)
                .from(ACCEPTED_TEST)
                .join(ACCEPTED_SAMPLE)
                .on(ACCEPTED_SAMPLE.TENANT_ID.eq(ACCEPTED_TEST.TENANT_ID), ACCEPTED_SAMPLE.SPECIMEN_ID.eq(ACCEPTED_TEST.SPECIMEN_ID))
                .where(ACCEPTED_TEST.ORDER_ITEM_ID.`in`(items), ACCEPTED_TEST.SPECIMEN_ID.ne(sample.specimenId.value))
                .fetchMap({ it.value1() }, { it.value2().toInstant() })
        val earlier = holders.filterValues { it.isBefore(sample.acceptedAt) }.keys
        if (earlier.isNotEmpty()) {
            dsl
                .update(ACCEPTED_TEST)
                .set(ACCEPTED_TEST.SPECIMEN_ID, sample.specimenId.value)
                .where(ACCEPTED_TEST.ORDER_ITEM_ID.`in`(earlier), ACCEPTED_TEST.SPECIMEN_ID.ne(sample.specimenId.value))
                .execute()
        }
        insertTests(sample.specimenId, sample.tests.filterNot { it.orderItemId.value in holders })
        return true
    }

    /** Adds those of [tests] no sample has yet to [specimen], which is recorded; false when they all have one (ADR-112). */
    fun addTests(
        specimen: SpecimenId,
        tests: List<AcceptedTest>,
    ): Boolean {
        val held =
            dsl
                .select(ACCEPTED_TEST.ORDER_ITEM_ID)
                .from(ACCEPTED_TEST)
                .where(ACCEPTED_TEST.ORDER_ITEM_ID.`in`(tests.map { it.orderItemId.value }))
                .fetchSet(ACCEPTED_TEST.ORDER_ITEM_ID)
        val added = tests.filterNot { it.orderItemId.value in held }
        insertTests(specimen, added)
        return added.isNotEmpty()
    }

    /** Marks the tests [items] as dropped at [at], and says which samples had one (ADR-144). */
    fun dropTests(
        items: Collection<OrderItemId>,
        at: Instant,
    ): Set<SpecimenId> = drop(ACCEPTED_TEST.ORDER_ITEM_ID.`in`(items.map { it.value }), at)

    /** Marks every test of the sample [specimen] as dropped at [at], and says whether it had one (ADR-144). */
    fun dropSample(
        specimen: SpecimenId,
        at: Instant,
    ): Boolean = drop(ACCEPTED_TEST.SPECIMEN_ID.eq(specimen.value), at).isNotEmpty()

    private fun drop(
        tests: Condition,
        at: Instant,
    ): Set<SpecimenId> =
        dsl
            .update(ACCEPTED_TEST)
            .set(ACCEPTED_TEST.DROPPED_AT, at.atUtc())
            .where(tests, ACCEPTED_TEST.DROPPED_AT.isNull)
            .returning(ACCEPTED_TEST.SPECIMEN_ID)
            .fetchSet(ACCEPTED_TEST.SPECIMEN_ID)
            .mapTo(mutableSetOf(), ::SpecimenId)

    /** The accepted sample [specimen], or null when it is still to be heard of. */
    fun find(specimen: SpecimenId): AcceptedSample? = where(ACCEPTED_SAMPLE.SPECIMEN_ID.eq(specimen.value)).singleOrNull()

    private fun insertSample(
        sample: AcceptedSample,
        visitId: UUID,
    ): Boolean =

        dsl
            .insertInto(ACCEPTED_SAMPLE)
            .set(ACCEPTED_SAMPLE.SPECIMEN_ID, sample.specimenId.value)
            .set(ACCEPTED_SAMPLE.TENANT_ID, TenantContext.current().value)
            .set(ACCEPTED_SAMPLE.SAMPLE_ID, sample.sampleId)
            .set(ACCEPTED_SAMPLE.SITE_ID, sample.siteId.value)
            .set(ACCEPTED_SAMPLE.VISIT_ID, visitId)
            .set(ACCEPTED_SAMPLE.ACCEPTED_AT, sample.acceptedAt.atUtc())
            .onConflictDoNothing()
            .execute() == 1

    private fun insertTests(
        specimen: SpecimenId,
        tests: List<AcceptedTest>,
    ) {
        if (tests.isEmpty()) return
        val rows =
            tests.map { test ->
                dsl.newRecord(ACCEPTED_TEST).apply {
                    tenantId = TenantContext.current().value
                    specimenId = specimen.value
                    orderItemId = test.orderItemId.value
                    testVersionId = test.testVersionId.value
                    testId = test.testId.value
                    parameters = test.parameters.toTypedArray()
                }
            }
        dsl.batchInsert(rows).execute()
    }

    /** The accepted samples with [sampleIds], by sample ID: those the lab doesn't know are missing. */
    fun find(sampleIds: Collection<String>): Map<String, AcceptedSample> =
        if (sampleIds.isEmpty()) emptyMap() else where(ACCEPTED_SAMPLE.SAMPLE_ID.`in`(sampleIds)).associateBy { it.sampleId }

    /** The samples accepted at [site] since [since], oldest first. */
    fun acceptedSince(
        site: SiteId,
        since: Instant,
    ): List<AcceptedSample> = where(ACCEPTED_SAMPLE.SITE_ID.eq(site.value), ACCEPTED_SAMPLE.ACCEPTED_AT.gt(since.atUtc()))

    private fun where(vararg conditions: Condition): List<AcceptedSample> {
        val samples =
            dsl
                .selectFrom(ACCEPTED_SAMPLE)
                .where(*conditions)
                .orderBy(ACCEPTED_SAMPLE.ACCEPTED_AT, ACCEPTED_SAMPLE.SPECIMEN_ID)
                .fetch()
        if (samples.isEmpty()) return emptyList()
        // Joined on the same conditions, not listed by ID: a site may have accepted thousands.
        val tests =
            dsl
                .select(ACCEPTED_TEST.asterisk())
                .from(ACCEPTED_TEST)
                .join(ACCEPTED_SAMPLE)
                .on(ACCEPTED_SAMPLE.TENANT_ID.eq(ACCEPTED_TEST.TENANT_ID), ACCEPTED_SAMPLE.SPECIMEN_ID.eq(ACCEPTED_TEST.SPECIMEN_ID))
                .where(*conditions)
                .orderBy(ACCEPTED_TEST.ORDER_ITEM_ID)
                .fetchInto(ACCEPTED_TEST)
                .groupBy({ it.specimenId }) { test ->
                    AcceptedTest(
                        orderItemId = OrderItemId(test.orderItemId),
                        testVersionId = TestVersionId(test.testVersionId),
                        testId = TestId(test.testId),
                        parameters = test.parameters.filterNotNull(),
                        dropped = test.droppedAt != null,
                    )
                }
        return samples.map { sample ->
            AcceptedSample(
                specimenId = SpecimenId(sample.specimenId),
                sampleId = sample.sampleId,
                siteId = SiteId(sample.siteId),
                acceptedAt = sample.acceptedAt.toInstant(),
                tests = tests[sample.specimenId].orEmpty(),
            )
        }
    }
}
