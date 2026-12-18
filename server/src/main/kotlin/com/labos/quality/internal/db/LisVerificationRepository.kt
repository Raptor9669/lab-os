package com.labos.quality.internal.db

import com.labos.catalog.TestId
import com.labos.instruments.AnalyzerId
import com.labos.platform.Ids
import com.labos.platform.SiteId
import com.labos.platform.TenantContext
import com.labos.platform.UserId
import com.labos.platform.atUtc
import com.labos.quality.internal.db.jooq.Tables.LIS_VERIFICATION
import com.labos.quality.internal.db.jooq.Tables.LIS_VERIFICATION_VALUE
import com.labos.quality.internal.db.jooq.tables.records.LisVerificationRecord
import com.labos.quality.internal.db.jooq.tables.records.LisVerificationValueRecord
import com.labos.quality.internal.domain.AnalyzerReading
import com.labos.quality.internal.domain.LisVerification
import com.labos.quality.internal.domain.PrintedReading
import com.labos.quality.internal.domain.StoredReading
import com.labos.quality.internal.domain.VerificationOutcome
import com.labos.quality.internal.domain.VerifiedValue
import org.jooq.DSLContext
import org.jooq.impl.DSL
import org.springframework.stereotype.Repository
import java.time.Instant
import java.util.UUID

