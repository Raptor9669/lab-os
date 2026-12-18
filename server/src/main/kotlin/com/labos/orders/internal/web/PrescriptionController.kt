package com.labos.orders.internal.web

import com.labos.orders.VisitId
import com.labos.orders.internal.OrdersPermissions
import com.labos.orders.internal.app.PrescriptionDetails
import com.labos.orders.internal.app.Prescriptions
import com.labos.orders.internal.domain.PrescriptionId
import com.labos.orders.internal.domain.PrescriptionTerms
import com.labos.orders.internal.web.api.PrescriptionsApi
import com.labos.orders.internal.web.api.model.Prescription
import com.labos.orders.internal.web.api.model.PrescriptionList
import com.labos.platform.Idempotency
import com.labos.platform.IdempotentResponse
import com.labos.platform.Purpose
import com.labos.platform.Requires
import com.labos.platform.atUtc
import com.labos.platform.execute
import org.springframework.core.io.Resource
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.multipart.MultipartFile
import java.util.UUID
import com.labos.orders.internal.web.api.model.PrescriptionType as PrescriptionTypeView

/** A visit's prescriptions (contract: contracts/openapi/orders/orders.yaml, ADR-058). */
@RestController
internal class PrescriptionController(
    private val prescriptions: Prescriptions,
    private val idempotency: Idempotency,
) : PrescriptionsApi {
    @Requires(OrdersPermissions.ATTACH_PRESCRIPTIONS, Purpose.CARE)
    override fun attachPrescription(
        visitId: UUID,
        idempotencyKey: UUID,
        file: MultipartFile,
    ): ResponseEntity<Prescription> {
        val content = file.bytes
        val request = mapOf("visitId" to visitId, "sha256" to PrescriptionTerms.sha256(content))
        return idempotency
            .execute(idempotencyKey, ATTACH_OPERATION, request) {
                IdempotentResponse.created(prescriptions.attach(VisitId(visitId), content).toView())
            }.toResponseEntity()
    }

    @Requires(OrdersPermissions.VIEW_VISITS, Purpose.CARE)
    override fun listPrescriptions(visitId: UUID): ResponseEntity<PrescriptionList> =
        ResponseEntity.ok(
            PrescriptionList(
                items = prescriptions.ofVisit(VisitId(visitId)).map { it.toView() },
                maxFiles = PrescriptionTerms.MAX_PER_VISIT,
            ),
        )

    /** The file as attached (ADR-058). */
    @Requires(OrdersPermissions.VIEW_VISITS, Purpose.CARE)
    override fun getPrescriptionFile(
        visitId: UUID,
        prescriptionId: UUID,
    ): ResponseEntity<Resource> {
        val file = prescriptions.open(VisitId(visitId), PrescriptionId(prescriptionId))
        return InlineFiles.of(file.prescription.type, "prescription-${file.prescription.id}", file.content)
    }

    private fun PrescriptionDetails.toView(): Prescription =
        Prescription(
            id = prescription.id.value,
            visitId = prescription.visitId.value,
            contentType = PrescriptionTypeView.forValue(prescription.type.mediaType),
            sizeBytes = prescription.sizeBytes,
            attachedAt = prescription.attachedAt.atUtc(),
            attachedByName = attachedByName,
        )

    private companion object {
        const val ATTACH_OPERATION = "orders.prescription.attach"
    }
}
