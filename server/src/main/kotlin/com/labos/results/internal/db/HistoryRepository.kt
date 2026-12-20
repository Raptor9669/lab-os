package com.labos.results.internal.db

import com.labos.catalog.TestId
import com.labos.identity.PatientId
import com.labos.platform.Ids
import com.labos.platform.TenantContext
import com.labos.platform.UserId
import com.labos.platform.atUtc
import com.labos.results.internal.db.jooq.Tables.HISTORY_IMPORT
import com.labos.results.internal.db.jooq.Tables.MIGRATED_RESULT
import com.labos.results.internal.db.jooq.tables.records.MigratedResultRecord
import com.labos.results.internal.domain.Flag
import com.labos.results.internal.domain.HistoryImport
import com.labos.results.internal.domain.MigratedKey
import com.labos.results.internal.domain.MigratedValue
import com.labos.results.internal.domain.PreviousValue
import com.labos.results.internal.domain.ResultRules
import org.jooq.DSLContext
import org.jooq.impl.DSL
import org.springframework.stereotype.Repository
import java.time.Instant
import java.util.UUID

/** A migrated result as read back, with its ID (ADR-093). */
internal data class StoredMigratedValue(
    val id: UUID,
    val value: MigratedValue,
)

/** The lab's earlier results and their imports (ADR-093). Migrated results are only ever added. */
@Repository
internal class HistoryRepository(
    private val dsl: DSLContext,
) {
    /** Of [keys], those the lab has imported already. */
    fun known(keys: Collection<MigratedKey>): Set<MigratedKey> {
        if (keys.isEmpty()) return emptySet()
        val wanted = keys.toSet()
        return dsl
            .select(MIGRATED_RESULT.SOURCE_REFERENCE, MIGRATED_RESULT.TEST_ID, MIGRATED_RESULT.PARAMETER_CODE)
            .from(MIGRATED_RESULT)
            .where(MIGRATED_RESULT.SOURCE_REFERENCE.eq(DSL.any(*wanted.map { it.sourceReference }.distinct().toTypedArray())))
            .fetch { (source, test, parameter) -> MigratedKey(source, TestId(test), parameter) }
            .filterTo(HashSet()) { it in wanted }
    }

    /** Records an import of [rows], [added] of them new, and adds [values] as its migrated results. */
    fun insert(
        import: HistoryImport,
        values: List<MigratedValue>,
    ) {
        val tenant = TenantContext.current().value
        dsl
            .insertInto(HISTORY_IMPORT)
            .set(HISTORY_IMPORT.ID, import.id)
            .set(HISTORY_IMPORT.TENANT_ID, tenant)
            .set(HISTORY_IMPORT.ROWS, import.rows)
            .set(HISTORY_IMPORT.ADDED, import.added)
            .set(HISTORY_IMPORT.KNOWN, import.known)
            .set(HISTORY_IMPORT.IMPORTED_AT, import.importedAt.atUtc())
            .set(HISTORY_IMPORT.IMPORTED_BY, import.importedBy.value)
            .execute()
        values.chunked(BATCH).forEach { batch ->
            dsl
                .batchInsert(
                    batch.map { value ->
                        dsl.newRecord(MIGRATED_RESULT).apply {
                            id = Ids.new()
                            tenantId = tenant
                            importId = import.id
                            patientId = value.patientId.value
                            testId = value.testId.value
                            parameterCode = value.parameterCode
                            sourceReference = value.sourceReference
                            collectedAt = value.collectedAt.atUtc()
                            reportedValue = value.reported
                            unit = value.unit
                            flag = value.flag?.code
                            rangeLow = value.rangeLow
                            rangeHigh = value.rangeHigh
                        }
                    },
                ).execute()
        }
    }

    /** The latest [limit] imports, the latest first. */
    fun latestImports(limit: Int): List<HistoryImport> =
        dsl
            .selectFrom(HISTORY_IMPORT)
            .orderBy(HISTORY_IMPORT.IMPORTED_AT.desc(), HISTORY_IMPORT.ID)
            .limit(limit)
            .fetch {
                HistoryImport(it.id, it.rows, it.added, it.known, it.importedAt.toInstant(), UserId(it.importedBy))
            }

    /**
     * The latest migrated value of [parameterCode] of [test] in [unit] on any of [patients], one
     * person's records, collected from [from] to [to], that is a plain number; null when there is
     * none (ADR-070, ADR-093).
     */
    fun lastNumber(
        patients: Set<PatientId>,
        test: TestId,
        parameterCode: String,
        unit: String,
        from: Instant,
        to: Instant,
    ): PreviousValue? =
        dsl
            .select(MIGRATED_RESULT.ID, MIGRATED_RESULT.COLLECTED_AT, MIGRATED_RESULT.REPORTED_VALUE)
            .from(MIGRATED_RESULT)
            .where(
                MIGRATED_RESULT.PATIENT_ID.`in`(patients.map { it.value }),
                MIGRATED_RESULT.TEST_ID.eq(test.value),
                MIGRATED_RESULT.PARAMETER_CODE.eq(parameterCode),
                MIGRATED_RESULT.UNIT.eq(unit),
                MIGRATED_RESULT.COLLECTED_AT.between(from.atUtc(), to.atUtc()),
            ).orderBy(MIGRATED_RESULT.COLLECTED_AT.desc(), MIGRATED_RESULT.ID)
            .limit(1)
            .fetchOne()
            ?.let { (id, collectedAt, reported) ->
                ResultRules.plainNumber(reported)?.let { PreviousValue(it, id, collectedAt.toInstant(), migrated = true) }
            }

    /**
     * Any of [patients]' migrated results of [test] collected before [before], grouped by source
     * reference: the latest [limit] of them, the latest first (ADR-075, ADR-093).
     */
    fun earlier(
        patients: Set<PatientId>,
        test: TestId,
        before: Instant,
        limit: Int,
    ): List<List<StoredMigratedValue>> {
        val ofTest =
            DSL.and(
                MIGRATED_RESULT.PATIENT_ID.eq(DSL.any(*patients.map { it.value }.toTypedArray())),
                MIGRATED_RESULT.TEST_ID.eq(test.value),
                MIGRATED_RESULT.COLLECTED_AT.lt(before.atUtc()),
            )
        val latest = DSL.max(MIGRATED_RESULT.COLLECTED_AT)
        val sources =
            dsl
                .select(MIGRATED_RESULT.SOURCE_REFERENCE)
                .from(MIGRATED_RESULT)
                .where(ofTest)
                .groupBy(MIGRATED_RESULT.SOURCE_REFERENCE)
                .orderBy(latest.desc(), MIGRATED_RESULT.SOURCE_REFERENCE)
                .limit(limit)
                .fetch(MIGRATED_RESULT.SOURCE_REFERENCE)
        if (sources.isEmpty()) return emptyList()
        val values =
            dsl
                .selectFrom(MIGRATED_RESULT)
                .where(ofTest, MIGRATED_RESULT.SOURCE_REFERENCE.`in`(sources))
                .fetch(::toStored)
                .groupBy { it.value.sourceReference }
        return sources.mapNotNull(values::get)
    }

    private fun toStored(record: MigratedResultRecord): StoredMigratedValue =
        StoredMigratedValue(
            id = record.id,
            value =
                MigratedValue(
                    patientId = PatientId(record.patientId),
                    testId = TestId(record.testId),
                    parameterCode = record.parameterCode,
                    sourceReference = record.sourceReference,
                    collectedAt = record.collectedAt.toInstant(),
                    reported = record.reportedValue,
                    unit = record.unit,
                    flag = record.flag?.let { code -> Flag.entries.first { it.code == code } },
                    rangeLow = record.rangeLow,
                    rangeHigh = record.rangeHigh,
                ),
        )

    private companion object {
        const val BATCH = 1_000
    }
}
