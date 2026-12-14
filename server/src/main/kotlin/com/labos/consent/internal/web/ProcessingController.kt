package com.labos.consent.internal.web

import com.labos.consent.internal.ConsentPermissions
import com.labos.consent.internal.app.KeepProcessingRecords
import com.labos.consent.internal.web.api.ProcessingApi
import com.labos.consent.internal.web.api.model.ProcessingRecord
import com.labos.consent.internal.web.api.model.ProcessingReview
import com.labos.consent.internal.web.api.model.ProcessingReviewList
import com.labos.consent.internal.web.api.model.ProcessingReviewing
import com.labos.platform.Idempotency
import com.labos.platform.IdempotentResponse
import com.labos.platform.Purpose
import com.labos.platform.Requires
import com.labos.platform.execute
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.RestController
import java.net.URI
import java.util.UUID

/**
 * The lab's records of processing (contract: contracts/openapi/consent/consent.yaml, ADR-034):
 * generated whenever they are read, and kept as they were at each review the lab admin records.
 */
@RestController
internal class ProcessingController(
    private val records: KeepProcessingRecords,
    private val idempotency: Idempotency,
) : ProcessingApi {
    @Requires(ConsentPermissions.MANAGE_PROCESSING, Purpose.STATUTORY)
    override fun getProcessingRecord(): ResponseEntity<ProcessingRecord> = ResponseEntity.ok(records.current().toView())

    @Requires(ConsentPermissions.MANAGE_PROCESSING, Purpose.STATUTORY)
    override fun recordProcessingReview(
        idempotencyKey: UUID,
        processingReviewing: ProcessingReviewing,
    ): ResponseEntity<ProcessingReview> =
        idempotency
            .execute(idempotencyKey, REVIEW_OPERATION, processingReviewing) {
                IdempotentResponse.created(records.recordReview(processingReviewing.note).toView())
            }.toResponseEntity { review -> location(URI.create("$REVIEWS/${review.number}")) }

    @Requires(ConsentPermissions.MANAGE_PROCESSING, Purpose.STATUTORY)
    override fun listProcessingReviews(): ResponseEntity<ProcessingReviewList> =
        ResponseEntity.ok(ProcessingReviewList(records.listReviews().map { it.toView() }))

    @Requires(ConsentPermissions.MANAGE_PROCESSING, Purpose.STATUTORY)
    override fun getProcessingReview(reviewNumber: Int): ResponseEntity<ProcessingReview> =
        ResponseEntity.ok(records.review(reviewNumber).toView())

    private companion object {
        const val REVIEWS = "/api/v1/consent/processing-reviews"
        const val REVIEW_OPERATION = "consent.record-processing-review"
    }
}
