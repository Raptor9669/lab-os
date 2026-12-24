package com.labos.identity.internal.web

import com.labos.identity.PractitionerId
import com.labos.identity.internal.IdentityPermissions
import com.labos.identity.internal.app.PractitionerIndex
import com.labos.identity.internal.domain.Practitioner
import com.labos.identity.internal.domain.PractitionerForm
import com.labos.identity.internal.domain.RegisterKind
import com.labos.identity.internal.web.api.PractitionersApi
import com.labos.identity.internal.web.api.model.NewPractitioner
import com.labos.identity.internal.web.api.model.PractitionerCorrection
import com.labos.identity.internal.web.api.model.PractitionerList
import com.labos.identity.internal.web.api.model.PractitionerMobile
import com.labos.platform.Idempotency
import com.labos.platform.IdempotentResponse
import com.labos.platform.Requires
import com.labos.platform.execute
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.RestController
import java.util.UUID
import com.labos.identity.internal.web.api.model.Practitioner as PractitionerView
import com.labos.identity.internal.web.api.model.RegisterKind as RegisterKindView

/** The lab's practitioner index (contract: contracts/openapi/identity/identity.yaml, ADR-057). */
@RestController
internal class PractitionerController(
    private val index: PractitionerIndex,
    private val idempotency: Idempotency,
) : PractitionersApi {
    @Requires(IdentityPermissions.VIEW_PRACTITIONERS)
    override fun searchPractitioners(query: String): ResponseEntity<PractitionerList> =
        ResponseEntity.ok(PractitionerList(items = index.search(query).map { it.toView() }))

    @Requires(IdentityPermissions.REGISTER_PRACTITIONERS)
    override fun registerPractitioner(
        idempotencyKey: UUID,
        newPractitioner: NewPractitioner,
    ): ResponseEntity<PractitionerView> =
        idempotency
            .execute(idempotencyKey, REGISTER_OPERATION, newPractitioner) {
                val form =
                    PractitionerForm(
                        fullName = newPractitioner.fullName,
                        qualification = newPractitioner.qualification,
                        registerKind = RegisterKind.fromCode(newPractitioner.registerKind.value),
                        registerState = newPractitioner.registerState,
                        registrationNumber = newPractitioner.registrationNumber,
                        hprId = newPractitioner.hprId,
                        mobile = newPractitioner.mobile,
                    )
                IdempotentResponse.created(index.register(form).toView())
            }.toResponseEntity()

    @Requires(IdentityPermissions.REGISTER_PRACTITIONERS)
    override fun correctPractitioner(
        practitionerId: UUID,
        practitionerCorrection: PractitionerCorrection,
    ): ResponseEntity<PractitionerView> {
        val form =
            PractitionerForm(
                fullName = practitionerCorrection.fullName,
                qualification = practitionerCorrection.qualification,
                registerKind = RegisterKind.fromCode(practitionerCorrection.registerKind.value),
                registerState = practitionerCorrection.registerState,
                registrationNumber = practitionerCorrection.registrationNumber,
                hprId = practitionerCorrection.hprId,
            )
        return ResponseEntity.ok(index.correct(PractitionerId(practitionerId), form).toView())
    }

    @Requires(IdentityPermissions.REGISTER_PRACTITIONERS)
    override fun changePractitionerMobile(
        practitionerId: UUID,
        practitionerMobile: PractitionerMobile,
    ): ResponseEntity<PractitionerView> =
        ResponseEntity.ok(index.changeMobile(PractitionerId(practitionerId), practitionerMobile.mobile).toView())

    private companion object {
        const val REGISTER_OPERATION = "identity.practitioner.register"
    }
}

private fun Practitioner.toView(): PractitionerView =
    PractitionerView(
        id = id.value,
        fullName = name.asEntered,
        qualification = qualification,
        registerKind = RegisterKindView.forValue(registerKind.code),
        registerState = registerState,
        registrationNumber = registrationNumber,
        hprId = hprId,
        mobile = mobile,
    )
