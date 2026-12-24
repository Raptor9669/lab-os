package com.labos.statutory.internal.web

import com.labos.platform.ETags
import com.labos.platform.Idempotency
import com.labos.platform.IdempotentResponse
import com.labos.platform.Purpose
import com.labos.platform.Requires
import com.labos.platform.SiteId
import com.labos.platform.StaffNames
import com.labos.platform.UserId
import com.labos.platform.atUtc
import com.labos.platform.execute
import com.labos.statutory.internal.StatutoryPermissions
import com.labos.statutory.internal.app.FindWaste
import com.labos.statutory.internal.app.KeepWasteRegister
import com.labos.statutory.internal.domain.ClosedBag
import com.labos.statutory.internal.domain.HandoverForm
import com.labos.statutory.internal.web.api.WasteApi
import com.labos.statutory.internal.web.api.model.NewWasteBag
import com.labos.statutory.internal.web.api.model.NewWasteHandover
import com.labos.statutory.internal.web.api.model.Pretreatment
import com.labos.statutory.internal.web.api.model.StruckOut
import com.labos.statutory.internal.web.api.model.WasteBag
import com.labos.statutory.internal.web.api.model.WasteBagList
import com.labos.statutory.internal.web.api.model.WasteCategory
import com.labos.statutory.internal.web.api.model.WasteHandover
import com.labos.statutory.internal.web.api.model.WasteRegister
import com.labos.statutory.internal.web.api.model.WasteStrikeOut
import com.labos.statutory.internal.web.api.model.WasteTotal
import org.springframework.http.HttpHeaders
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.RestController
import java.time.LocalDate
import java.util.UUID
import com.labos.statutory.internal.domain.Pretreatment as PretreatmentCode
import com.labos.statutory.internal.domain.WasteBag as Bag
import com.labos.statutory.internal.domain.WasteCategory as Category
import com.labos.statutory.internal.domain.WasteHandover as Handover

/** The biomedical-waste register (contract: contracts/openapi/statutory/statutory.yaml, ADR-109). */
@RestController
internal class WasteController(
    private val keep: KeepWasteRegister,
    private val find: FindWaste,
    private val staffNames: StaffNames,
    private val idempotency: Idempotency,
) : WasteApi {
    @Requires(StatutoryPermissions.VIEW_WASTE, Purpose.STATUTORY)
    override fun listWaitingWasteBags(siteId: UUID): ResponseEntity<WasteBagList> {
        val bags = find.waiting(SiteId(siteId))
        val names = staffNames.of(bags.items.flatMap { it.people() })
        return ResponseEntity.ok(WasteBagList(bags.items.map { it.toView(names) }, bags.more))
    }

    @Requires(StatutoryPermissions.RECORD_WASTE, Purpose.STATUTORY)
    override fun recordWasteBag(
        idempotencyKey: UUID,
        newWasteBag: NewWasteBag,
    ): ResponseEntity<WasteBag> =
        idempotency
            .execute(idempotencyKey, "statutory.waste-bag.close", newWasteBag) {
                val closed =
                    ClosedBag(
                        barcode = newWasteBag.barcode,
                        category = Category.fromCode(newWasteBag.category.value),
                        weightGrams = newWasteBag.weightGrams,
                        pretreatment = PretreatmentCode.fromCode(newWasteBag.pretreatment.value),
                    )
                val bag = keep.close(SiteId(newWasteBag.siteId), closed)
                IdempotentResponse.created(bag.toView(staffNames.of(bag.people())))
            }.toResponseEntity()

    @Requires(StatutoryPermissions.CORRECT_WASTE, Purpose.STATUTORY)
    override fun strikeOutWasteBag(
        bagId: UUID,
        ifMatch: String,
        wasteStrikeOut: WasteStrikeOut,
    ): ResponseEntity<WasteBag> {
        val bag = keep.strikeOut(bagId, ETags.expectedVersion(ifMatch), wasteStrikeOut.reason)
        return ResponseEntity.ok().header(HttpHeaders.ETAG, ETags.of(bag.version)).body(bag.toView(staffNames.of(bag.people())))
    }

    @Requires(StatutoryPermissions.RECORD_WASTE, Purpose.STATUTORY)
    override fun handOverWaste(
        idempotencyKey: UUID,
        newWasteHandover: NewWasteHandover,
    ): ResponseEntity<WasteHandover> =
        idempotency
            .execute(idempotencyKey, "statutory.waste.hand-over", newWasteHandover) {
                val form =
                    HandoverForm(
                        facility = newWasteHandover.facility,
                        vehicleNumber = newWasteHandover.vehicleNumber,
                        collectorName = newWasteHandover.collectorName,
                        receiptNumber = newWasteHandover.receiptNumber,
                    )
                val handover = keep.handOver(SiteId(newWasteHandover.siteId), newWasteHandover.bagIds, form)
                IdempotentResponse.created(handover.toView(staffNames.of(listOf(handover.by))))
            }.toResponseEntity()

    @Requires(StatutoryPermissions.VIEW_WASTE, Purpose.STATUTORY)
    override fun getWasteRegister(
        siteId: UUID,
        from: LocalDate,
        until: LocalDate,
    ): ResponseEntity<WasteRegister> {
        val register = find.register(SiteId(siteId), from, until)
        val names = staffNames.of((register.bags.flatMap { it.people() } + register.handovers.map { it.by }).toSet())
        return ResponseEntity.ok(
            WasteRegister(
                totals = register.totals.map { WasteTotal(it.day, WasteCategory.forValue(it.category.code), it.bags, it.weightGrams) },
                bags = register.bags.map { it.toView(names) },
                handovers = register.handovers.map { it.toView(names) },
            ),
        )
    }
}

private fun Bag.people(): List<UserId> = listOfNotNull(closedBy, struckOut?.by)

private fun Bag.toView(names: Map<UserId, String>): WasteBag =
    WasteBag(
        id = id,
        siteId = siteId.value,
        barcode = closed.barcode,
        category = WasteCategory.forValue(closed.category.code),
        weightGrams = closed.weightGrams,
        pretreatment = Pretreatment.forValue(closed.pretreatment.code),
        closedAt = closedAt.atUtc(),
        closedByName = names.getValue(closedBy),
        version = version,
        handoverId = handoverId,
        struckOut = struckOut?.let { StruckOut(it.reason, it.at.atUtc(), names.getValue(it.by)) },
    )

private fun Handover.toView(names: Map<UserId, String>): WasteHandover =
    WasteHandover(
        id = id,
        siteId = siteId.value,
        facility = form.facility,
        vehicleNumber = form.vehicleNumber,
        collectorName = form.collectorName,
        handedOverAt = at.atUtc(),
        handedOverByName = names.getValue(by),
        receiptNumber = form.receiptNumber,
    )
