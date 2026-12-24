package com.labos.specimen.internal.web

import com.labos.catalog.Tube
import com.labos.platform.Idempotency
import com.labos.platform.IdempotentResponse
import com.labos.platform.Requires
import com.labos.platform.SiteId
import com.labos.platform.execute
import com.labos.specimen.SpecimenId
import com.labos.specimen.internal.SpecimenPermissions
import com.labos.specimen.internal.app.Disposals
import com.labos.specimen.internal.app.FindSpecimens
import com.labos.specimen.internal.app.Racks
import com.labos.specimen.internal.app.Storing
import com.labos.specimen.internal.domain.RackId
import com.labos.specimen.internal.domain.RackTemperature
import com.labos.specimen.internal.domain.WasteCategory
import com.labos.specimen.internal.web.api.RacksApi
import com.labos.specimen.internal.web.api.StorageApi
import com.labos.specimen.internal.web.api.model.NewDisposal
import com.labos.specimen.internal.web.api.model.NewStorage
import com.labos.specimen.internal.web.api.model.Rack
import com.labos.specimen.internal.web.api.model.RackContents
import com.labos.specimen.internal.web.api.model.RackList
import com.labos.specimen.internal.web.api.model.Retention
import com.labos.specimen.internal.web.api.model.SpecimenList
import com.labos.specimen.internal.web.api.model.TubeRetention
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.RestController
import java.util.UUID
import com.labos.specimen.internal.app.NewRack as NewRackRequest
import com.labos.specimen.internal.web.api.model.NewRack as NewRackView
import com.labos.specimen.internal.web.api.model.Specimen as SpecimenView
import com.labos.specimen.internal.web.api.model.Tube as TubeView

/** Racks, storing samples in them, retention and disposal (contract: contracts/openapi/specimen/specimen.yaml, ADR-064). */
@RestController
internal class StorageController(
    private val racks: Racks,
    private val storing: Storing,
    private val disposals: Disposals,
    private val findSpecimens: FindSpecimens,
    private val idempotency: Idempotency,
) : RacksApi,
    StorageApi {
    @Requires(SpecimenPermissions.VIEW_SAMPLES)
    override fun listRacks(siteId: UUID?): ResponseEntity<RackList> =
        ResponseEntity.ok(RackList(racks.list(siteId?.let(::SiteId)).map { it.toView() }))

    @Requires(SpecimenPermissions.MANAGE_RACKS)
    override fun createRack(
        idempotencyKey: UUID,
        newRack: NewRackView,
    ): ResponseEntity<Rack> =
        idempotency
            .execute(idempotencyKey, CREATE_RACK, newRack) {
                val request =
                    NewRackRequest(
                        siteId = SiteId(newRack.siteId),
                        name = newRack.name,
                        rows = newRack.rows,
                        columns = newRack.columns,
                        temperature = RackTemperature.fromCode(newRack.temperature.value),
                    )
                IdempotentResponse.created(racks.add(request).toView())
            }.toResponseEntity()

    @Requires(SpecimenPermissions.VIEW_SAMPLES)
    override fun getRack(rackId: UUID): ResponseEntity<RackContents> = ResponseEntity.ok(racks.get(RackId(rackId)).toView())

    @Requires(SpecimenPermissions.MANAGE_RACKS)
    override fun retireRack(rackId: UUID): ResponseEntity<Rack> = ResponseEntity.ok(racks.retire(RackId(rackId)).toView())

    @Requires(SpecimenPermissions.STORE)
    override fun storeSpecimen(
        specimenId: UUID,
        newStorage: NewStorage,
    ): ResponseEntity<SpecimenView> {
        val stored = storing.store(SpecimenId(specimenId), RackId(newStorage.rackId), newStorage.position)
        return ResponseEntity.ok(findSpecimens.details(listOf(stored)).single().toView())
    }

    @Requires(SpecimenPermissions.VIEW_SAMPLES)
    override fun getRetention(): ResponseEntity<Retention> = ResponseEntity.ok(disposals.retention().toView())

    @Requires(SpecimenPermissions.MANAGE_RACKS)
    override fun setRetention(retention: Retention): ResponseEntity<Retention> {
        val days = retention.items.map { checkNotNull(Tube.fromCode(it.tube.value)) to it.days }
        return ResponseEntity.ok(disposals.setRetention(days).toView())
    }

    @Requires(SpecimenPermissions.DISPOSE)
    override fun listDisposalsDue(siteId: UUID?): ResponseEntity<SpecimenList> =
        disposals.due(siteId?.let(::SiteId)).let { due ->
            ResponseEntity.ok(SpecimenList(due.items.map { it.toView() }, more = due.more))
        }

    @Requires(SpecimenPermissions.DISPOSE)
    override fun disposeSpecimens(
        idempotencyKey: UUID,
        newDisposal: NewDisposal,
    ): ResponseEntity<SpecimenList> =
        idempotency
            .execute(idempotencyKey, DISPOSE, newDisposal) {
                val disposed =
                    disposals.dispose(newDisposal.specimenIds.map(::SpecimenId), WasteCategory.fromCode(newDisposal.category.value))
                IdempotentResponse.created(SpecimenList(findSpecimens.details(disposed).map { it.toView() }))
            }.toResponseEntity()

    private fun Map<Tube, Int?>.toView(): Retention =
        Retention(map { (tube, days) -> TubeRetention(tube = TubeView.forValue(tube.code), days = days) })

    private companion object {
        const val CREATE_RACK = "specimen.racks.create"
        const val DISPOSE = "specimen.disposals.create"
    }
}
