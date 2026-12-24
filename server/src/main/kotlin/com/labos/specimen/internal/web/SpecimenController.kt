package com.labos.specimen.internal.web

import com.labos.catalog.SampleTemperature
import com.labos.connect.PrinterId
import com.labos.orders.VisitId
import com.labos.platform.Idempotency
import com.labos.platform.IdempotentResponse
import com.labos.platform.Purpose
import com.labos.platform.Requires
import com.labos.platform.SiteId
import com.labos.platform.execute
import com.labos.specimen.SampleRemark
import com.labos.specimen.SpecimenId
import com.labos.specimen.internal.SpecimenPermissions
import com.labos.specimen.internal.app.FindSpecimens
import com.labos.specimen.internal.app.MakeLabels
import com.labos.specimen.internal.app.PrintLabels
import com.labos.specimen.internal.app.RecordStep
import com.labos.specimen.internal.app.SendSample
import com.labos.specimen.internal.app.SpecimenDetails
import com.labos.specimen.internal.domain.SpecimenStep
import com.labos.specimen.internal.web.api.SpecimensApi
import com.labos.specimen.internal.web.api.model.LabelPrint
import com.labos.specimen.internal.web.api.model.NewAcceptance
import com.labos.specimen.internal.web.api.model.NewLabelPrint
import com.labos.specimen.internal.web.api.model.NewSending
import com.labos.specimen.internal.web.api.model.NewSpecimens
import com.labos.specimen.internal.web.api.model.Specimen
import com.labos.specimen.internal.web.api.model.SpecimenList
import com.labos.specimen.internal.web.api.model.WaitingStep
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.RestController
import java.util.UUID

/** Visits' samples and the steps each one goes through (contract: contracts/openapi/specimen/specimen.yaml, ADR-041). */
@RestController
internal class SpecimenController(
    private val makeLabels: MakeLabels,
    private val recordStep: RecordStep,
    private val sendSample: SendSample,
    private val printLabels: PrintLabels,
    private val findSpecimens: FindSpecimens,
    private val idempotency: Idempotency,
) : SpecimensApi {
    @Requires(SpecimenPermissions.MAKE_LABELS)
    override fun createSpecimens(
        idempotencyKey: UUID,
        newSpecimens: NewSpecimens,
    ): ResponseEntity<SpecimenList> =
        idempotency
            .execute(idempotencyKey, CREATE_SPECIMENS, newSpecimens) {
                IdempotentResponse.created(findSpecimens.details(makeLabels.make(VisitId(newSpecimens.visitId))).toListView())
            }.toResponseEntity()

    @Requires(SpecimenPermissions.MAKE_LABELS)
    override fun printLabels(
        idempotencyKey: UUID,
        newLabelPrint: NewLabelPrint,
    ): ResponseEntity<LabelPrint> =
        idempotency
            .execute(idempotencyKey, PRINT_LABELS, newLabelPrint) {
                val printed =
                    printLabels.print(
                        VisitId(newLabelPrint.visitId),
                        PrinterId(newLabelPrint.printerId),
                        newLabelPrint.specimenIds?.mapTo(LinkedHashSet(), ::SpecimenId),
                    )
                IdempotentResponse.created(printed.toView())
            }.toResponseEntity()

    @Requires(SpecimenPermissions.VIEW_SAMPLES)
    override fun getSpecimen(
        specimenId: UUID,
    ): ResponseEntity<Specimen> = ResponseEntity.ok(findSpecimens.get(SpecimenId(specimenId)).toView())

    @Requires(SpecimenPermissions.VIEW_SAMPLES)
    override fun listSpecimens(
        visitId: UUID?,
        sampleId: String?,
    ): ResponseEntity<SpecimenList> = ResponseEntity.ok(findSpecimens.search(visitId?.let(::VisitId), sampleId).toListView())

    @Requires(SpecimenPermissions.VIEW_SAMPLES)
    override fun listWaitingSpecimens(
        siteId: UUID,
        step: WaitingStep,
    ): ResponseEntity<SpecimenList> =
        findSpecimens.waitingFor(SpecimenStep.valueOf(step.value.uppercase()), SiteId(siteId)).let { listed ->
            ResponseEntity.ok(SpecimenList(listed.items.map { it.toView() }, listed.more))
        }

    @Requires(SpecimenPermissions.COLLECT)
    override fun recordCollection(specimenId: UUID): ResponseEntity<Specimen> = step(specimenId, SpecimenStep.COLLECTION)

    @Requires(SpecimenPermissions.SEND)
    override fun recordSending(
        specimenId: UUID,
        newSending: NewSending,
    ): ResponseEntity<Specimen> {
        val temperature = checkNotNull(SampleTemperature.fromCode(newSending.temperature.value)) { "The contract names every temperature" }
        return ResponseEntity.ok(findSpecimens.details(listOf(sendSample.send(SpecimenId(specimenId), temperature))).single().toView())
    }

    @Requires(SpecimenPermissions.RECEIVE)
    override fun recordReceipt(specimenId: UUID): ResponseEntity<Specimen> = step(specimenId, SpecimenStep.RECEIPT)

    @Requires(SpecimenPermissions.ACCEPT)
    override fun recordAcceptance(
        specimenId: UUID,
        newAcceptance: NewAcceptance?,
    ): ResponseEntity<Specimen> =
        step(
            specimenId,
            SpecimenStep.ACCEPTANCE,
            newAcceptance?.remarks.orEmpty().mapTo(LinkedHashSet()) { SampleRemark.fromCode(it.value) },
        )

    private fun step(
        specimenId: UUID,
        step: SpecimenStep,
        remarks: Set<SampleRemark> = emptySet(),
    ): ResponseEntity<Specimen> =
        ResponseEntity.ok(
            findSpecimens.details(listOf(recordStep.record(SpecimenId(specimenId), step, remarks))).single().toView(),
        )

    private fun List<SpecimenDetails>.toListView(): SpecimenList = SpecimenList(map { it.toView() })

    private companion object {
        const val CREATE_SPECIMENS = "specimen.specimens.create"
        const val PRINT_LABELS = "specimen.label-prints.create"
    }
}