/** The current lab's LIS verifications and the values each compared (ADR-085). */
@Repository
internal class LisVerificationRepository(
    private val dsl: DSLContext,
) {
    /** Keeps [verification] and its [values], in the order compared. */
    fun insert(
        verification: LisVerification,
        values: List<VerifiedValue>,
    ) {
        val tenant = TenantContext.current().value
        dsl
            .insertInto(LIS_VERIFICATION)
            .set(LIS_VERIFICATION.ID, verification.id)
            .set(LIS_VERIFICATION.TENANT_ID, tenant)
            .set(LIS_VERIFICATION.SITE_ID, verification.siteId.value)
            .set(LIS_VERIFICATION.PERIOD_FROM, verification.from)
            .set(LIS_VERIFICATION.PERIOD_UNTIL, verification.until)
            .set(LIS_VERIFICATION.OUTCOME, verification.outcome.code)
            .set(LIS_VERIFICATION.TEST_TYPES, verification.testTypes)
            .set(LIS_VERIFICATION.COMPARED, verification.compared)
            .set(LIS_VERIFICATION.MISMATCHED, verification.mismatched)
            .set(LIS_VERIFICATION.NOT_PRINTED, verification.notPrinted)
            .set(LIS_VERIFICATION.CREATED_AT, verification.createdAt.atUtc())
            .set(LIS_VERIFICATION.CREATED_BY, verification.createdBy.value)
            .set(LIS_VERIFICATION.VERSION, verification.version)
            .execute()
        val inserts =
            values.mapIndexed { index, value ->
                dsl
                    .insertInto(LIS_VERIFICATION_VALUE)
                    .set(LIS_VERIFICATION_VALUE.ID, Ids.new())
                    .set(LIS_VERIFICATION_VALUE.TENANT_ID, tenant)
                    .set(LIS_VERIFICATION_VALUE.VERIFICATION_ID, verification.id)
                    .set(LIS_VERIFICATION_VALUE.LINE, index + 1)
                    .set(LIS_VERIFICATION_VALUE.TEST_RESULT_ID, value.testResultId)
                    .set(LIS_VERIFICATION_VALUE.TEST_ID, value.testId.value)
                    .set(LIS_VERIFICATION_VALUE.TEST_CODE, value.testCode)
                    .set(LIS_VERIFICATION_VALUE.TEST_NAME, value.testName)
                    .set(LIS_VERIFICATION_VALUE.SAMPLE_ID, value.sampleId)
                    .set(LIS_VERIFICATION_VALUE.VALIDATED_AT, value.validatedAt.atUtc())
                    .set(LIS_VERIFICATION_VALUE.PARAMETER_CODE, value.parameterCode)
                    .set(LIS_VERIFICATION_VALUE.PARAMETER_NAME, value.parameterName)
                    .set(LIS_VERIFICATION_VALUE.ANALYZER_ID, value.analyzerId.value)
                    .set(LIS_VERIFICATION_VALUE.ANALYZER_VALUE, value.analyzer?.value)
                    .set(LIS_VERIFICATION_VALUE.ANALYZER_UNITS, value.analyzer?.units)
                    .set(LIS_VERIFICATION_VALUE.RECEIVED_AT, value.analyzer?.receivedAt?.atUtc())
                    .set(LIS_VERIFICATION_VALUE.STORED_VALUE, value.stored.value)
                    .set(LIS_VERIFICATION_VALUE.REPORTED_VALUE, value.stored.reportedValue)
                    .set(LIS_VERIFICATION_VALUE.STORED_UNIT, value.stored.unit)
                    .set(LIS_VERIFICATION_VALUE.REPORT_VERSION, value.printed?.reportVersion)
                    .set(LIS_VERIFICATION_VALUE.SIGNED_AT, value.printed?.signedAt?.atUtc())
                    .set(LIS_VERIFICATION_VALUE.PRINTED_VALUE, value.printed?.value)
                    .set(LIS_VERIFICATION_VALUE.PRINTED_UNIT, value.printed?.unit)
                    .set(LIS_VERIFICATION_VALUE.OUTCOME, value.outcome.code)
            }
        if (inserts.isNotEmpty()) dsl.batch(inserts).execute()
    }

    fun find(id: UUID): LisVerification? = dsl.selectFrom(LIS_VERIFICATION).where(LIS_VERIFICATION.ID.eq(id)).fetchOne(::toVerification)

    fun lock(id: UUID): LisVerification? =
        dsl.selectFrom(LIS_VERIFICATION).where(LIS_VERIFICATION.ID.eq(id)).forUpdate().fetchOne(::toVerification)

    /** The latest [limit] verifications, latest first. */
    fun latest(limit: Int): List<LisVerification> =
        dsl
            .selectFrom(LIS_VERIFICATION)
            .orderBy(LIS_VERIFICATION.CREATED_AT.desc(), LIS_VERIFICATION.ID)
            .limit(limit)
            .fetch(::toVerification)

    /** When each site's last verification reviewed as passed was made. */
    fun lastPassed(): Map<SiteId, Instant> =
        dsl
            .select(LIS_VERIFICATION.SITE_ID, DSL.max(LIS_VERIFICATION.CREATED_AT))
            .from(LIS_VERIFICATION)
            .where(LIS_VERIFICATION.OUTCOME.eq(VerificationOutcome.PASSED.code), LIS_VERIFICATION.REVIEWED_AT.isNotNull)
            .groupBy(LIS_VERIFICATION.SITE_ID)
            .fetch()
            .associate { SiteId(it.value1()) to it.value2().toInstant() }

    /** Records [verification]'s review, at its next version. */
    fun review(
        verification: LisVerification,
        review: LisVerification.Review,
    ) {
        dsl
            .update(LIS_VERIFICATION)
            .set(LIS_VERIFICATION.REVIEWED_AT, review.at.atUtc())
            .set(LIS_VERIFICATION.REVIEWED_BY, review.by.value)
            .set(LIS_VERIFICATION.REVIEW_NOTE, review.note)
            .set(LIS_VERIFICATION.VERSION, verification.version + 1)
            .where(LIS_VERIFICATION.ID.eq(verification.id))
            .execute()
    }

    /** The values [verification] compared, in order. */
    fun values(verification: UUID): List<VerifiedValue> =
        dsl
            .selectFrom(LIS_VERIFICATION_VALUE)
            .where(LIS_VERIFICATION_VALUE.VERIFICATION_ID.eq(verification))
            .orderBy(LIS_VERIFICATION_VALUE.LINE)
            .fetch(::toValue)

    private fun toVerification(record: LisVerificationRecord): LisVerification =
        LisVerification(
            id = record.id,
            siteId = SiteId(record.siteId),
            from = record.periodFrom,
            until = record.periodUntil,
            outcome = VerificationOutcome.fromCode(record.outcome),
            testTypes = record.testTypes,
            compared = record.compared,
            mismatched = record.mismatched,
            notPrinted = record.notPrinted,
            createdAt = record.createdAt.toInstant(),
            createdBy = UserId(record.createdBy),
            review =
                record.reviewedAt?.let {
                    LisVerification.Review(it.toInstant(), UserId(checkNotNull(record.reviewedBy)), record.reviewNote)
                },
            version = record.version,
        )

    private fun toValue(record: LisVerificationValueRecord): VerifiedValue =
        VerifiedValue(
            testResultId = record.testResultId,
            testId = TestId(record.testId),
            testCode = record.testCode,
            testName = record.testName,
            sampleId = record.sampleId,
            validatedAt = record.validatedAt.toInstant(),
            parameterCode = record.parameterCode,
            parameterName = record.parameterName,
            analyzerId = AnalyzerId(record.analyzerId),
            analyzer =
                record.analyzerValue?.let {
                    AnalyzerReading(it, checkNotNull(record.analyzerUnits), checkNotNull(record.receivedAt).toInstant())
                },
            stored = StoredReading(record.storedValue, record.reportedValue, record.storedUnit),
            printed =
                record.reportVersion?.let {
                    PrintedReading(it, checkNotNull(record.signedAt).toInstant(), record.printedValue, record.printedUnit)
                },
        )
}
