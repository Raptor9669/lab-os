package com.labos.specimen.internal.web

import com.labos.connect.PrinterId
import com.labos.orders.OrderItemId
import com.labos.platform.Idempotency
import com.labos.platform.IdempotentResponse
import com.labos.platform.Requires
import com.labos.platform.execute
import com.labos.specimen.SpecimenId
import com.labos.specimen.internal.SpecimenPermissions
import com.labos.specimen.internal.app.Aliquots
import com.labos.specimen.internal.app.FindSpecimens
import com.labos.specimen.internal.web.api.AliquotsApi
import com.labos.specimen.internal.web.api.model.NewAliquot
import com.labos.specimen.internal.web.api.model.PouredAliquot
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.RestController
import java.util.UUID

/** Pouring aliquots (contract: contracts/openapi/specimen/specimen.yaml, ADR-065). */
@RestController
internal class AliquotController(
    private val aliquots: Aliquots,
    private val findSpecimens: FindSpecimens,
    private val idempotency: Idempotency,
) : AliquotsApi {
    @Requires(SpecimenPermissions.ALIQUOT)
    override fun createAliquot(
        idempotencyKey: UUID,
        specimenId: UUID,
        newAliquot: NewAliquot,
    ): ResponseEntity<PouredAliquot> =
        idempotency
            .execute(idempotencyKey, POUR_ALIQUOT, newAliquot) {
                val poured =
                    aliquots.pour(
                        SpecimenId(specimenId),
                        newAliquot.orderItemIds.map(::OrderItemId),
                        newAliquot.printerId?.let(::PrinterId),
                    )
                IdempotentResponse.created(
                    PouredAliquot(
                        aliquot = findSpecimens.details(listOf(poured.aliquot)).single().toView(),
                        labelPrint = poured.labelPrint?.toView(),
                    ),
                )
            }.toResponseEntity()

    private companion object {
        const val POUR_ALIQUOT = "specimen.aliquots.create"
    }
}
