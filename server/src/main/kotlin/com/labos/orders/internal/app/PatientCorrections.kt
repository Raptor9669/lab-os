package com.labos.orders.internal.app

import com.labos.consent.events.ConsentGiven
import com.labos.consent.events.ConsentWithdrawn
import com.labos.identity.Patients
import com.labos.identity.events.PatientCorrected
import com.labos.orders.VisitId
import com.labos.orders.events.VisitPatientCorrected
import com.labos.orders.internal.db.VisitPatientRepository
import com.labos.platform.AuditEntry
import com.labos.platform.AuditLog
import com.labos.platform.Ids
import com.labos.platform.Purpose
import com.labos.platform.TenantContext
import com.labos.platform.TenantEventListener
import com.labos.platform.nowMicros
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Component
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

/**
 * Makes each of a patient's visits go by the corrected name, sex and birth date when the lab
 * corrects the patient's record (ADR-103). The visit's own row still says what the desk took down
 * that day. A draft report takes the correction at once; a signed one keeps what was signed until
 * a signatory amends it (ADR-073). A visit made under a record since merged into another keeps
 * that record's details (ADR-059).
 */
@Service
internal class PatientCorrections(
    private val patients: Patients,
    private val visits: VisitPatientRepository,
    private val auditLog: AuditLog,
    private val events: ApplicationEventPublisher,
    private val clock: Clock,
) {
    /** Reads the patient's record as it stands, so hearing of a correction twice, or of two out of order, ends the same. */
    @Transactional
    fun corrected(event: PatientCorrected) {
        val demographics = patients.demographics(event.patientId) ?: return
        val (clinical, named) = visits.correct(event.patientId, demographics, clock.nowMicros())
        clinical.forEach { told(it, clinical = true) }
        named.forEach { told(it, clinical = false) }
    }

    private fun told(
        visit: VisitId,
        clinical: Boolean,
    ) {
        auditLog.record(
            AuditEntry("orders.visit.patient-corrected", "orders.visit", visit.value, Purpose.CARE, mapOf("clinical" to clinical)),
        )
        events.publishEvent(VisitPatientCorrected(Ids.new(), TenantContext.current(), clock.nowMicros(), visit, clinical))
    }
}

/** Hears of corrected patient records from identity, and of consents given and withdrawn from consent. */
@Component
internal class OrdersListener(
    private val corrections: PatientCorrections,
    private val withdrawnTesting: WithdrawnTesting,
) {
    @TenantEventListener
    fun on(event: PatientCorrected) = corrections.corrected(event)

    @TenantEventListener
    fun on(event: ConsentWithdrawn) = withdrawnTesting.withdrawn(event)

    @TenantEventListener
    fun on(event: ConsentGiven) = withdrawnTesting.given(event)
}
