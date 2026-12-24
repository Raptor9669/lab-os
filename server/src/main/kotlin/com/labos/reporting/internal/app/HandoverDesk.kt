package com.labos.reporting.internal.app

import com.labos.identity.PatientLabel
import com.labos.identity.Patients
import com.labos.identity.Practitioners
import com.labos.orders.Visits
import com.labos.platform.ActorContext
import com.labos.platform.AuditEntry
import com.labos.platform.AuditLog
import com.labos.platform.FieldError
import com.labos.platform.Listing
import com.labos.platform.Policy
import com.labos.platform.Purpose
import com.labos.platform.ResourceNotFound
import com.labos.platform.Sites
import com.labos.platform.nowMicros
import com.labos.reporting.ReportId
import com.labos.reporting.internal.ReportingPermissions
import com.labos.reporting.internal.db.HandoverRepository
import com.labos.reporting.internal.domain.HandoverCause
import com.labos.reporting.internal.domain.HandoverClosed
import com.labos.reporting.internal.domain.HandoverClosing
import com.labos.reporting.internal.domain.InvalidHandoverRecord
import com.labos.reporting.internal.domain.OpenHandover
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.Duration
import java.util.UUID

/** An open handover with the visit, patient and doctor it is for, as the desk reads it. */
internal data class HandoverRow(
    val open: OpenHandover,
    val visitNumber: String,
    val patient: PatientLabel?,
    /** Null when it is the patient's. */
    val doctorName: String?,
)

/**
 * The desk's list of the signed reports someone still has to get (REQ-REPT-030, ADR-142), and recording
 * that they have: given on paper, or told, such as by phone.
 */
@Service
internal class HandoverDesk(
    private val policy: Policy,
    private val sites: Sites,
    private val visits: Visits,
    private val patients: Patients,
    private val practitioners: Practitioners,
    private val handovers: HandoverRepository,
    private val auditLog: AuditLog,
    private val clock: Clock,
) {
    /** Those at the sites the staff member sends reports at, the longest waiting first. */
    @Transactional(readOnly = true)
    fun list(): Listing<HandoverRow> {
        policy.require(ReportingPermissions.DELIVER, Purpose.CARE)
        val seen = sites.all().map { it.id }.filter { policy.allows(ReportingPermissions.DELIVER, it) }
        if (seen.isEmpty()) return Listing.none()
        return Listing.first(LIST_SIZE) { handovers.openAt(seen, clock.instant() - SENDING_TAKES, it) }.map(::rows)
    }

    /** [report]'s, for a use case that has checked its own permission. */
    @Transactional(readOnly = true)
    fun ofReport(report: ReportId): List<HandoverRow> = rows(handovers.openOf(report))

    /** Records how [id] got the report: [closing], with [note] saying who was told and how. */
    @Transactional
    fun record(
        id: UUID,
        closing: HandoverClosing,
        note: String?,
    ) {
        policy.require(ReportingPermissions.DELIVER, Purpose.CARE)
        val handover =
            handovers.lock(id)?.takeIf { policy.allows(ReportingPermissions.DELIVER, it.siteId) } ?: throw ResourceNotFound("handover")
        val voided = handover.cause == HandoverCause.VOIDED
        val said = note?.trim()?.ifEmpty { null }
        val errors =
            listOfNotNull(
                // There is nothing to give of a voided report: whoever has it is told.
                FieldError("how", "Unsupported").takeIf {
                    closing !in HandoverClosing.RECORDED ||
                        (voided && closing != HandoverClosing.TOLD)
                },
                FieldError("note", "Required").takeIf { closing == HandoverClosing.TOLD && said == null },
                FieldError("note", "Size").takeIf { said != null && said.length > HandoverClosing.MAX_NOTE },
            )
        if (errors.isNotEmpty()) throw InvalidHandoverRecord(errors)
        if (!handover.open) throw HandoverClosed()
        handovers.close(id, closing, clock.nowMicros(), checkNotNull(ActorContext.current().userId) { "Staff record a handover" }, said)
        auditLog.record(
            AuditEntry(
                "reporting.handover.recorded",
                "reporting.handover",
                id,
                Purpose.CARE,
                // What was said stays with the handover: the trail holds IDs.
                mapOf("report" to handover.reportId.value, "version" to handover.versionId.value, "how" to closing.code),
            ),
        )
    }

    private fun rows(found: List<OpenHandover>): List<HandoverRow> {
        if (found.isEmpty()) return emptyList()
        val byVisit = visits.find(found.map { it.visitId }.toSet())
        val labels = patients.labels(found.map { it.handover.patientId }.toSet())
        val doctors = found.mapNotNull { it.handover.practitionerId }.distinct().associateWith { practitioners.referring(it)?.fullName }
        return found.map { open ->
            HandoverRow(
                open,
                checkNotNull(byVisit[open.visitId]) { "A report's visit is the lab's" }.number,
                labels[open.handover.patientId],
                open.handover.practitionerId?.let { doctors[it] },
            )
        }
    }

    private companion object {
        const val LIST_SIZE = 200

        /** A message still on its way after this long is worth a look. */
        val SENDING_TAKES: Duration = Duration.ofMinutes(15)
    }
}
