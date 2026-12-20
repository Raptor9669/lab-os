package com.labos.consent.internal.web

import com.labos.consent.internal.ConsentPermissions
import com.labos.consent.internal.app.ReportBreach
import com.labos.consent.internal.app.ShownBreach
import com.labos.consent.internal.app.TellBreachPatients
import com.labos.consent.internal.app.WorkBreaches
import com.labos.consent.internal.domain.Obligation
import com.labos.consent.internal.web.api.BreachesApi
import com.labos.consent.internal.web.api.model.BoardExtensionRecord
import com.labos.consent.internal.web.api.model.Breach
import com.labos.consent.internal.web.api.model.BreachAssessing
import com.labos.consent.internal.web.api.model.BreachClosing
import com.labos.consent.internal.web.api.model.BreachList
import com.labos.consent.internal.web.api.model.BreachNoteAdding
import com.labos.consent.internal.web.api.model.BreachNotice
import com.labos.consent.internal.web.api.model.BreachNoticeKind
import com.labos.consent.internal.web.api.model.BreachNotificationRecord
import com.labos.consent.internal.web.api.model.BreachPatientsToldOtherwise
import com.labos.consent.internal.web.api.model.BreachReport
import com.labos.consent.internal.web.api.model.PatientSelection
import com.labos.consent.internal.web.api.model.PatientsAdded
import com.labos.platform.ETags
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
 * The lab's breach register (contract: contracts/openapi/consent/consent.yaml, ADR-034). Anyone on
 * staff reports an incident; the lab admin assesses it, records what CERT-In and the Board were
 * told, tells the affected patients and closes it. Every incident response carries the latest
 * assessment's version as its ETag, for the next assessment's If-Match.
 */
@RestController
internal class BreachController(
    private val report: ReportBreach,
    private val work: WorkBreaches,
    private val tell: TellBreachPatients,
    private val idempotency: Idempotency,
) : BreachesApi {
    @Requires(ConsentPermissions.REPORT_BREACH, Purpose.STATUTORY)
    override fun reportBreach(
        idempotencyKey: UUID,
        breachReport: BreachReport,
    ): ResponseEntity<Breach> =
        idempotency
            .execute(idempotencyKey, REPORT_OPERATION, breachReport) {
                IdempotentResponse.created(report.report(breachReport.toReported()).toView())
            }.toResponseEntity { breach ->
                location(URI.create("$BREACHES/${breach.id}"))
                eTag(ETags.of(breach.assessment?.version ?: 0))
            }

    @Requires(ConsentPermissions.MANAGE_BREACHES, Purpose.STATUTORY)
    override fun listBreaches(state: String): ResponseEntity<BreachList> =
        ResponseEntity.ok(BreachList(work.list(open = state != CLOSED).map { it.toView() }))

    @Requires(ConsentPermissions.MANAGE_BREACHES, Purpose.STATUTORY)
    override fun getBreach(breachId: UUID): ResponseEntity<Breach> = respond(work.find(breachId))

    @Requires(ConsentPermissions.MANAGE_BREACHES, Purpose.STATUTORY)
    override fun assessBreach(
        breachId: UUID,
        ifMatch: String,
        breachAssessing: BreachAssessing,
    ): ResponseEntity<Breach> = respond(work.assess(breachId, ETags.expectedVersion(ifMatch), breachAssessing.toAsked()))

    @Requires(ConsentPermissions.MANAGE_BREACHES, Purpose.STATUTORY)
    override fun addBreachNote(
        breachId: UUID,
        breachNoteAdding: BreachNoteAdding,
    ): ResponseEntity<Breach> = respond(work.note(breachId, breachNoteAdding.text))

    @Requires(ConsentPermissions.MANAGE_BREACHES, Purpose.STATUTORY)
    override fun getBreachNotice(
        breachId: UUID,
        notice: BreachNoticeKind,
        language: String?,
    ): ResponseEntity<BreachNotice> {
        val shown =
            when (notice) {
                BreachNoticeKind.PATIENTS -> work.patientNotice(breachId, language)
                BreachNoticeKind.BOARD_INTIMATION -> work.boardNotice(breachId, Obligation.BOARD_INTIMATION)
                BreachNoticeKind.BOARD_REPORT -> work.boardNotice(breachId, Obligation.BOARD_REPORT)
            }
        return ResponseEntity.ok(shown.toView(notice))
    }

    @Requires(ConsentPermissions.MANAGE_BREACHES, Purpose.STATUTORY)
    override fun recordBreachNotification(
        breachId: UUID,
        breachNotificationRecord: BreachNotificationRecord,
    ): ResponseEntity<Breach> =
        respond(
            work.recordNotified(
                breachId,
                Obligation.fromCode(breachNotificationRecord.obligation.value),
                breachNotificationRecord.at.toInstant(),
                breachNotificationRecord.reference?.takeIf { it.isNotBlank() },
            ),
        )

    @Requires(ConsentPermissions.MANAGE_BREACHES, Purpose.STATUTORY)
    override fun recordBoardExtension(
        breachId: UUID,
        boardExtensionRecord: BoardExtensionRecord,
    ): ResponseEntity<Breach> =
        respond(work.extendBoardReport(breachId, boardExtensionRecord.until.toInstant(), boardExtensionRecord.reference))

    /** Adds the patients once for the idempotency key, so a retried request is never counted twice. */
    @Requires(ConsentPermissions.MANAGE_BREACHES, Purpose.STATUTORY)
    override fun tellBreachPatients(
        breachId: UUID,
        idempotencyKey: UUID,
        patientSelection: PatientSelection,
    ): ResponseEntity<PatientsAdded> =
        idempotency
            .execute(idempotencyKey, TELL_OPERATION, mapOf("breachId" to breachId, "selection" to patientSelection)) {
                val added = tell.tell(breachId, patientSelection.toSelection())
                IdempotentResponse.ok(PatientsAdded(added.added, added.alreadyIncluded, added.unknownNumbers, added.breach.toView()))
            }.toResponseEntity { added -> eTag(ETags.of(added.breach.assessment?.version ?: 0)) }

    @Requires(ConsentPermissions.MANAGE_BREACHES, Purpose.STATUTORY)
    override fun recordBreachPatientsToldOtherwise(
        breachId: UUID,
        breachPatientsToldOtherwise: BreachPatientsToldOtherwise,
    ): ResponseEntity<Breach> = respond(tell.toldOtherwise(breachId, breachPatientsToldOtherwise.how))

    @Requires(ConsentPermissions.MANAGE_BREACHES, Purpose.STATUTORY)
    override fun closeBreach(
        breachId: UUID,
        breachClosing: BreachClosing,
    ): ResponseEntity<Breach> = respond(work.close(breachId, breachClosing.lessons))

    private fun respond(shown: ShownBreach): ResponseEntity<Breach> =
        ResponseEntity
            .ok()
            .eTag(ETags.of(shown.incident.assessmentVersion))
            .body(shown.toView())

    private companion object {
        const val BREACHES = "/api/v1/consent/breaches"
        const val CLOSED = "closed"
        const val REPORT_OPERATION = "consent.report-breach"
        const val TELL_OPERATION = "consent.tell-breach-patients"
    }
}
