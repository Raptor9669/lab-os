package com.labos.catalog.internal.db

import com.labos.catalog.internal.db.jooq.Tables.TEST_MAPPING
import com.labos.catalog.internal.db.jooq.tables.records.TestMappingRecord
import com.labos.catalog.internal.domain.MappingStatus
import com.labos.catalog.internal.domain.TestMapping
import com.labos.platform.TenantContext
import com.labos.platform.atUtc
import org.jooq.DSLContext
import org.jooq.impl.DSL
import org.springframework.stereotype.Repository
import java.time.Instant
import java.util.UUID

/** The current lab's tests and their mappings. Row-level security limits every query to that lab. */
@Repository
internal class TestMappingRepository(
    private val dsl: DSLContext,
) {
    fun find(id: UUID): TestMapping? = dsl.selectFrom(TEST_MAPPING).where(TEST_MAPPING.ID.eq(id)).fetchOne(::toMapping)

    /** The lab's tests with these codes, by code. */
    fun findByCodes(codes: Collection<String>): Map<String, TestMapping> =
        dsl
            .selectFrom(TEST_MAPPING)
            .where(TEST_MAPPING.LAB_CODE.`in`(codes))
            .fetch(::toMapping)
            .associateBy { it.labCode }

    /** The lab's tests after [afterCode], by code, optionally with only one [status]. */
    fun page(
        status: MappingStatus?,
        afterCode: String?,
        limit: Int,
    ): List<TestMapping> =
        dsl
            .selectFrom(TEST_MAPPING)
            .where(status?.let { TEST_MAPPING.STATUS.eq(it.code) } ?: DSL.noCondition())
            .and(afterCode?.let { TEST_MAPPING.LAB_CODE.gt(it) } ?: DSL.noCondition())
            .orderBy(TEST_MAPPING.LAB_CODE)
            .limit(limit)
            .fetch(::toMapping)

    /** How many of the lab's tests are in each status. */
    fun counts(): Map<MappingStatus, Int> {
        val found =
            dsl
                .select(TEST_MAPPING.STATUS, DSL.count())
                .from(TEST_MAPPING)
                .groupBy(TEST_MAPPING.STATUS)
                .fetch { (status, count) -> MappingStatus.fromCode(status) to count }
                .toMap()
        return MappingStatus.entries.associateWith { found[it] ?: 0 }
    }

    fun insert(
        mapping: TestMapping,
        at: Instant,
        by: UUID?,
    ) {
        dsl
            .insertInto(TEST_MAPPING)
            .set(TEST_MAPPING.ID, mapping.id)
            .set(TEST_MAPPING.TENANT_ID, TenantContext.current().value)
            .set(TEST_MAPPING.LAB_CODE, mapping.labCode)
            .set(TEST_MAPPING.LAB_NAME, mapping.labName)
            .set(state(mapping))
            .set(TEST_MAPPING.VERSION, mapping.version)
            .set(TEST_MAPPING.CREATED_AT, at.atUtc())
            .set(TEST_MAPPING.CREATED_BY, by)
            .set(TEST_MAPPING.UPDATED_AT, at.atUtc())
            .set(TEST_MAPPING.UPDATED_BY, by)
            .execute()
    }

    /**
     * Stores [mapping] as the next version of the one at [mapping]'s version. False when someone
     * changed it meanwhile, so nothing was stored.
     */
    fun update(
        mapping: TestMapping,
        at: Instant,
        by: UUID?,
    ): Boolean =
        dsl
            .update(TEST_MAPPING)
            .set(TEST_MAPPING.LAB_NAME, mapping.labName)
            .set(state(mapping))
            .set(TEST_MAPPING.VERSION, mapping.version + 1)
            .set(TEST_MAPPING.UPDATED_AT, at.atUtc())
            .set(TEST_MAPPING.UPDATED_BY, by)
            .where(TEST_MAPPING.ID.eq(mapping.id))
            .and(TEST_MAPPING.VERSION.eq(mapping.version))
            .execute() == 1

    private fun state(mapping: TestMapping): Map<*, *> =
        mapOf(
            TEST_MAPPING.STATUS to mapping.status.code,
            TEST_MAPPING.BASE_TEST_CODE to mapping.baseTestCode,
            TEST_MAPPING.SUGGESTED to mapping.suggested,
            TEST_MAPPING.PROPOSED_BY to mapping.proposedBy,
            TEST_MAPPING.PROPOSED_AT to mapping.proposedAt?.atUtc(),
            TEST_MAPPING.REVIEWED_BY to mapping.reviewedBy,
            TEST_MAPPING.REVIEWED_AT to mapping.reviewedAt?.atUtc(),
            TEST_MAPPING.REVIEW_NOTE to mapping.reviewNote,
        )

    private fun toMapping(record: TestMappingRecord): TestMapping =
        TestMapping(
            id = record.id,
            labCode = record.labCode,
            labName = record.labName,
            status = MappingStatus.fromCode(record.status),
            baseTestCode = record.baseTestCode,
            suggested = record.suggested,
            proposedBy = record.proposedBy,
            proposedAt = record.proposedAt?.toInstant(),
            reviewedBy = record.reviewedBy,
            reviewedAt = record.reviewedAt?.toInstant(),
            reviewNote = record.reviewNote,
            version = record.version,
        )
}
