package com.labos.results.internal.db

import com.labos.catalog.TestId
import com.labos.catalog.TestVersionId
import com.labos.identity.PatientId
import com.labos.identity.Sex
import com.labos.instruments.AnalyzerId
import com.labos.instruments.InstrumentResultId
import com.labos.orders.OrderItemId
import com.labos.orders.VisitId
import com.labos.platform.Ids
import com.labos.platform.SiteId
import com.labos.platform.TenantContext
import com.labos.platform.UserId
import com.labos.platform.atUtc
import com.labos.results.TestResultId
import com.labos.results.internal.db.jooq.Tables.LATE_VALUE
import com.labos.results.internal.db.jooq.Tables.RESULT
import com.labos.results.internal.db.jooq.Tables.RESULT_REVISION
import com.labos.results.internal.db.jooq.Tables.TEST_REOPENING
import com.labos.results.internal.db.jooq.Tables.TEST_RESULT
import com.labos.results.internal.db.jooq.tables.records.ResultRevisionRecord
import com.labos.results.internal.db.jooq.tables.records.TestResultRecord
import com.labos.results.internal.domain.AnalyzerSource
import com.labos.results.internal.domain.DeltaCheck
import com.labos.results.internal.domain.Evaluation
import com.labos.results.internal.domain.Flag
import com.labos.results.internal.domain.LateValue
import com.labos.results.internal.domain.NotMeasurable
import com.labos.results.internal.domain.ParameterResult
import com.labos.results.internal.domain.PatientBasis
import com.labos.results.internal.domain.PregnancyStage
import com.labos.results.internal.domain.RangeUsed
import com.labos.results.internal.domain.Revision
import com.labos.results.internal.domain.RevisionKind
import com.labos.results.internal.domain.TestReopening
import com.labos.results.internal.domain.TestResult
import com.labos.results.internal.domain.TestResultStatus
import com.labos.results.internal.domain.ValueSource
import com.labos.results.internal.domain.Withdrawal
import com.labos.specimen.SampleRemark
import com.labos.specimen.SpecimenId
import org.jooq.Condition
import org.jooq.DSLContext
import org.jooq.impl.DSL
import org.springframework.stereotype.Repository
import java.time.Instant
import java.util.UUID

/** A test result to make for an accepted sample's order item, with the codes of its version's parameters, in order. */
internal data class NewTestResult(
    val id: TestResultId,
    val orderItemId: OrderItemId,
    val specimenId: SpecimenId,
    val visitId: VisitId,
    val siteId: SiteId,
    val sampleId: String,
    val testVersionId: TestVersionId,
    val patient: PatientBasis,
    val collectedAt: Instant,
    val receivedAt: Instant,
    val acceptedAt: Instant,
    val parameters: List<String>,
    val patientId: PatientId,
    val testId: TestId,
    /** Whether the visit is urgent. */
    val urgent: Boolean = false,
    /** What was wrong with the sample when the lab accepted it (ADR-145). */
    val sampleRemarks: List<SampleRemark> = emptyList(),
)

