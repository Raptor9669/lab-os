package com.labos.reporting.internal.app

import com.labos.identity.PatientId
import com.labos.identity.PractitionerId
import com.labos.orders.Visits
import com.labos.platform.Ids
import com.labos.platform.nowMicros
import com.labos.reporting.ReportVersionId
import com.labos.reporting.internal.db.DeliveryRepository
import com.labos.reporting.internal.db.HandoverRepository
import com.labos.reporting.internal.db.ReportVersionRepository
import com.labos.reporting.internal.domain.Delivery
import com.labos.reporting.internal.domain.DeliveryStatus
import com.labos.reporting.internal.domain.Handover
import com.labos.reporting.internal.domain.HandoverCause
import com.labos.reporting.internal.domain.HandoverClosing
import com.labos.reporting.internal.domain.HandoverReach
import com.labos.reporting.internal.domain.HandoverWaiting
import com.labos.reporting.internal.domain.Report
import com.labos.reporting.internal.domain.ReportVersion
import com.labos.reporting.internal.domain.ReportVersionStatus
import org.springframework.stereotype.Component
import java.time.Clock

/**
 * Keeps who still has to get each signed version (REQ-REPT-030, ADR-142), for the use cases that send,
 * print, withdraw and void: they have checked their permission, and it all happens in their transaction.
 */
@Component
internal class Handovers(
    private val handovers: HandoverRepository,
    private val deliveries: DeliveryRepository,
    private val versions: ReportVersionRepository,
    private val visits: Visits,
    private val clock: Clock,
) {
    /**
     * Opens [version], just signed, for [report]'s patient and each doctor who had one it replaces, as part of
     * the signing, so none is ever missed. What earlier versions still waited for is this one's now.
     */
    fun signed(
        report: Report,
        version: ReportVersion,
    ) {
        val patient = checkNotNull(visits.find(report.visitId)) { "A report's visit is the lab's" }.patientId
        val replacesOne = replacedBy(version).isNotEmpty()
        val doctors = if (replacesOne) doctorsWhoHad(report) else emptySet()
        handovers.replace(report.id, version.id, clock.nowMicros())
        (listOf(null) + doctors)
            .map { opening(report, version, patient, it, HandoverCause.of(version, replacesOne), HandoverWaiting.SENDING) }
            .forEach(handovers::insert)
    }

    /** The versions [version] replaces for whoever had them: every earlier one that wasn't voided. */
    fun replacedBy(version: ReportVersion): List<ReportVersion> =
        versions.ofReport(version.reportId).filter { it.number < version.number && it.status != ReportVersionStatus.VOIDED }

    /**
     * Who waits for [version] for [reason], held until the transaction ends so that two hearings never send
     * it twice; for [HandoverWaiting.SENDING], those no link was made for yet.
     */
    fun waiting(
        version: ReportVersion,
        reason: HandoverWaiting,
    ): List<Handover> {
        val waiting = handovers.lockOf(version.id).filter { it.open && it.waiting == reason }
        if (waiting.isEmpty() || reason != HandoverWaiting.SENDING) return waiting
        val links = deliveries.ofReport(version.reportId)
        return waiting.filter { each -> links.none { it.reaches(each) } }
    }

    /** Notes why [waiting] haven't got their version. */
    fun waitFor(
        waiting: Collection<Handover>,
        reason: HandoverWaiting,
    ) = handovers.waitFor(waiting.map { it.id }, reason, clock.nowMicros())

    /** A link to [version] is on its way to its patient, or to [doctor], who is owed it from now on if they weren't. */
    fun sending(
        report: Report,
        version: ReportVersion,
        patient: PatientId,
        doctor: PractitionerId?,
    ) {
        if (doctor != null) handovers.insert(opening(report, version, patient, doctor, HandoverCause.SIGNED, HandoverWaiting.SENDING))
        handovers.lockOf(version.id).firstOrNull {
            it.open && it.practitionerId == doctor
        }?.let { waitFor(listOf(it), HandoverWaiting.SENDING) }
    }

    /** A link to [version] was sent, or failed for good: whether the patient, or [doctor], has it now. */
    fun linkSettled(
        version: ReportVersionId,
        doctor: PractitionerId?,
    ) {
        val waiting = handovers.lockOf(version).firstOrNull { it.open && it.practitionerId == doctor } ?: return
        settle(waiting)
    }

    /**
     * [link] was withdrawn, as when it went to a wrong number: whoever it was meant for is owed the version
     * again, unless it has been replaced since, another link reached them, or staff gave it to them.
     */
    fun linkWithdrawn(link: Delivery) {
        if (versions.find(link.versionId)?.status != ReportVersionStatus.AUTHORISED) return
        val meantFor = handovers.lockOf(link.versionId).firstOrNull { it.practitionerId == link.practitionerId } ?: return
        if (meantFor.open || meantFor.closedAs == HandoverClosing.SENT) settle(meantFor)
    }

    /** A print of [version] came out: its patient has it on paper. */
    fun printed(version: ReportVersionId) {
        handovers
            .lockOf(version)
            .firstOrNull { it.open && it.practitionerId == null }
            ?.let { handovers.close(it.id, HandoverClosing.PRINTED, clock.nowMicros()) }
    }

    /**
     * [standing], [report]'s version in force, is being voided: [patient], whom it names, and each doctor who
     * had a version are told not to use it. Asked before its links are withdrawn. The patient is always
     * listed, since the lab can't know that no one took it on paper.
     */
    fun voiding(
        report: Report,
        standing: ReportVersion,
        patient: PatientId,
    ) {
        handovers.replace(report.id, version = null, clock.nowMicros())
        (listOf(null) + doctorsWhoHad(report))
            .map { opening(report, standing, patient, it, HandoverCause.VOIDED, HandoverWaiting.VOIDED) }
            .forEach(handovers::insert)
    }

    private fun settle(handover: Handover) {
        val links = deliveries.ofReport(handover.reportId).filter { it.reaches(handover) }
        when (val reach = handover.reachedBy(links)) {
            HandoverReach.Reached -> if (handover.open) handovers.close(handover.id, HandoverClosing.SENT, clock.nowMicros())
            is HandoverReach.Waiting -> if (!handover.open || handover.waiting != reach.reason) waitFor(listOf(handover), reach.reason)
        }
    }

    private fun Delivery.reaches(handover: Handover): Boolean =
        versionId == handover.versionId && practitionerId == handover.practitionerId && withdrawnAt == null

    /** The doctors a version of [report] not voided reached or is reaching by a link the lab didn't withdraw, or whom staff told. */
    private fun doctorsWhoHad(report: Report): Set<PractitionerId> {
        val voided = versions.ofReport(report.id).filter { it.status == ReportVersionStatus.VOIDED }.map { it.id }.toSet()
        return deliveries
            .ofReport(report.id)
            .filter { it.versionId !in voided && it.status != DeliveryStatus.FAILED && it.withdrawnAt == null }
            .mapNotNull { it.practitionerId }
            .toSet() + handovers.doctorsTold(report.id)
    }

    private fun opening(
        report: Report,
        version: ReportVersion,
        patient: PatientId,
        doctor: PractitionerId?,
        cause: HandoverCause,
        waiting: HandoverWaiting,
    ) = Handover(Ids.new(), report.id, version.id, report.siteId, patient, doctor, cause, waiting, clock.nowMicros())
}
