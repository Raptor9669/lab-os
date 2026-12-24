package com.labos.specimen.internal.web

import com.labos.connect.PrinterId
import com.labos.orders.VisitId
import com.labos.platform.Idempotency
import com.labos.platform.IdempotentResponse
import com.labos.platform.Purpose
import com.labos.platform.Requires
import com.labos.platform.SiteId
import com.labos.platform.UserId
import com.labos.platform.atUtc
import com.labos.platform.execute
import com.labos.specimen.internal.SpecimenPermissions
import com.labos.specimen.internal.app.BackEnterSamples
import com.labos.specimen.internal.app.BackEnteredTube
import com.labos.specimen.internal.app.DowntimeBlocks
import com.labos.specimen.internal.app.FindSpecimens
import com.labos.specimen.internal.db.DowntimeBlock
import com.labos.specimen.internal.domain.SampleId
import com.labos.specimen.internal.web.api.DowntimeApi
import com.labos.specimen.internal.web.api.model.BackEntryTube
import com.labos.specimen.internal.web.api.model.BackEntryTubeList
import com.labos.specimen.internal.web.api.model.Collector
import com.labos.specimen.internal.web.api.model.DowntimeBlockList
import com.labos.specimen.internal.web.api.model.DowntimeLabelPrint
import com.labos.specimen.internal.web.api.model.LabelPrinter
import com.labos.specimen.internal.web.api.model.NewBackEntry
import com.labos.specimen.internal.web.api.model.NewDowntimeBlock
import com.labos.specimen.internal.web.api.model.NewDowntimeLabelPrint
import com.labos.specimen.internal.web.api.model.SpecimenList
import com.labos.specimen.internal.web.api.model.Tube
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.RestController
import java.util.UUID
import com.labos.specimen.internal.web.api.model.DowntimeBlock as DowntimeBlockView

/** The downtime kit's labels, and back-entering an outage's samples (contract: contracts/openapi/specimen/specimen.yaml, ADR-092). */
@RestController
internal class DowntimeController(
    private val downtimeBlocks: DowntimeBlocks,
    private val backEntry: BackEnterSamples,
    private val findSpecimens: FindSpecimens,
    private val idempotency: Idempotency,
) : DowntimeApi {
    @Requires(SpecimenPermissions.MANAGE_DOWNTIME, Purpose.CARE)
    override fun listDowntimeBlocks(): ResponseEntity<DowntimeBlockList> =
        ResponseEntity.ok(DowntimeBlockList(downtimeBlocks.list().map { it.toView() }))

    @Requires(SpecimenPermissions.MANAGE_DOWNTIME, Purpose.CARE)
    override fun reserveDowntimeBlock(
        idempotencyKey: UUID,
        newDowntimeBlock: NewDowntimeBlock,
    ): ResponseEntity<DowntimeBlockView> =
        idempotency
            .execute(idempotencyKey, RESERVE, newDowntimeBlock) {
                IdempotentResponse.created(downtimeBlocks.reserve(SiteId(newDowntimeBlock.siteId), newDowntimeBlock.propertySize).toView())
            }.toResponseEntity()

    @Requires(SpecimenPermissions.MANAGE_DOWNTIME, Purpose.CARE)
    override fun printDowntimeLabels(
        blockId: UUID,
        idempotencyKey: UUID,
        newDowntimeLabelPrint: NewDowntimeLabelPrint,
    ): ResponseEntity<DowntimeLabelPrint> =
        idempotency
            .execute(idempotencyKey, PRINT, mapOf("block" to blockId, "print" to newDowntimeLabelPrint)) {
                val printed =
                    downtimeBlocks.print(
                        blockId,
                        PrinterId(newDowntimeLabelPrint.printerId),
                        newDowntimeLabelPrint.from,
                        newDowntimeLabelPrint.to,
                    )
                IdempotentResponse.created(
                    DowntimeLabelPrint(
                        printJobId = printed.printJob.value,
                        printer = LabelPrinter(printed.printer.id.value, printed.printer.name),
                        firstSampleId = printed.first.value,
                        lastSampleId = printed.last.value,
                    ),
                )
            }.toResponseEntity()

    @Requires(SpecimenPermissions.BACK_ENTER, Purpose.CARE)
    override fun getBackEntryTubes(visitId: UUID): ResponseEntity<BackEntryTubeList> {
        val plan = backEntry.plan(VisitId(visitId))
        return ResponseEntity.ok(
            BackEntryTubeList(
                occurredAt = plan.occurredAt.atUtc(),
                items = plan.tubes.map { BackEntryTube(it.position, Tube.forValue(it.tube.code), it.testNames, it.timing?.toView()) },
                collectors = plan.collectors.map { (id, name) -> Collector(id.value, name) },
            ),
        )
    }

    @Requires(SpecimenPermissions.BACK_ENTER, Purpose.CARE)
    override fun backEnterSpecimens(
        visitId: UUID,
        idempotencyKey: UUID,
        newBackEntry: NewBackEntry,
    ): ResponseEntity<SpecimenList> =
        idempotency
            .execute(idempotencyKey, BACK_ENTER, mapOf("visit" to visitId, "entry" to newBackEntry)) {
                val entered =
                    newBackEntry.samples.map {
                        BackEnteredTube(
                            position = it.position,
                            sampleId = it.sampleId,
                            collectedAt = it.collectedAt.toInstant(),
                            receivedAt = it.receivedAt.toInstant(),
                            collectedBy = it.collectedBy?.let(::UserId),
                        )
                    }
                val made = backEntry.enter(VisitId(visitId), entered)
                IdempotentResponse.created(SpecimenList(findSpecimens.details(made).map { it.toView() }))
            }.toResponseEntity()

    private fun DowntimeBlock.toView(): DowntimeBlockView =
        DowntimeBlockView(
            id = id,
            siteId = siteId.value,
            firstSampleId = SampleId.of(first).value,
            lastSampleId = SampleId.of(last).value,
            propertySize = size,
            used = used,
            createdAt = createdAt.atUtc(),
        )

    private companion object {
        const val RESERVE = "specimen.downtime-blocks.create"
        const val PRINT = "specimen.downtime-label-prints.create"
        const val BACK_ENTER = "specimen.back-entries.create"
    }
}
