package com.labos.orders.internal.app

import com.labos.orders.OrderItemId
import com.labos.orders.internal.OrdersFeatures
import com.labos.orders.internal.OrdersPermissions
import com.labos.orders.internal.db.ListedSendOut
import com.labos.orders.internal.db.OrderItemRepository
import com.labos.orders.internal.db.SendOutRepository
import com.labos.orders.internal.db.VisitRepository
import com.labos.orders.internal.domain.InvalidSendOut
import com.labos.orders.internal.domain.NotInProcess
import com.labos.orders.internal.domain.OrderItemMove
import com.labos.orders.internal.domain.OrderItemStatus
import com.labos.orders.internal.domain.PrescriptionTerms
import com.labos.orders.internal.domain.ReferenceLabId
import com.labos.orders.internal.domain.SendOut
import com.labos.orders.internal.domain.SendOutId
import com.labos.orders.internal.domain.SendOutPast
import com.labos.orders.internal.domain.SendOutReceived
import com.labos.orders.internal.domain.SendOutReport
import com.labos.orders.internal.domain.SendOutReturn
import com.labos.orders.internal.domain.SendOutStatus
import com.labos.orders.internal.domain.SendOutTerms
import com.labos.orders.internal.domain.Visit
import com.labos.platform.ActorContext
import com.labos.platform.AuditEntry
import com.labos.platform.AuditLog
import com.labos.platform.Entitlements
import com.labos.platform.FieldError
import com.labos.platform.FileKind
import com.labos.platform.FileStore
import com.labos.platform.Ids
import com.labos.platform.Listing
import com.labos.platform.Policy
import com.labos.platform.Purpose
import com.labos.platform.ResourceNotFound
import com.labos.platform.RetentionSchedule
import com.labos.platform.Sites
import com.labos.platform.StaffNames
import com.labos.platform.UserId
import com.labos.platform.nowMicros
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.ZoneOffset

/** A send-out as the bench sees it, with the names of the staff who dispatched and received it. */
internal data class SendOutDetails(
    val listed: ListedSendOut,
    val staffNames: Map<UserId, String>,
)

/** A reference lab's report, exactly as recorded. */
internal class SendOutReportFile(
    val sendOut: SendOut,
    val report: SendOutReport,
    val content: ByteArray,
)

/**
 * Tests sent to reference labs (REQ-ORDR-009, ADR-066): the bench sends out tests whose sample is
 * accepted, and records the report each reference lab sends back, kept unchanged as long as ours, or
 * that the test came back undone (REQ-ORDR-024, ADR-143).
 */
