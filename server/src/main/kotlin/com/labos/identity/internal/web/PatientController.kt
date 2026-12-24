package com.labos.identity.internal.web

import com.labos.identity.PatientId
import com.labos.identity.internal.IdentityPermissions
import com.labos.identity.internal.app.ChangePatientAbha
import com.labos.identity.internal.app.ChangePatientContacts
import com.labos.identity.internal.app.ChangePatientEmail
import com.labos.identity.internal.app.CorrectPatient
import com.labos.identity.internal.app.FindPatients
import com.labos.identity.internal.app.ImportPatients
import com.labos.identity.internal.app.PatientMerges
import com.labos.identity.internal.app.RegisterPatient
import com.labos.identity.internal.web.api.PatientsApi
import com.labos.identity.internal.web.api.model.PatientAbha
import com.labos.identity.internal.web.api.model.PatientContacts
import com.labos.identity.internal.web.api.model.PatientEmail
import com.labos.identity.internal.web.api.model.PatientImport
import com.labos.identity.internal.web.api.model.PatientImportSummary
import com.labos.identity.internal.web.api.model.PatientLookup
import com.labos.identity.internal.web.api.model.PatientMatches
import com.labos.identity.internal.web.api.model.PatientPage
import com.labos.identity.internal.web.api.model.PatientRegistration
import com.labos.identity.internal.web.api.model.PatientSearch
import com.labos.platform.ETags
import com.labos.platform.Idempotency
import com.labos.platform.IdempotentResponse
import com.labos.platform.Requires
import com.labos.platform.execute
import com.labos.platform.todayInIst
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.RestController
import java.net.URI
import java.time.Clock
import java.util.UUID
import com.labos.identity.internal.web.api.model.Patient as PatientView
import com.labos.identity.internal.web.api.model.PatientCorrection as PatientCorrectionView

/** The current lab's patients (contract: contracts/openapi/identity/identity.yaml). */
@RestController
internal class PatientController(
    private val registration: RegisterPatient,
    private val patients: FindPatients,
    private val importer: ImportPatients,
    private val merges: PatientMerges,
    private val emails: ChangePatientEmail,
    private val contacts: ChangePatientContacts,
    private val abhas: ChangePatientAbha,
    private val corrections: CorrectPatient,
    private val idempotency: Idempotency,
    private val clock: Clock,
) : PatientsApi {
    @Requires(IdentityPermissions.REGISTER)
    override fun registerPatient(
        idempotencyKey: UUID,
        patientRegistration: PatientRegistration,
    ): ResponseEntity<PatientView> =
        idempotency
            .execute(idempotencyKey, REGISTER_OPERATION, patientRegistration) {
                val patient = registration.register(patientRegistration.toForm())
                IdempotentResponse.created(patient.toView(clock.todayInIst()))
            }.toResponseEntity { patient ->
                location(URI.create("$PATIENTS/${patient.id}"))
                eTag(ETags.of(patient.version))
            }

    @Requires(IdentityPermissions.VIEW)
    override fun getPatient(patientId: UUID): ResponseEntity<PatientView> {
        val patient = patients.get(PatientId(patientId))
        return ResponseEntity
            .ok()
            .eTag(ETags.of(patient.version))
            .body(patient.toView(clock.todayInIst(), merges.currentOf(patient)))
    }

    @Requires(IdentityPermissions.REGISTER)
    override fun changePatientEmail(
        patientId: UUID,
        patientEmail: PatientEmail,
    ): ResponseEntity<PatientView> {
        val patient = emails.change(PatientId(patientId), patientEmail.email)
        return ResponseEntity
            .ok()
            .eTag(ETags.of(patient.version))
            .body(patient.toView(clock.todayInIst()))
    }

    @Requires(IdentityPermissions.CORRECT)
    override fun changePatientContacts(
        patientId: UUID,
        ifMatch: String,
        patientContacts: PatientContacts,
    ): ResponseEntity<PatientView> {
        val patient =
            contacts.change(
                PatientId(patientId),
                patientContacts.contacts.map { it.toForm() },
                patientContacts.reason,
                ETags.expectedVersion(ifMatch),
            )
        return ResponseEntity
            .ok()
            .eTag(ETags.of(patient.version))
            .body(patient.toView(clock.todayInIst()))
    }

    @Requires(IdentityPermissions.REGISTER)
    override fun changePatientAbha(
        patientId: UUID,
        patientAbha: PatientAbha,
    ): ResponseEntity<PatientView> {
        val patient = abhas.change(PatientId(patientId), patientAbha.abhaNumber, patientAbha.abhaAddress)
        return ResponseEntity
            .ok()
            .eTag(ETags.of(patient.version))
            .body(patient.toView(clock.todayInIst()))
    }

    @Requires(IdentityPermissions.CORRECT)
    override fun correctPatient(
        patientId: UUID,
        patientCorrection: PatientCorrectionView,
    ): ResponseEntity<PatientView> {
        val patient = corrections.correct(PatientId(patientId), patientCorrection.toForm())
        return ResponseEntity
            .ok()
            .eTag(ETags.of(patient.version))
            .body(patient.toView(clock.todayInIst()))
    }

    @Requires(IdentityPermissions.VIEW)
    override fun findPatientByLabReference(patientLookup: PatientLookup): ResponseEntity<PatientPage> {
        val patient = patients.withLabReference(patientLookup.labReference)
        return ResponseEntity.ok(PatientPage(items = listOfNotNull(patient?.toView(clock.todayInIst()))))
    }

    @Requires(IdentityPermissions.IMPORT)
    override fun importPatients(
        idempotencyKey: UUID,
        patientImport: PatientImport,
    ): ResponseEntity<PatientImportSummary> =
        idempotency
            .execute(idempotencyKey, IMPORT_OPERATION, patientImport) {
                val result = importer.import(patientImport.csv)
                IdempotentResponse.ok(PatientImportSummary(added = result.added, known = result.known))
            }.toResponseEntity()

    @Requires(IdentityPermissions.VIEW)
    override fun searchPatients(patientSearch: PatientSearch): ResponseEntity<PatientPage> {
        val page = patients.search(patientSearch.query, patientSearch.cursor, patientSearch.limit ?: DEFAULT_PAGE_SIZE)
        val today = clock.todayInIst()
        return ResponseEntity.ok(PatientPage(items = page.items.map { it.toView(today) }, nextCursor = page.next?.encode()))
    }

    @Requires(IdentityPermissions.VIEW)
    override fun findPatientMatches(patientRegistration: PatientRegistration): ResponseEntity<PatientMatches> {
        val matches = patients.matches(patientRegistration.toForm())
        val today = clock.todayInIst()
        return ResponseEntity.ok(PatientMatches(items = matches.map { it.toView(today) }))
    }

    private companion object {
        const val PATIENTS = "/api/v1/identity/patients"
        const val REGISTER_OPERATION = "identity.patient.register"
        const val IMPORT_OPERATION = "identity.patient.import"
        const val DEFAULT_PAGE_SIZE = 20
    }
}
