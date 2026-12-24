package com.labos.instruments.internal.db

import com.labos.catalog.TestId
import com.labos.instruments.AnalyzerId
import com.labos.instruments.internal.db.jooq.Tables.ANALYZER
import com.labos.instruments.internal.db.jooq.Tables.INTERFACE_VALIDATION
import com.labos.instruments.internal.db.jooq.Tables.TEST_MAPPING
import com.labos.instruments.internal.db.jooq.tables.records.AnalyzerRecord
import com.labos.instruments.internal.db.jooq.tables.records.TestMappingRecord
import com.labos.instruments.internal.domain.Analyzer
import com.labos.instruments.internal.domain.AnalyzerSettings
import com.labos.instruments.internal.domain.AnalyzerStatus
import com.labos.instruments.internal.domain.LinkMode
import com.labos.instruments.internal.domain.MappedCode
import com.labos.instruments.internal.domain.MappingStatus
import com.labos.instruments.internal.domain.TestMapping
import com.labos.platform.DeviceId
import com.labos.platform.SiteId
import com.labos.platform.TenantContext
import com.labos.platform.UserId
import com.labos.platform.atUtc
import org.jooq.Condition
import org.jooq.DSLContext
import org.jooq.impl.DSL
import org.springframework.stereotype.Repository
import java.time.Instant
import java.util.UUID

/** The mappings of analyzers' codes to the lab's tests (REQ-INST-006). */
@Repository
internal class AnalyzerMappingRepository(
    private val dsl: DSLContext,
) {
    fun insert(
        mapping: TestMapping,
        by: UserId,
    ) {
        dsl
            .insertInto(TEST_MAPPING)
            .set(TEST_MAPPING.ID, mapping.id)
            .set(TEST_MAPPING.TENANT_ID, TenantContext.current().value)
            .set(TEST_MAPPING.ANALYZER_ID, mapping.analyzerId.value)
            .set(TEST_MAPPING.CODE, mapping.code)
            .set(TEST_MAPPING.TEST_ID, mapping.testId.value)
            .set(TEST_MAPPING.PARAMETER_CODE, mapping.parameterCode)
            .set(TEST_MAPPING.UNIT_WHEN_NONE, mapping.unitWhenNone)
            .set(TEST_MAPPING.UNIT, mapping.unit)
            .set(TEST_MAPPING.UNIT_SPELLINGS, mapping.unitSpellings.toTypedArray())
            .set(TEST_MAPPING.STATUS, mapping.status.code)
            .set(TEST_MAPPING.CREATED_AT, mapping.createdAt.atUtc())
            .set(TEST_MAPPING.CREATED_BY, by.value)
            .set(TEST_MAPPING.VERSION, mapping.version)
            .execute()
    }

    fun lockAndFind(id: UUID): TestMapping? = dsl.selectFrom(TEST_MAPPING).where(TEST_MAPPING.ID.eq(id)).forUpdate().fetchOne(::toMapping)

    /** Approves [id], as its next version. */
    fun approve(
        id: UUID,
        at: Instant,
        by: UserId,
    ) {
        dsl
            .update(TEST_MAPPING)
            .set(TEST_MAPPING.STATUS, MappingStatus.APPROVED.code)
            .set(TEST_MAPPING.APPROVED_AT, at.atUtc())
            .set(TEST_MAPPING.APPROVED_BY, by.value)
            .set(TEST_MAPPING.VERSION, TEST_MAPPING.VERSION.plus(1))
            .where(TEST_MAPPING.ID.eq(id))
            .execute()
    }

    /** Retires [id], as its next version. */
    fun retire(
        id: UUID,
        at: Instant,
        by: UserId,
    ) {
        dsl
            .update(TEST_MAPPING)
            .set(TEST_MAPPING.STATUS, MappingStatus.RETIRED.code)
            .set(TEST_MAPPING.RETIRED_AT, at.atUtc())
            .set(TEST_MAPPING.RETIRED_BY, by.value)
            .set(TEST_MAPPING.VERSION, TEST_MAPPING.VERSION.plus(1))
            .where(TEST_MAPPING.ID.eq(id))
            .execute()
    }

    /** Every mapping of [analyzer], retired ones last, by code. */
    fun of(analyzer: AnalyzerId): List<TestMapping> =
        dsl
            .selectFrom(TEST_MAPPING)
            .where(TEST_MAPPING.ANALYZER_ID.eq(analyzer.value))
            .orderBy(TEST_MAPPING.STATUS.eq(MappingStatus.RETIRED.code), TEST_MAPPING.CODE, TEST_MAPPING.CREATED_AT)
            .fetch(::toMapping)

    /** The approved mappings of each of [analyzers]. */
    fun approved(analyzers: Collection<AnalyzerId>): Map<AnalyzerId, List<MappedCode>> =
        dsl
            .selectFrom(TEST_MAPPING)
            .where(TEST_MAPPING.ANALYZER_ID.`in`(analyzers.map { it.value }), TEST_MAPPING.STATUS.eq(MappingStatus.APPROVED.code))
            .orderBy(TEST_MAPPING.CODE, TEST_MAPPING.APPROVED_AT, TEST_MAPPING.ID)
            .fetch()
            .groupBy(
                { AnalyzerId(it.analyzerId) },
                {
                    MappedCode(it.id, it.code, TestId(it.testId), it.parameterCode, it.unit, it.unitSpellings.filterNotNull())
                },
            )

    /** Whether [code] of [analyzer] is mapped to [test] already. */
    fun codeTaken(
        analyzer: AnalyzerId,
        code: String,
        test: TestId,
    ): Boolean =
        dsl.fetchExists(
            TEST_MAPPING,
            TEST_MAPPING.ANALYZER_ID.eq(analyzer.value),
            TEST_MAPPING.CODE.eq(code),
            TEST_MAPPING.TEST_ID.eq(test.value),
            TEST_MAPPING.STATUS.ne(MappingStatus.RETIRED.code),
        )

    private fun toMapping(record: TestMappingRecord): TestMapping =
        TestMapping(
            id = record.id,
            analyzerId = AnalyzerId(record.analyzerId),
            code = record.code,
            testId = TestId(record.testId),
            parameterCode = record.parameterCode,
            unitWhenNone = record.unitWhenNone,
            unit = record.unit,
            unitSpellings = record.unitSpellings.filterNotNull(),
            status = MappingStatus.fromCode(record.status),
            createdAt = record.createdAt.toInstant(),
            approvedAt = record.approvedAt?.toInstant(),
            retiredAt = record.retiredAt?.toInstant(),
            version = record.version,
        )
}