/** The lab's test results, their parameters' results and every revision (ADR-044). */
@Repository
internal class TestResultRepository(
    private val dsl: DSLContext,
) {
    /** Makes [test] with a result for each parameter, unless its order item has one: false then. */
    fun insertNew(
        test: NewTestResult,
        at: Instant,
    ): Boolean {
        val tenant = TenantContext.current().value
        val inserted =
            dsl
                .insertInto(TEST_RESULT)
                .set(TEST_RESULT.ID, test.id.value)
                .set(TEST_RESULT.TENANT_ID, tenant)
                .set(TEST_RESULT.ORDER_ITEM_ID, test.orderItemId.value)
                .set(TEST_RESULT.SPECIMEN_ID, test.specimenId.value)
                .set(TEST_RESULT.VISIT_ID, test.visitId.value)
                .set(TEST_RESULT.SITE_ID, test.siteId.value)
                .set(TEST_RESULT.SAMPLE_ID, test.sampleId)
                .set(TEST_RESULT.TEST_VERSION_ID, test.testVersionId.value)
                .set(TEST_RESULT.PATIENT_SEX, test.patient.sex.code)
                .set(TEST_RESULT.AGE_DAYS, test.patient.ageDays)
                .set(TEST_RESULT.AGE_DAYS_FROM, test.patient.ageFromDays)
                .set(TEST_RESULT.AGE_DAYS_TO, test.patient.ageToDays)
                .set(TEST_RESULT.PREGNANCY, test.patient.pregnancy.code)
                .set(TEST_RESULT.COLLECTED_AT, test.collectedAt.atUtc())
                .set(TEST_RESULT.RECEIVED_AT, test.receivedAt.atUtc())
                .set(TEST_RESULT.ACCEPTED_AT, test.acceptedAt.atUtc())
                .set(TEST_RESULT.PATIENT_ID, test.patientId.value)
                .set(TEST_RESULT.TEST_ID, test.testId.value)
                .set(TEST_RESULT.URGENT, test.urgent)
                .set(TEST_RESULT.SAMPLE_REMARKS, test.sampleRemarks.map { it.code }.toTypedArray())
                .set(TEST_RESULT.STATUS, TestResultStatus.IN_PROCESS.code)
                .set(TEST_RESULT.CREATED_AT, at.atUtc())
                .set(TEST_RESULT.VERSION, 1)
                .onConflictDoNothing()
                .execute() == 1
        if (!inserted) return false
        val rows =
            test.parameters.mapIndexed { index, code ->
                dsl.newRecord(RESULT).apply {
                    id = Ids.new()
                    tenantId = tenant
                    testResultId = test.id.value
                    parameterCode = code
                    position = index
                    revision = 0
                }
            }
        dsl.batchInsert(rows).execute()
        return true
    }

    fun find(id: TestResultId): TestResult? = where(TEST_RESULT.ID.eq(id.value)).singleOrNull()

    /** Of [ids], the lab's test results, by ID. */
    fun findAll(ids: Collection<TestResultId>): Map<TestResultId, TestResult> =
        if (ids.isEmpty()) emptyMap() else where(TEST_RESULT.ID.`in`(ids.map { it.value })).associateBy { it.id }

    /** Every test result on [visit]. */
    fun findByVisit(visit: VisitId): List<TestResult> = where(TEST_RESULT.VISIT_ID.eq(visit.value))

    /** The test results on any of [sampleIds], in no particular order. */
    fun findBySamples(sampleIds: Collection<String>): List<TestResult> =
        if (sampleIds.isEmpty()) emptyList() else where(TEST_RESULT.SAMPLE_ID.eq(DSL.any(*sampleIds.toTypedArray())))

    /** [id], locked until the transaction ends, so its values and validation change one at a time. */
    fun lockAndFind(id: TestResultId): TestResult? = locked(TEST_RESULT.ID.eq(id.value))

    /** The test result of [orderItem], locked until the transaction ends. */
    fun lockAndFindByOrderItem(orderItem: OrderItemId): TestResult? = locked(TEST_RESULT.ORDER_ITEM_ID.eq(orderItem.value).and(IN_USE))

    /** Of [ids], the lab's test results, locked until the transaction ends, by ID. */
    fun lockAndFindAll(ids: Collection<TestResultId>): Map<TestResultId, TestResult> {
        if (ids.isEmpty()) return emptyMap()
        val records =
            dsl
                .selectFrom(TEST_RESULT)
                .where(TEST_RESULT.ID.`in`(ids.map { it.value }))
                .orderBy(TEST_RESULT.ID)
                .forUpdate()
                .fetch()
        return withParameters(records).associateBy { it.id }
    }

    /**
     * Moves the test results of [items] to [specimen], with [sampleId], accepted at [acceptedAt]: the
     * aliquot they were poured into. A test held by a tube accepted later stays with it, as that
     * tube was poured from this one (ADR-065).
     */
    fun moveToSpecimen(
        items: Collection<OrderItemId>,
        specimen: SpecimenId,
        sampleId: String,
        acceptedAt: Instant,
    ) {
        if (items.isEmpty()) return
        dsl
            .update(TEST_RESULT)
            .set(TEST_RESULT.SPECIMEN_ID, specimen.value)
            .set(TEST_RESULT.SAMPLE_ID, sampleId)
            .set(TEST_RESULT.ACCEPTED_AT, acceptedAt.atUtc())
            .where(TEST_RESULT.ORDER_ITEM_ID.`in`(items.map { it.value }), TEST_RESULT.ACCEPTED_AT.lt(acceptedAt.atUtc()), IN_USE)
            .execute()
    }

    /** Whether [specimen] has its test results already. */
    fun hasSpecimen(specimen: SpecimenId): Boolean = dsl.fetchExists(TEST_RESULT, TEST_RESULT.SPECIMEN_ID.eq(specimen.value))

    /** Whether the value of [instrumentResult] is already a revision that stands. */
    fun hasRevision(instrumentResult: InstrumentResultId): Boolean =
        dsl.fetchExists(
            RESULT_REVISION,
            RESULT_REVISION.INSTRUMENT_RESULT_ID.eq(instrumentResult.value),
            RESULT_REVISION.WITHDRAWN_AT.isNull,
        )

    /** The test results in [statuses] at [sites], those of urgent visits first, then oldest accepted first, at most [limit]. */
    fun withStatus(
        statuses: Collection<TestResultStatus>,
        sites: Collection<SiteId>,
        limit: Int,
        sampleId: String? = null,
        versions: Collection<TestVersionId>? = null,
    ): List<TestResult> =
        withParameters(
            dsl
                .selectFrom(TEST_RESULT)
                .where(
                    TEST_RESULT.STATUS.`in`(statuses.map { it.code }),
                    TEST_RESULT.SITE_ID.`in`(sites.map { it.value }),
                    sampleId?.let(TEST_RESULT.SAMPLE_ID::eq) ?: DSL.noCondition(),
                    versions?.let { TEST_RESULT.TEST_VERSION_ID.`in`(it.map(TestVersionId::value)) } ?: DSL.noCondition(),
                )
                .orderBy(TEST_RESULT.URGENT.desc(), TEST_RESULT.ACCEPTED_AT, TEST_RESULT.ID)
                .limit(limit)
                .fetch(),
        )

    /** The test versions of the test results in [statuses] at [sites]. */
    fun versionsWithStatus(
        statuses: Collection<TestResultStatus>,
        sites: Collection<SiteId>,
    ): Set<TestVersionId> =
        dsl
            .selectDistinct(TEST_RESULT.TEST_VERSION_ID)
            .from(TEST_RESULT)
            .where(TEST_RESULT.STATUS.`in`(statuses.map { it.code }), TEST_RESULT.SITE_ID.`in`(sites.map { it.value }))
            .fetchSet { TestVersionId(it.value1()) }

    /** Adds [revision] to [result] and makes it the result's value. */
    fun addRevision(
        result: UUID,
        revision: Revision,
    ) {
        dsl
            .insertInto(RESULT_REVISION)
            .set(RESULT_REVISION.TENANT_ID, TenantContext.current().value)
            .set(RESULT_REVISION.RESULT_ID, result)
            .set(RESULT_REVISION.NUMBER, revision.number)
            .set(RESULT_REVISION.VALUE, revision.value)
            .set(RESULT_REVISION.REPORTED_VALUE, revision.evaluation.reported)
            .set(RESULT_REVISION.UNIT, revision.evaluation.unit)
            .set(RESULT_REVISION.FLAG, revision.evaluation.flag?.code)
            .set(RESULT_REVISION.RANGE_LOW, revision.evaluation.range?.low)
            .set(RESULT_REVISION.RANGE_HIGH, revision.evaluation.range?.high)
            .set(RESULT_REVISION.RANGE_CRITICAL_LOW, revision.evaluation.range?.criticalLow)
            .set(RESULT_REVISION.RANGE_CRITICAL_HIGH, revision.evaluation.range?.criticalHigh)
            .set(RESULT_REVISION.SOURCE, revision.source.code)
            .set(RESULT_REVISION.INSTRUMENT_RESULT_ID, revision.analyzer?.instrumentResultId?.value)
            .set(RESULT_REVISION.ANALYZER_ID, revision.analyzer?.analyzerId?.value)
            .set(RESULT_REVISION.ANALYZER_UNITS, revision.analyzer?.units)
            .set(RESULT_REVISION.ANALYZER_FLAGS, revision.analyzer?.flags)
            .set(RESULT_REVISION.ANALYZER_STATUS, revision.analyzer?.status)
            .set(RESULT_REVISION.ANALYZER_ASSUMED_UNIT, revision.analyzer?.assumedUnit)
            .set(RESULT_REVISION.REASON, revision.reason)
            .set(RESULT_REVISION.RECORDED_AT, revision.recordedAt.atUtc())
            .set(RESULT_REVISION.RECORDED_BY, revision.recordedBy?.value)
            .set(RESULT_REVISION.KIND, revision.kind.code)
            .set(RESULT_REVISION.DILUTION_FACTOR, revision.dilutionFactor)
            .set(RESULT_REVISION.DELTA_PREVIOUS_VALUE, revision.delta?.previousValue)
            .set(RESULT_REVISION.DELTA_PREVIOUS_RESULT_ID, revision.delta?.previousResultId)
            .set(RESULT_REVISION.DELTA_PREVIOUS_MIGRATED, revision.delta?.previousMigrated)
            .set(RESULT_REVISION.DELTA_PREVIOUS_COLLECTED_AT, revision.delta?.previousCollectedAt?.atUtc())
            .set(RESULT_REVISION.DELTA_MAX_CHANGE, revision.delta?.maxChange)
            .set(RESULT_REVISION.DELTA_MAX_PERCENT, revision.delta?.maxPercent)
            .set(RESULT_REVISION.DELTA_WITHIN_DAYS, revision.delta?.withinDays)
            .set(RESULT_REVISION.DELTA_FAILED, revision.delta?.failed)
            .set(RESULT_REVISION.FORMULA, revision.formula)
            .set(RESULT_REVISION.REASSESSED, revision.reassessed)
            .set(RESULT_REVISION.NOT_MEASURABLE, revision.notMeasurable?.code)
            .execute()
        dsl.update(RESULT).set(RESULT.REVISION, revision.number).where(RESULT.ID.eq(result)).execute()
    }

    /** Marks every value of [test] withdrawn as [withdrawal] says, so none of its parameters has one (ADR-144). */
    fun withdraw(
        test: TestResultId,
        withdrawal: Withdrawal,
    ) {
        val ofTest = DSL.select(RESULT.ID).from(RESULT).where(RESULT.TEST_RESULT_ID.eq(test.value))
        dsl
            .update(RESULT_REVISION)
            .set(RESULT_REVISION.WITHDRAWN_AT, withdrawal.at.atUtc())
            .set(RESULT_REVISION.WITHDRAWN_BY, withdrawal.by.value)
            .set(RESULT_REVISION.WITHDRAWAL_REASON, withdrawal.reason)
            .where(RESULT_REVISION.RESULT_ID.`in`(ofTest), RESULT_REVISION.WITHDRAWN_AT.isNull)
            .execute()
        dsl.update(RESULT).set(RESULT.REVISION, 0).where(RESULT.TEST_RESULT_ID.eq(test.value)).execute()
    }

    /** Keeps [late] beside [result], whose test is validated; false when it is kept already. */
    fun keepLate(
        result: UUID,
        late: LateValue,
    ): Boolean =
        dsl
            .insertInto(LATE_VALUE)
            .set(LATE_VALUE.TENANT_ID, TenantContext.current().value)
            .set(LATE_VALUE.INSTRUMENT_RESULT_ID, late.instrumentResultId.value)
            .set(LATE_VALUE.RESULT_ID, result)
            .set(LATE_VALUE.VALUE, late.value)
            .set(LATE_VALUE.ANALYZER_ID, late.analyzerId.value)
            .set(LATE_VALUE.ANALYZER_UNITS, late.units)
            .set(LATE_VALUE.ANALYZER_FLAGS, late.flags)
            .set(LATE_VALUE.RECEIVED_AT, late.receivedAt.atUtc())
            .onConflictDoNothing()
            .execute() == 1

    /** The validated results of [test] for any of [patients] collected before [before], the latest first, at most [limit]. */
    fun validatedBefore(
        patients: Set<PatientId>,
        test: TestId,
        before: Instant,
        limit: Int,
    ): List<TestResult> =
        withParameters(
            dsl
                .selectFrom(TEST_RESULT)
                .where(
                    TEST_RESULT.PATIENT_ID.`in`(patients.map { it.value }),
                    TEST_RESULT.TEST_ID.eq(test.value),
                    TEST_RESULT.STATUS.eq(TestResultStatus.VALIDATED.code),
                    TEST_RESULT.COLLECTED_AT.lt(before.atUtc()),
                ).orderBy(TEST_RESULT.COLLECTED_AT.desc(), TEST_RESULT.ID)
                .limit(limit)
                .fetch(),
        )

    /** Moves [test] to [status], from [expectedVersion]. */
    fun updateStatus(
        test: TestResultId,
        status: TestResultStatus,
        expectedVersion: Int,
    ) {
        dsl
            .update(TEST_RESULT)
            .set(TEST_RESULT.STATUS, status.code)
            .set(TEST_RESULT.VERSION, expectedVersion + 1)
            .where(TEST_RESULT.ID.eq(test.value), TEST_RESULT.VERSION.eq(expectedVersion))
            .execute()
            .also { check(it == 1) { "A locked test result moves on from the version it was read at" } }
    }

    /** Records [test] as validated by [by] at [at], from [expectedVersion]. */
    fun validate(
        test: TestResultId,
        at: Instant,
        by: UserId,
        expectedVersion: Int,
    ) {
        dsl
            .update(TEST_RESULT)
            .set(TEST_RESULT.STATUS, TestResultStatus.VALIDATED.code)
            .set(TEST_RESULT.VALIDATED_AT, at.atUtc())
            .set(TEST_RESULT.VALIDATED_BY, by.value)
            .set(TEST_RESULT.VERSION, expectedVersion + 1)
            .where(TEST_RESULT.ID.eq(test.value), TEST_RESULT.VERSION.eq(expectedVersion))
            .execute()
            .also { check(it == 1) { "A locked test result moves on from the version it was read at" } }
    }

    /**
     * Sends validated [test] back to waiting for validation, its values kept, from [expectedVersion],
     * and keeps [reopening] (ADR-073, ADR-101).
     */
    fun reopen(
        test: TestResultId,
        expectedVersion: Int,
        reopening: TestReopening,
    ) {
        dsl
            .insertInto(TEST_REOPENING)
            .set(TEST_REOPENING.ID, Ids.new())
            .set(TEST_REOPENING.TENANT_ID, TenantContext.current().value)
            .set(TEST_REOPENING.TEST_RESULT_ID, test.value)
            .set(TEST_REOPENING.REASON, reopening.reason)
            .set(TEST_REOPENING.REOPENED_BY, reopening.reopenedBy.value)
            .set(TEST_REOPENING.REOPENED_AT, reopening.reopenedAt.atUtc())
            .set(TEST_REOPENING.VALIDATED_BY, reopening.validatedBy.value)
            .set(TEST_REOPENING.VALIDATED_AT, reopening.validatedAt.atUtc())
            .execute()
        dsl
            .update(TEST_RESULT)
            .set(TEST_RESULT.STATUS, TestResultStatus.TO_VALIDATE.code)
            .setNull(TEST_RESULT.VALIDATED_AT)
            .setNull(TEST_RESULT.VALIDATED_BY)
            .set(TEST_RESULT.VERSION, expectedVersion + 1)
            .where(TEST_RESULT.ID.eq(test.value), TEST_RESULT.VERSION.eq(expectedVersion))
            .execute()
            .also { check(it == 1) { "A locked test result moves on from the version it was read at" } }
    }

    private companion object {
        /** A test result in use: not one set aside when its sample was rejected, of which an order item may have several (ADR-102). */
        val IN_USE: Condition = TEST_RESULT.STATUS.ne(TestResultStatus.SAMPLE_REJECTED.code)
    }

    private fun locked(condition: Condition): TestResult? =
        dsl.selectFrom(TEST_RESULT).where(condition).forUpdate().fetchOne()?.let { withParameters(listOf(it)).single() }

    private fun where(condition: Condition): List<TestResult> = withParameters(dsl.selectFrom(TEST_RESULT).where(condition).fetch())

    private fun withParameters(tests: List<TestResultRecord>): List<TestResult> {
        if (tests.isEmpty()) return emptyList()
        val results =
            dsl
                .selectFrom(RESULT)
                .where(RESULT.TEST_RESULT_ID.`in`(tests.map { it.id }))
                .orderBy(RESULT.TEST_RESULT_ID, RESULT.POSITION)
                .fetch()
        val revisions =
            dsl
                .select(RESULT_REVISION.asterisk())
                .from(RESULT_REVISION)
                .join(RESULT)
                .on(RESULT.TENANT_ID.eq(RESULT_REVISION.TENANT_ID), RESULT.ID.eq(RESULT_REVISION.RESULT_ID))
                .where(RESULT.TEST_RESULT_ID.`in`(tests.map { it.id }))
                .orderBy(RESULT_REVISION.RESULT_ID, RESULT_REVISION.NUMBER)
                .fetchInto(RESULT_REVISION)
                .groupBy({ it.resultId }, ::toRevision)
        val lateValues =
            dsl
                .selectFrom(LATE_VALUE)
                .where(LATE_VALUE.RESULT_ID.`in`(results.map { it.id }))
                .orderBy(LATE_VALUE.RECEIVED_AT, LATE_VALUE.INSTRUMENT_RESULT_ID)
                .fetch()
                .groupBy({ it.resultId }) {
                    LateValue(
                        instrumentResultId = InstrumentResultId(it.instrumentResultId),
                        value = it.value,
                        analyzerId = AnalyzerId(it.analyzerId),
                        units = it.analyzerUnits,
                        flags = it.analyzerFlags,
                        receivedAt = it.receivedAt.toInstant(),
                    )
                }
        val parameters =
            results.groupBy({ it.testResultId }) {
                ParameterResult(it.id, it.parameterCode, revisions[it.id].orEmpty(), lateValues[it.id].orEmpty())
            }
        val reopenings =
            dsl
                .selectFrom(TEST_REOPENING)
                .where(TEST_REOPENING.TEST_RESULT_ID.`in`(tests.map { it.id }))
                .orderBy(TEST_REOPENING.REOPENED_AT, TEST_REOPENING.ID)
                .fetch()
                .groupBy({ it.testResultId }) {
                    TestReopening(
                        reason = it.reason,
                        reopenedBy = UserId(it.reopenedBy),
                        reopenedAt = it.reopenedAt.toInstant(),
                        validatedBy = UserId(it.validatedBy),
                        validatedAt = it.validatedAt.toInstant(),
                    )
                }
        return tests.map { toTestResult(it, parameters[it.id].orEmpty()).copy(reopenings = reopenings[it.id].orEmpty()) }
    }

    private fun toTestResult(
        record: TestResultRecord,
        parameters: List<ParameterResult>,
    ): TestResult =
        TestResult(
            id = TestResultId(record.id),
            orderItemId = OrderItemId(record.orderItemId),
            specimenId = SpecimenId(record.specimenId),
            visitId = VisitId(record.visitId),
            siteId = SiteId(record.siteId),
            sampleId = record.sampleId,
            testVersionId = TestVersionId(record.testVersionId),
            patient =
                PatientBasis(
                    sex = Sex.fromCode(record.patientSex),
                    ageDays = record.ageDays,
                    pregnancy = PregnancyStage.fromCode(record.pregnancy),
                    ageFromDays = record.ageDaysFrom,
                    ageToDays = record.ageDaysTo,
                ),
            collectedAt = record.collectedAt.toInstant(),
            receivedAt = record.receivedAt.toInstant(),
            acceptedAt = record.acceptedAt.toInstant(),
            status = TestResultStatus.fromCode(record.status),
            validatedAt = record.validatedAt?.toInstant(),
            validatedBy = record.validatedBy?.let(::UserId),
            version = record.version,
            parameters = parameters,
            patientId = record.patientId?.let(::PatientId),
            testId = record.testId?.let(::TestId),
            patientCorrected = record.patientCorrected,
            rangesVersionId = record.rangesVersionId?.let(::TestVersionId),
            rangesCorrected = record.rangesCorrected,
            urgent = record.urgent,
            sampleRemarks = record.sampleRemarks.orEmpty().filterNotNull().map(SampleRemark::fromCode),
        )

    private fun deltaOf(record: ResultRevisionRecord): DeltaCheck? {
        val failed = record.deltaFailed ?: return null
        return DeltaCheck(
            previousValue = checkNotNull(record.deltaPreviousValue),
            previousResultId = checkNotNull(record.deltaPreviousResultId),
            previousMigrated = checkNotNull(record.deltaPreviousMigrated),
            previousCollectedAt = checkNotNull(record.deltaPreviousCollectedAt).toInstant(),
            maxChange = record.deltaMaxChange,
            maxPercent = record.deltaMaxPercent,
            withinDays = checkNotNull(record.deltaWithinDays),
            failed = failed,
        )
    }

    /** The limits kept with a value; critical ones alone when no one range applied to the patient (ADR-104). */
    private fun rangeOf(record: ResultRevisionRecord): RangeUsed? =
        RangeUsed(record.rangeLow, record.rangeHigh, record.rangeCriticalLow, record.rangeCriticalHigh)
            .takeUnless { it == RangeUsed(null, null, null, null) }

    private fun toRevision(record: ResultRevisionRecord): Revision =
        Revision(
            number = record.number,
            value = record.value,
            evaluation =
                Evaluation(
                    reported = record.reportedValue,
                    unit = record.unit,
                    flag = record.flag?.let(Flag::fromCode),
                    range = rangeOf(record),
                ),
            source = ValueSource.fromCode(record.source),
            analyzer =
                record.instrumentResultId?.let {
                    AnalyzerSource(
                        InstrumentResultId(it),
                        AnalyzerId(checkNotNull(record.analyzerId)),
                        checkNotNull(record.analyzerUnits),
                        checkNotNull(record.analyzerFlags),
                        record.analyzerStatus.orEmpty(),
                        record.analyzerAssumedUnit,
                    )
                },
            reason = record.reason,
            recordedAt = record.recordedAt.toInstant(),
            recordedBy = record.recordedBy?.let(::UserId),
            kind = checkNotNull(RevisionKind.fromCode(record.kind)) { "A revision's kind is one we know" },
            dilutionFactor = record.dilutionFactor,
            delta = deltaOf(record),
            formula = record.formula,
            reassessed = record.reassessed,
            notMeasurable = record.notMeasurable?.let(NotMeasurable::fromCode),
            withdrawal =
                record.withdrawnAt?.let {
                    Withdrawal(checkNotNull(record.withdrawalReason), it.toInstant(), UserId(checkNotNull(record.withdrawnBy)))
                },
        )
}
