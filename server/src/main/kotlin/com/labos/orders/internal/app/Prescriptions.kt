package com.labos.orders.internal.app

import com.labos.orders.VisitId
import com.labos.orders.internal.OrdersFeatures
import com.labos.orders.internal.OrdersPermissions
import com.labos.orders.internal.db.PrescriptionRepository
import com.labos.orders.internal.db.VisitRepository
import com.labos.orders.internal.domain.Prescription
import com.labos.orders.internal.domain.PrescriptionId
import com.labos.orders.internal.domain.PrescriptionTerms
import com.labos.orders.internal.domain.PrescriptionsFull
import com.labos.orders.internal.domain.Visit
import com.labos.platform.ActorContext
import com.labos.platform.AuditEntry
import com.labos.platform.AuditLog
import com.labos.platform.Entitlements
import com.labos.platform.FileKind
import com.labos.platform.FileStore
import com.labos.platform.Ids
import com.labos.platform.Policy
import com.labos.platform.Purpose
import com.labos.platform.ResourceNotFound
import com.labos.platform.RetentionSchedule
import com.labos.platform.StaffNames
import com.labos.platform.nowMicros
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.ZoneOffset

/** A prescription with the name of who attached it, as the visit's screen shows it. */
internal data class PrescriptionDetails(
    val prescription: Prescription,
    val attachedByName: String?,
)

/** A prescription's file, exactly as attached. */
internal class PrescriptionFile(
    val prescription: Prescription,
    val content: ByteArray,
)

/**
 * A visit's prescriptions (REQ-ORDR-007, ADR-058): photos or PDFs of the doctor's slip, each kept
 * unchanged in write-once storage as long as the report, and opened by those who see the visit.
 */
@Service
internal class Prescriptions(
    private val entitlements: Entitlements,
    private val policy: Policy,
    private val visits: VisitRepository,
    private val prescriptions: PrescriptionRepository,
    private val files: FileStore,
    private val retention: RetentionSchedule,
    private val names: StaffNames,
    private val auditLog: AuditLog,
    private val clock: Clock,
) {
    /** Attaches [content] to visit [visitId]; the same bytes attached again give the prescription already there. */
    @Transactional
    fun attach(
        visitId: VisitId,
        content: ByteArray,
    ): PrescriptionDetails {
        entitlements.require(OrdersFeatures.VISITS)
        policy.require(OrdersPermissions.ATTACH_PRESCRIPTIONS, Purpose.CARE)
        val visit = visible(visitId, OrdersPermissions.ATTACH_PRESCRIPTIONS)
        val type = PrescriptionTerms.typeOf(content)
        val sha256 = PrescriptionTerms.sha256(content)
        prescriptions.lockVisit(visit.id)
        val attached = prescriptions.ofVisit(visit.id)
        attached.firstOrNull { it.sha256 == sha256 }?.let { return details(listOf(it)).single() }
        if (attached.size >= PrescriptionTerms.MAX_PER_VISIT) throw PrescriptionsFull()

        val id = PrescriptionId(Ids.new())
        val now = clock.nowMicros()
        val retainUntil = now.atOffset(ZoneOffset.UTC).plus(retention.keptFor(RETENTION_KEY)).toInstant()
        val file = files.store(PRESCRIPTIONS, "${visit.id}-$id.${type.extension}", content, retainUntil)
        val prescription =
            Prescription(id, visit.id, file, type, content.size, sha256, now, ActorContext.current().userId)
        prescriptions.insert(prescription)
        audit("orders.prescription.attached", prescription)
        return details(listOf(prescription)).single()
    }

    /** Visit [visitId]'s prescriptions, in the order they were attached. */
    @Transactional(readOnly = true)
    fun ofVisit(visitId: VisitId): List<PrescriptionDetails> {
        entitlements.requireReadable(OrdersFeatures.VISITS)
        policy.require(OrdersPermissions.VIEW_VISITS, Purpose.CARE)
        return details(prescriptions.ofVisit(visible(visitId, OrdersPermissions.VIEW_VISITS).id))
    }

    /** Prescription [id]'s file; opening it is audited, since it holds the patient's details. */
    @Transactional
    fun open(
        visitId: VisitId,
        id: PrescriptionId,
    ): PrescriptionFile {
        entitlements.requireReadable(OrdersFeatures.VISITS)
        policy.require(OrdersPermissions.VIEW_VISITS, Purpose.CARE)
        val visit = visible(visitId, OrdersPermissions.VIEW_VISITS)
        val prescription = prescriptions.find(visit.id, id) ?: throw ResourceNotFound("prescription")
        audit("orders.prescription.viewed", prescription)
        return PrescriptionFile(prescription, files.read(prescription.file))
    }

    /** Visit [id], when it is at a site where the staff member holds [permission]: a visit elsewhere is no visit to them. */
    private fun visible(
        id: VisitId,
        permission: String,
    ): Visit = visits.find(id)?.takeIf { policy.allows(permission, it.siteId) } ?: throw ResourceNotFound("visit")

    private fun details(list: List<Prescription>): List<PrescriptionDetails> {
        val staff = names.of(list.mapNotNull { it.attachedBy }.toSet())
        return list.map { PrescriptionDetails(it, it.attachedBy?.let(staff::get)) }
    }

    private fun audit(
        action: String,
        prescription: Prescription,
    ) {
        auditLog.record(
            AuditEntry(
                action,
                "orders.prescription",
                prescription.id.value,
                Purpose.CARE,
                detail =
                    mapOf(
                        "visitId" to prescription.visitId.value,
                        "contentType" to prescription.type.mediaType,
                        "sizeBytes" to prescription.sizeBytes,
                        "sha256" to prescription.sha256,
                    ),
            ),
        )
    }

    private companion object {
        val PRESCRIPTIONS = FileKind("prescriptions")

        /** The schedule keeps requisitions and prescriptions as long as the report. */
        const val RETENTION_KEY = "requisitions"
    }
}
