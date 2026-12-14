package com.labos.consent.internal.db

import com.labos.consent.internal.db.jooq.Tables.PROCESSING_REVIEW
import com.labos.consent.internal.domain.ProcessingRecord
import com.labos.consent.internal.domain.ProcessingReview
import com.labos.consent.internal.domain.ProcessingReviewSummary
import com.labos.platform.Ids
import com.labos.platform.TenantContext
import com.labos.platform.atUtc
import org.jooq.DSLContext
import org.jooq.impl.DSL
import org.springframework.stereotype.Repository
import tools.jackson.databind.DeserializationFeature
import tools.jackson.databind.json.JsonMapper
import tools.jackson.module.kotlin.KotlinModule
import tools.jackson.module.kotlin.readValue

/**
 * The current lab's reviews of its records of processing, each with the record as it was kept, as
 * JSON (REQ-CONS-010). Row-level security limits every query to that lab.
 */
@Repository
internal class ProcessingReviewRepository(
    private val dsl: DSLContext,
) {
    /** Waits for any other review being recorded for this lab, so the numbers go one after the other. */
    fun lockNumbers() {
        dsl.select(
            DSL.field(
                "pg_advisory_xact_lock(hashtextextended({0}, 0))",
                Any::class.java,
                "consent.processing-review:${TenantContext.current()}",
            ),
        ).fetch()
    }

    /** The latest review's number; 0 before the first. */
    fun latestNumber(): Int = dsl.select(DSL.max(PROCESSING_REVIEW.NUMBER)).from(PROCESSING_REVIEW).fetchOne()?.value1() ?: 0

    fun insert(review: ProcessingReview) {
        dsl
            .insertInto(PROCESSING_REVIEW)
            .set(PROCESSING_REVIEW.ID, Ids.new())
            .set(PROCESSING_REVIEW.TENANT_ID, TenantContext.current().value)
            .set(PROCESSING_REVIEW.NUMBER, review.number)
            .set(PROCESSING_REVIEW.RECORDED_AT, review.recordedAt.atUtc())
            .set(PROCESSING_REVIEW.RECORDED_BY, review.recordedBy)
            .set(PROCESSING_REVIEW.NOTE, review.note)
            .set(PROCESSING_REVIEW.RECORD, mapper.writeValueAsString(review.record))
            .set(PROCESSING_REVIEW.RETENTION_CLASS, RETENTION_CLASS)
            .execute()
    }

    /** Every review, the latest first. */
    fun all(): List<ProcessingReviewSummary> =
        dsl
            .select(PROCESSING_REVIEW.NUMBER, PROCESSING_REVIEW.RECORDED_AT, PROCESSING_REVIEW.NOTE)
            .from(PROCESSING_REVIEW)
            .orderBy(PROCESSING_REVIEW.NUMBER.desc())
            .fetch { ProcessingReviewSummary(it.value1(), it.value2().toInstant(), it.value3()) }

    fun find(number: Int): ProcessingReview? =
        dsl
            .selectFrom(PROCESSING_REVIEW)
            .where(PROCESSING_REVIEW.NUMBER.eq(number))
            .fetchOne()
            ?.let {
                ProcessingReview(
                    it.number,
                    it.recordedAt.toInstant(),
                    it.recordedBy,
                    it.note,
                    mapper.readValue<ProcessingRecord>(it.record),
                )
            }

    companion object {
        const val RETENTION_CLASS = "consent.processing-review"

        /** The module's own mapper, so the stored form never changes with the web API's settings. */
        private val mapper =
            JsonMapper
                .builder()
                .addModule(KotlinModule.Builder().build())
                .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                .build()
    }
}
