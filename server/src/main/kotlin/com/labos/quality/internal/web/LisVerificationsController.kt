package com.labos.quality.internal.web

import com.labos.instruments.AnalyzerId
import com.labos.platform.ETags
import com.labos.platform.Idempotency
import com.labos.platform.IdempotentResponse
import com.labos.platform.Purpose
import com.labos.platform.Requires
import com.labos.platform.SiteId
import com.labos.platform.atUtc
import com.labos.platform.execute
import com.labos.quality.internal.QualityPermissions
import com.labos.quality.internal.app.FindLisVerifications
import com.labos.quality.internal.app.RunLisVerifications
import com.labos.quality.internal.app.VerificationDetails
import com.labos.quality.internal.app.VerificationDue
import com.labos.quality.internal.app.VerificationRecord
import com.labos.quality.internal.domain.VerifiedValue
import com.labos.quality.internal.web.api.LisVerificationsApi
import com.labos.quality.internal.web.api.model.LisVerification
import com.labos.quality.internal.web.api.model.LisVerificationDetails
import com.labos.quality.internal.web.api.model.LisVerificationDue
import com.labos.quality.internal.web.api.model.LisVerificationOutcome
import com.labos.quality.internal.web.api.model.LisVerificationOverview
import com.labos.quality.internal.web.api.model.LisVerificationReview
import com.labos.quality.internal.web.api.model.LisVerificationSite
import com.labos.quality.internal.web.api.model.LisVerificationValue
import com.labos.quality.internal.web.api.model.LisVerificationValueOutcome
import com.labos.quality.internal.web.api.model.NewLisVerification
import com.labos.quality.internal.web.api.model.QcAnalyzer
import com.labos.quality.internal.web.api.model.QcTest
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.RestController
import java.util.UUID

/** LIS verification (contract: contracts/openapi/quality/quality.yaml, ADR-085). */
@RestController
internal class LisVerificationsController(
    private val run: RunLisVerifications,
    private val find: FindLisVerifications,
    private val idempotency: Idempotency,
) : LisVerificationsApi {
    @Requires(QualityPermissions.VIEW_VERIFICATIONS, Purpose.QUALITY)
    override fun listLisVerifications(): ResponseEntity<LisVerificationOverview> {
        val overview = find.overview()
        return ResponseEntity.ok(LisVerificationOverview(overview.items.map { it.toView() }, overview.sites.map { it.toView() }))
    }

    @Requires(QualityPermissions.RUN_VERIFICATIONS, Purpose.QUALITY)
    override fun runLisVerification(
        idempotencyKey: UUID,
        newLisVerification: NewLisVerification,
    ): ResponseEntity<LisVerificationDetails> =
        idempotency
            .execute(idempotencyKey, RUN, newLisVerification) {
                val verification = run.start(SiteId(newLisVerification.siteId), newLisVerification.from, newLisVerification.until)
                IdempotentResponse.created(find.one(verification.id).toView())
            }.toResponseEntity()

    @Requires(QualityPermissions.VIEW_VERIFICATIONS, Purpose.QUALITY)
    override fun getLisVerification(verificationId: UUID): ResponseEntity<LisVerificationDetails> = respond(verificationId)

    @Requires(QualityPermissions.RUN_VERIFICATIONS, Purpose.QUALITY)
    override fun reviewLisVerification(
        verificationId: UUID,
        ifMatch: String,
        lisVerificationReview: LisVerificationReview,
    ): ResponseEntity<LisVerificationDetails> {
        run.review(verificationId, ETags.expectedVersion(ifMatch), lisVerificationReview.note)
        return respond(verificationId)
    }

    private fun respond(id: UUID): ResponseEntity<LisVerificationDetails> {
        val details = find.one(id)
        return ResponseEntity.ok().eTag(ETags.of(details.record.verification.version)).body(details.toView())
    }

    private fun VerificationRecord.toView(): LisVerification =
        LisVerification(
            id = verification.id,
            site = LisVerificationSite(verification.siteId.value, siteName),
            from = verification.from,
            until = verification.until,
            outcome = LisVerificationOutcome.forValue(verification.outcome.code),
            testTypes = verification.testTypes,
            compared = verification.compared,
            mismatched = verification.mismatched,
            notPrinted = verification.notPrinted,
            createdAt = verification.createdAt.atUtc(),
            version = verification.version,
            reviewedAt = verification.review?.at?.atUtc(),
            reviewNote = verification.review?.note,
        )

    private fun VerificationDetails.toView(): LisVerificationDetails =
        LisVerificationDetails(record.toView(), values.map { it.toView(analyzerNames) })

    private fun VerificationDue.toView(): LisVerificationDue =
        LisVerificationDue(
            LisVerificationSite(siteId.value, siteName),
            lastPassed,
            nextDue,
        )

    private fun VerifiedValue.toView(analyzerNames: Map<AnalyzerId, String>): LisVerificationValue =
        LisVerificationValue(
            test = QcTest(testId.value, testCode, testName),
            sampleId = sampleId,
            validatedAt = validatedAt.atUtc(),
            parameterCode = parameterCode,
            parameterName = parameterName,
            analyzer = QcAnalyzer(analyzerId.value, analyzerNames[analyzerId].orEmpty()),
            storedValue = stored.value,
            reportedValue = stored.reportedValue,
            outcome = LisVerificationValueOutcome.forValue(outcome.code),
            analyzerValue = analyzer?.value,
            analyzerUnits = analyzer?.units,
            receivedAt = analyzer?.receivedAt?.atUtc(),
            storedUnit = stored.unit,
            reportVersion = printed?.reportVersion,
            signedAt = printed?.signedAt?.atUtc(),
            printedValue = printed?.value,
            printedUnit = printed?.unit,
        )

    private companion object {
        const val RUN = "quality.lis-verifications.create"
    }
}
