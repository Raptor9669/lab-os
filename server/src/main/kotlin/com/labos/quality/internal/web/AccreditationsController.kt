package com.labos.quality.internal.web

import com.labos.catalog.TestId
import com.labos.platform.ETags
import com.labos.platform.Idempotency
import com.labos.platform.IdempotentResponse
import com.labos.platform.Purpose
import com.labos.platform.Requires
import com.labos.platform.SiteId
import com.labos.platform.atUtc
import com.labos.platform.execute
import com.labos.quality.internal.QualityPermissions
import com.labos.quality.internal.app.AccreditationForm
import com.labos.quality.internal.app.AccreditationRecord
import com.labos.quality.internal.app.FindAccreditations
import com.labos.quality.internal.app.ManageAccreditations
import com.labos.quality.internal.app.ScopeItem
import com.labos.quality.internal.domain.AccreditationStatus
import com.labos.quality.internal.web.api.AccreditationsApi
import com.labos.quality.internal.web.api.model.Accreditation
import com.labos.quality.internal.web.api.model.AccreditationChange
import com.labos.quality.internal.web.api.model.AccreditationList
import com.labos.quality.internal.web.api.model.AccreditationScope
import com.labos.quality.internal.web.api.model.AccreditationScopeItem
import com.labos.quality.internal.web.api.model.AccreditationSite
import com.labos.quality.internal.web.api.model.AccreditationSuspension
import com.labos.quality.internal.web.api.model.NewAccreditation
import com.labos.quality.internal.web.api.model.QcTest
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.multipart.MultipartFile
import java.util.UUID
import com.labos.quality.internal.web.api.model.AccreditationStatus as AccreditationStatusView

/** The sites' NABL accreditations (contract: contracts/openapi/quality/quality.yaml, ADR-084). */
@RestController
internal class AccreditationsController(
    private val manage: ManageAccreditations,
    private val find: FindAccreditations,
    private val idempotency: Idempotency,
) : AccreditationsApi {
    @Requires(QualityPermissions.VIEW_ACCREDITATIONS, Purpose.QUALITY)
    override fun listAccreditations(): ResponseEntity<AccreditationList> =
        ResponseEntity.ok(
            AccreditationList(
                find.all().map {
                    it.toView()
                },
            ),
        )

    @Requires(QualityPermissions.MANAGE_ACCREDITATIONS, Purpose.QUALITY)
    override fun addAccreditation(
        idempotencyKey: UUID,
        newAccreditation: NewAccreditation,
    ): ResponseEntity<Accreditation> =
        idempotency
            .execute(idempotencyKey, ADD, newAccreditation) {
                val form = AccreditationForm(newAccreditation.certificateNumber, newAccreditation.validFrom, newAccreditation.validUntil)
                val added = manage.add(SiteId(newAccreditation.siteId), form)
                IdempotentResponse.created(find.one(added.id).toView())
            }.toResponseEntity()

    @Requires(QualityPermissions.MANAGE_ACCREDITATIONS, Purpose.QUALITY)
    override fun changeAccreditation(
        accreditationId: UUID,
        ifMatch: String,
        accreditationChange: AccreditationChange,
    ): ResponseEntity<Accreditation> {
        val form = AccreditationForm(accreditationChange.certificateNumber, accreditationChange.validFrom, accreditationChange.validUntil)
        return respond(manage.change(accreditationId, ETags.expectedVersion(ifMatch), form).id)
    }

    @Requires(QualityPermissions.MANAGE_ACCREDITATIONS, Purpose.QUALITY)
    override fun uploadAccreditationSymbol(
        accreditationId: UUID,
        ifMatch: String,
        file: MultipartFile,
    ): ResponseEntity<Accreditation> = respond(manage.uploadSymbol(accreditationId, ETags.expectedVersion(ifMatch), file.bytes).id)

    @Requires(QualityPermissions.MANAGE_ACCREDITATIONS, Purpose.QUALITY)
    override fun suspendAccreditation(
        accreditationId: UUID,
        ifMatch: String,
        accreditationSuspension: AccreditationSuspension,
    ): ResponseEntity<Accreditation> =
        respond(manage.suspend(accreditationId, ETags.expectedVersion(ifMatch), accreditationSuspension.reason).id)

    @Requires(QualityPermissions.MANAGE_ACCREDITATIONS, Purpose.QUALITY)
    override fun liftAccreditationSuspension(
        accreditationId: UUID,
        ifMatch: String,
    ): ResponseEntity<Accreditation> = respond(manage.lift(accreditationId, ETags.expectedVersion(ifMatch)).id)

    @Requires(QualityPermissions.MANAGE_ACCREDITATIONS, Purpose.QUALITY)
    override fun setAccreditationScope(
        accreditationId: UUID,
        ifMatch: String,
        accreditationScope: AccreditationScope,
    ): ResponseEntity<Accreditation> {
        val tests = accreditationScope.testIds.map(::TestId).toSet()
        return respond(manage.setScope(accreditationId, ETags.expectedVersion(ifMatch), tests).id)
    }

    private fun respond(id: UUID): ResponseEntity<Accreditation> {
        val record = find.one(id)
        return ResponseEntity.ok().eTag(ETags.of(record.accreditation.version)).body(record.toView())
    }

    private fun AccreditationRecord.toView(): Accreditation =
        Accreditation(
            id = accreditation.id,
            site = AccreditationSite(accreditation.siteId.value, siteName),
            certificateNumber = accreditation.certificateNumber,
            validFrom = accreditation.validFrom,
            validUntil = accreditation.validUntil,
            status = status.toView(),
            symbol = accreditation.symbol != null,
            scope = scope.map { it.toView() },
            removed = removed.map { it.toView() },
            updatedAt = accreditation.updatedAt.atUtc(),
            version = accreditation.version,
            suspendedAt = accreditation.suspension?.at?.atUtc(),
            suspensionReason = accreditation.suspension?.reason,
        )

    private fun ScopeItem.toView(): AccreditationScopeItem =
        AccreditationScopeItem(
            test = QcTest(test.id.value, test.code, test.name),
            addedAt = entry.addedAt.atUtc(),
            removedAt = entry.removedAt?.atUtc(),
        )

    private fun AccreditationStatus.toView(): AccreditationStatusView =
        when (this) {
            AccreditationStatus.VALID -> AccreditationStatusView.VALID
            AccreditationStatus.NOT_YET_VALID -> AccreditationStatusView.NOT_MINUS_YET_MINUS_VALID
            AccreditationStatus.EXPIRED -> AccreditationStatusView.EXPIRED
            AccreditationStatus.SUSPENDED -> AccreditationStatusView.SUSPENDED
        }

    private companion object {
        const val ADD = "quality.accreditations.create"
    }
}