@Service
internal class SendOuts(
    private val entitlements: Entitlements,
    private val policy: Policy,
    private val visits: VisitRepository,
    private val orderItems: OrderItemRepository,
    private val sendOuts: SendOutRepository,
    private val sites: Sites,
    private val files: FileStore,
    private val retention: RetentionSchedule,
    private val names: StaffNames,
    private val auditLog: AuditLog,
    private val clock: Clock,
) {
    /** Sends [items], all of one visit and in process, to reference lab [lab], with [note]. */
    @Transactional
    fun send(
        items: List<OrderItemId>,
        lab: ReferenceLabId,
        note: String?,
    ): List<SendOutDetails> {
        allowed()
        val kept = SendOutTerms.note(note)
        val chosen = items.distinct()
        val visit = heldVisit(chosen)
        val referenceLab =
            sendOuts.findReferenceLab(lab)?.takeIf { it.retiredAt == null }
                ?: throw InvalidSendOut(listOf(FieldError("referenceLabId", "Unknown")))
        if (visit.items.filter { it.id in chosen }.any { it.status != OrderItemStatus.IN_PROCESS }) throw NotInProcess()
        // One whose values were withdrawn is in process, and still at its reference lab until the bench takes it back.
        if (sendOuts.ofItems(chosen).isNotEmpty()) throw NotInProcess()
        val now = clock.nowMicros()
        val by = ActorContext.current().userId
        val sent =
            chosen.map { item ->
                SendOut(SendOutId(Ids.new()), item, visit.id, visit.siteId, referenceLab, kept, now, by)
            }
        sendOuts.insert(sent)
        orderItems.move(chosen, OrderItemMove.SEND_OUT)
        sent.forEach {
            audit(
                "orders.send-out.dispatched",
                it,
                mapOf(
                    "orderItemId" to it.orderItemId.value,
                    "referenceLab" to referenceLab.id.value,
                ),
            )
        }
        return details(sendOuts.ofItems(chosen))
    }

    /**
     * Records [content] as the reference lab's report for send-out [id], with its [reference]; the
     * same file again changes nothing, and the test moves to result received.
     */
    @Transactional
    fun receive(
        id: SendOutId,
        content: ByteArray,
        reference: String?,
    ): SendOutDetails {
        allowed()
        val listed = held(id)
        val kept = SendOutTerms.reference(reference)
        val type = SendOutTerms.typeOf(content)
        val sha256 = PrescriptionTerms.sha256(content)
        listed.sendOut.report?.let { if (it.sha256 == sha256) return details(listOf(listed)).single() else throw SendOutReceived() }
        val sendOut = listed.sendOut
        if (sendOut.returned != null) throw SendOutPast()
        val now = clock.nowMicros()
        val retainUntil = now.atOffset(ZoneOffset.UTC).plus(retention.keptFor(RETENTION_KEY)).toInstant()
        val file = files.store(REPORTS, "${sendOut.visitId}-${sendOut.id}.${type.extension}", content, retainUntil)
        val report = SendOutReport(file, type, content.size, sha256, kept, now, ActorContext.current().userId)
        sendOuts.receive(sendOut.id, report)
        orderItems.move(listOf(sendOut.orderItemId), OrderItemMove.RECEIVE_RESULT)
        audit("orders.send-out.received", sendOut, mapOf("contentType" to type.mediaType, "sizeBytes" to content.size, "sha256" to sha256))
        return details(listOf(checkNotNull(sendOuts.find(sendOut.id)))).single()
    }

    /**
     * Records, with [reason], that the test of send-out [id] wasn't done there: the sample was lost or
     * refused, or it went to the wrong lab. The bench has the test again, to do or to send out. One
     * that came back already changes nothing.
     */
    @Transactional
    fun giveBack(
        id: SendOutId,
        reason: String,
    ): SendOutDetails {
        allowed()
        val kept = SendOutTerms.returnReason(reason)
        val listed = held(id)
        val sendOut = listed.sendOut
        if (sendOut.returned != null) return details(listOf(listed)).single()
        val status = orderItems.lockStatuses(listOf(sendOut.orderItemId))[sendOut.orderItemId]
        // A test whose values from there were withdrawn is at the bench already, with its send-out still open (ADR-144).
        if (status != OrderItemStatus.IN_PROCESS && status !in OrderItemMove.RECALL.from) throw SendOutPast()
        sendOuts.giveBack(sendOut.id, SendOutReturn(clock.nowMicros(), ActorContext.current().userId, kept))
        orderItems.move(listOf(sendOut.orderItemId), OrderItemMove.RECALL)
        audit("orders.send-out.returned", sendOut, mapOf("reason" to kept))
        return details(listOf(checkNotNull(sendOuts.find(sendOut.id)))).single()
    }

    /** The send-outs in [status] at the sites where the staff member sends tests out. */
    @Transactional(readOnly = true)
    fun list(status: SendOutStatus): Listing<SendOutDetails> {
        allowed()
        val atSites = sites.all().map { it.id }.filter { policy.allows(OrdersPermissions.SEND_OUT, it) }
        if (atSites.isEmpty()) return Listing.none()
        return Listing.first(SendOutTerms.MAX_LISTED) { sendOuts.list(status, atSites, it) }.map(::details)
    }

    /** Send-out [id]'s report; opening it is audited, since it holds the patient's results. */
    @Transactional
    fun open(id: SendOutId): SendOutReportFile {
        allowed()
        val sendOut = held(id).sendOut
        val report = sendOut.report ?: throw ResourceNotFound("report")
        audit("orders.send-out.report-viewed", sendOut, mapOf("sha256" to report.sha256))
        return SendOutReportFile(sendOut, report, files.read(report.file))
    }

    /**
     * The one visit of [items], with [items] held still until the transaction ends, so a test is
     * sent out once however many ask at a time; when it is at a site where the staff member sends
     * tests out.
     */
    private fun heldVisit(items: List<OrderItemId>): Visit {
        val owners = orderItems.lock(items)
        if (owners.size < items.size) throw ResourceNotFound("test")
        val visitId = owners.values.toSet().singleOrNull() ?: throw InvalidSendOut(listOf(FieldError("orderItemIds", "Visits")))
        return visits.find(visitId)?.takeIf { policy.allows(OrdersPermissions.SEND_OUT, it.siteId) } ?: throw ResourceNotFound("test")
    }

    private fun allowed() {
        entitlements.require(OrdersFeatures.VISITS)
        policy.require(OrdersPermissions.SEND_OUT, Purpose.CARE)
    }

    /** Send-out [id], held still until the transaction ends, when it is at a site where the staff member sends tests out. */
    private fun held(id: SendOutId): ListedSendOut =
        sendOuts.lockAndFind(id)?.takeIf { policy.allows(OrdersPermissions.SEND_OUT, it.sendOut.siteId) }
            ?: throw ResourceNotFound("send-out")

    private fun details(list: List<ListedSendOut>): List<SendOutDetails> {
        val staff =
            names.of(
                list.flatMap {
                    listOfNotNull(it.sendOut.dispatchedBy, it.sendOut.report?.receivedBy, it.sendOut.returned?.by)
                }.toSet(),
            )
        return list.map { SendOutDetails(it, staff) }
    }

    private fun audit(
        action: String,
        sendOut: SendOut,
        detail: Map<String, Any>,
    ) {
        auditLog.record(
            AuditEntry(action, "orders.send-out", sendOut.id.value, Purpose.CARE, detail = detail + ("visitId" to sendOut.visitId.value)),
        )
    }

    private companion object {
        val REPORTS = FileKind("send-out-reports")

        /** A reference lab's report is kept as long as ours. */
        const val RETENTION_KEY = "reports"
    }
}
