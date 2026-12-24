package com.labos.specimen.internal.web

import com.labos.platform.Requires
import com.labos.specimen.SpecimenId
import com.labos.specimen.internal.SpecimenPermissions
import com.labos.specimen.internal.app.FindRejections
import com.labos.specimen.internal.app.FindSpecimens
import com.labos.specimen.internal.app.RecollectionMessages
import com.labos.specimen.internal.app.Rejections
import com.labos.specimen.internal.domain.RejectionReason
import com.labos.specimen.internal.domain.Specimen
import com.labos.specimen.internal.web.api.RejectionsApi
import com.labos.specimen.internal.web.api.model.NewRejection
import com.labos.specimen.internal.web.api.model.RecollectionClosure
import com.labos.specimen.internal.web.api.model.RejectionSummary
import com.labos.specimen.internal.web.api.model.SpecimenList
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.RestController
import java.time.LocalDate
import java.util.UUID
import com.labos.specimen.internal.web.api.model.Specimen as SpecimenView

/** Rejected samples and their recollection (contract: contracts/openapi/specimen/specimen.yaml, ADR-063). */
@RestController
internal class RejectionController(
    private val rejections: Rejections,
    private val recollectionMessages: RecollectionMessages,
    private val findRejections: FindRejections,
    private val findSpecimens: FindSpecimens,
) : RejectionsApi {
    @Requires(SpecimenPermissions.ACCEPT)
    override fun rejectSpecimen(
        specimenId: UUID,
        newRejection: NewRejection,
    ): ResponseEntity<SpecimenView> =
        viewOf(rejections.reject(SpecimenId(specimenId), RejectionReason.fromCode(newRejection.reason.value), newRejection.note))

    @Requires(SpecimenPermissions.MAKE_LABELS)
    override fun recollectSpecimen(specimenId: UUID): ResponseEntity<SpecimenView> = viewOf(rejections.recollect(SpecimenId(specimenId)))

    @Requires(SpecimenPermissions.MAKE_LABELS)
    override fun sendRecollectionMessage(specimenId: UUID): ResponseEntity<SpecimenView> =
        viewOf(recollectionMessages.send(SpecimenId(specimenId)))

    @Requires(SpecimenPermissions.MAKE_LABELS)
    override fun closeRecollection(
        specimenId: UUID,
        recollectionClosure: RecollectionClosure,
    ): ResponseEntity<SpecimenView> = viewOf(rejections.close(SpecimenId(specimenId), recollectionClosure.note))

    @Requires(SpecimenPermissions.VIEW_SAMPLES)
    override fun listRecollections(): ResponseEntity<SpecimenList> =
        findRejections.toRecollect().let { listed ->
            ResponseEntity.ok(SpecimenList(listed.items.map { it.toView() }, listed.more))
        }

    @Requires(SpecimenPermissions.VIEW_SAMPLES)
    override fun getRejectionSummary(
        from: LocalDate,
        until: LocalDate,
    ): ResponseEntity<RejectionSummary> = ResponseEntity.ok(findRejections.summary(from, until).toView())

    private fun viewOf(specimen: Specimen): ResponseEntity<SpecimenView> =
        ResponseEntity.ok(findSpecimens.details(listOf(specimen)).single().toView())
}
