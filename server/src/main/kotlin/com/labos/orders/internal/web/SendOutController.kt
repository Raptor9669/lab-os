package com.labos.orders.internal.web

import com.labos.orders.OrderItemId
import com.labos.orders.internal.OrdersPermissions
import com.labos.orders.internal.app.NewReferenceLab
import com.labos.orders.internal.app.ReferenceLabs
import com.labos.orders.internal.app.SendOutDetails
import com.labos.orders.internal.app.SendOuts
import com.labos.orders.internal.domain.ReferenceLab
import com.labos.orders.internal.domain.ReferenceLabId
import com.labos.orders.internal.domain.SendOutId
import com.labos.orders.internal.domain.SendOutStatus
import com.labos.orders.internal.web.api.ReferenceLabsApi
import com.labos.orders.internal.web.api.SendOutsApi
import com.labos.orders.internal.web.api.model.NewSendOut
import com.labos.orders.internal.web.api.model.NewSendOutReturn
import com.labos.orders.internal.web.api.model.PrescriptionType
import com.labos.orders.internal.web.api.model.ReferenceLabList
import com.labos.orders.internal.web.api.model.SendOutList
import com.labos.orders.internal.web.api.model.SendOutReceipt
import com.labos.orders.internal.web.api.model.SendOutVisit
import com.labos.platform.Idempotency
import com.labos.platform.IdempotentResponse
import com.labos.platform.Purpose
import com.labos.platform.Requires
import com.labos.platform.atUtc
import com.labos.platform.execute
import org.springframework.core.convert.converter.Converter
import org.springframework.core.io.Resource
import org.springframework.http.ResponseEntity
import org.springframework.stereotype.Component
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.multipart.MultipartFile
import java.util.UUID
import com.labos.orders.internal.web.api.model.NewReferenceLab as NewReferenceLabView
import com.labos.orders.internal.web.api.model.ReferenceLab as ReferenceLabView
import com.labos.orders.internal.web.api.model.SendOut as SendOutView
import com.labos.orders.internal.web.api.model.SendOutReturn as SendOutReturnView
import com.labos.orders.internal.web.api.model.SendOutStatus as SendOutStatusView

/** Reference labs and the tests sent to them (contract: contracts/openapi/orders/orders.yaml, ADR-066). */
@RestController
internal class SendOutController(
    private val referenceLabs: ReferenceLabs,
    private val sendOuts: SendOuts,
    private val idempotency: Idempotency,
) : ReferenceLabsApi,
    SendOutsApi {
    @Requires(OrdersPermissions.SEND_OUT, Purpose.CARE)
    override fun listReferenceLabs(): ResponseEntity<ReferenceLabList> =
        ResponseEntity.ok(ReferenceLabList(referenceLabs.inUse().map { it.toView() }))

    @Requires(OrdersPermissions.MANAGE_REFERENCE_LABS, Purpose.CARE)
    override fun createReferenceLab(
        idempotencyKey: UUID,
        newReferenceLab: NewReferenceLabView,
    ): ResponseEntity<ReferenceLabView> =
        idempotency
            .execute(idempotencyKey, ADD_REFERENCE_LAB, newReferenceLab) {
                val request = NewReferenceLab(newReferenceLab.name, newReferenceLab.city, newReferenceLab.accreditation)
                IdempotentResponse.created(referenceLabs.add(request).toView())
            }.toResponseEntity()

    @Requires(OrdersPermissions.MANAGE_REFERENCE_LABS, Purpose.CARE)
    override fun retireReferenceLab(referenceLabId: UUID): ResponseEntity<ReferenceLabView> =
        ResponseEntity.ok(referenceLabs.retire(ReferenceLabId(referenceLabId)).toView())

    @Requires(OrdersPermissions.SEND_OUT, Purpose.CARE)
    override fun listSendOuts(status: SendOutStatusView): ResponseEntity<SendOutList> =
        sendOuts.list(SendOutStatus.fromCode(status.value)).let { listed ->
            ResponseEntity.ok(SendOutList(listed.items.map { it.toView() }, listed.more))
        }

    @Requires(OrdersPermissions.SEND_OUT, Purpose.CARE)
    override fun sendOut(
        idempotencyKey: UUID,
        newSendOut: NewSendOut,
    ): ResponseEntity<SendOutList> =
        idempotency
            .execute(idempotencyKey, SEND_OUT, newSendOut) {
                val sent =
                    sendOuts.send(newSendOut.orderItemIds.map(::OrderItemId), ReferenceLabId(newSendOut.referenceLabId), newSendOut.note)
                IdempotentResponse.created(SendOutList(sent.map { it.toView() }))
            }.toResponseEntity()

    @Requires(OrdersPermissions.SEND_OUT, Purpose.CARE)
    override fun receiveSendOut(
        sendOutId: UUID,
        file: MultipartFile,
        reference: String?,
    ): ResponseEntity<SendOutView> = ResponseEntity.ok(sendOuts.receive(SendOutId(sendOutId), file.bytes, reference).toView())

    @Requires(OrdersPermissions.SEND_OUT, Purpose.CARE)
    override fun returnSendOut(
        sendOutId: UUID,
        newSendOutReturn: NewSendOutReturn,
    ): ResponseEntity<SendOutView> = ResponseEntity.ok(sendOuts.giveBack(SendOutId(sendOutId), newSendOutReturn.reason).toView())

    @Requires(OrdersPermissions.SEND_OUT, Purpose.CARE)
    override fun getSendOutReport(sendOutId: UUID): ResponseEntity<Resource> {
        val file = sendOuts.open(SendOutId(sendOutId))
        return InlineFiles.of(file.report.type, "reference-report-${file.sendOut.id}", file.content)
    }

    private fun ReferenceLab.toView(): ReferenceLabView =
        ReferenceLabView(
            id = id.value,
            name = name,
            city = city,
            accreditation = accreditation,
            createdAt = createdAt.atUtc(),
            retiredAt = retiredAt?.atUtc(),
        )

    private fun SendOutDetails.toView(): SendOutView {
        val sendOut = listed.sendOut
        return SendOutView(
            id = sendOut.id.value,
            orderItemId = sendOut.orderItemId.value,
            testCode = listed.testCode,
            testName = listed.testName,
            visit = SendOutVisit(id = sendOut.visitId.value, number = listed.visitNumber, patientName = listed.patientName),
            referenceLab = sendOut.referenceLab.toView(),
            status = SendOutStatusView.forValue(sendOut.status.code),
            note = sendOut.note,
            dispatchedAt = sendOut.dispatchedAt.atUtc(),
            dispatchedBy = sendOut.dispatchedBy?.let(staffNames::get),
            received =
                sendOut.report?.let { report ->
                    SendOutReceipt(
                        at = report.receivedAt.atUtc(),
                        by = report.receivedBy?.let(staffNames::get),
                        reference = report.reference,
                        contentType = PrescriptionType.forValue(report.type.mediaType),
                        sizeBytes = report.sizeBytes,
                    )
                },
            returned =
                sendOut.returned?.let {
                    SendOutReturnView(at = it.at.atUtc(), by = it.by?.let(staffNames::get), reason = it.reason)
                },
        )
    }

    private companion object {
        const val ADD_REFERENCE_LAB = "orders.reference-labs.create"
        const val SEND_OUT = "orders.send-outs.create"
    }
}

/** Reads the send-outs list's status filter as the contract writes it. */
@Component
internal class SendOutStatusConverter : Converter<String, SendOutStatusView> {
    override fun convert(source: String): SendOutStatusView = SendOutStatusView.forValue(source)
}
