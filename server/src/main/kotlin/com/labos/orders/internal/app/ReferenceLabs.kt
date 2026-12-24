package com.labos.orders.internal.app

import com.labos.orders.internal.OrdersFeatures
import com.labos.orders.internal.OrdersPermissions
import com.labos.orders.internal.db.SendOutRepository
import com.labos.orders.internal.domain.ReferenceLab
import com.labos.orders.internal.domain.ReferenceLabDetails
import com.labos.orders.internal.domain.ReferenceLabId
import com.labos.platform.ActorContext
import com.labos.platform.AuditEntry
import com.labos.platform.AuditLog
import com.labos.platform.Entitlements
import com.labos.platform.Ids
import com.labos.platform.Policy
import com.labos.platform.Purpose
import com.labos.platform.ResourceNotFound
import com.labos.platform.nowMicros
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

/** A reference lab as asked to be added. */
internal data class NewReferenceLab(
    val name: String,
    val city: String?,
    val accreditation: String?,
)

/** The labs the lab sends tests to (REQ-ORDR-008, ADR-066): the lab admin adds them and retires them. */
@Service
internal class ReferenceLabs(
    private val entitlements: Entitlements,
    private val policy: Policy,
    private val sendOuts: SendOutRepository,
    private val auditLog: AuditLog,
    private val clock: Clock,
) {
    /** The reference labs in use, by name, for those who send tests out. */
    @Transactional(readOnly = true)
    fun inUse(): List<ReferenceLab> {
        entitlements.requireReadable(OrdersFeatures.VISITS)
        policy.require(OrdersPermissions.SEND_OUT, Purpose.CARE)
        return sendOuts.referenceLabsInUse()
    }

    @Transactional
    fun add(request: NewReferenceLab): ReferenceLab {
        entitlements.require(OrdersFeatures.VISITS)
        policy.require(OrdersPermissions.MANAGE_REFERENCE_LABS, Purpose.CARE)
        sendOuts.lockReferenceLabs()
        val details = ReferenceLabDetails.of(request.name, request.city, request.accreditation, sendOuts::nameTaken)
        val lab =
            ReferenceLab(
                id = ReferenceLabId(Ids.new()),
                name = details.name,
                city = details.city,
                accreditation = details.accreditation,
                createdAt = clock.nowMicros(),
                createdBy = ActorContext.current().userId,
            )
        sendOuts.insert(lab)
        audit("orders.reference-lab.added", lab)
        return lab
    }

    /** Retires reference lab [id]; one retired already stays as it is. */
    @Transactional
    fun retire(id: ReferenceLabId): ReferenceLab {
        entitlements.require(OrdersFeatures.VISITS)
        policy.require(OrdersPermissions.MANAGE_REFERENCE_LABS, Purpose.CARE)
        sendOuts.lockReferenceLabs()
        val lab = sendOuts.findReferenceLab(id) ?: throw ResourceNotFound("reference lab")
        if (lab.retiredAt != null) return lab
        sendOuts.retire(lab.id, clock.nowMicros(), ActorContext.current().userId)
        audit("orders.reference-lab.retired", lab)
        return checkNotNull(sendOuts.findReferenceLab(id))
    }

    private fun audit(
        action: String,
        lab: ReferenceLab,
    ) {
        auditLog.record(AuditEntry(action, "orders.reference-lab", lab.id.value, Purpose.CARE, detail = mapOf("name" to lab.name)))
    }
}
