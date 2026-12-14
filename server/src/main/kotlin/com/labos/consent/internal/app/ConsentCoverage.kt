package com.labos.consent.internal.app

import com.labos.consent.internal.ConsentPermissions
import com.labos.consent.internal.db.RegistrationRepository
import com.labos.consent.internal.domain.CoverageCursor
import com.labos.consent.internal.domain.CoveragePeriod
import com.labos.consent.internal.domain.CoverageReport
import com.labos.consent.internal.domain.UnconsentedPage
import com.labos.consent.internal.domain.UnconsentedPatient
import com.labos.identity.PatientId
import com.labos.identity.Patients
import com.labos.identity.events.PatientRegistered
import com.labos.platform.Policy
import com.labos.platform.Purpose
import com.labos.platform.TenantEventListener
import org.springframework.stereotype.Component
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Instant
import java.time.LocalDate

/**
 * How many of the lab's registrations have consent, and who has none (REQ-CONS-011), for the lab
 * admin and the quality manager to see that consent is taken for every registration (plan §9.3).
 * A capture counts whatever the patient chose and whenever it was taken.
 */
@Service
internal class ConsentCoverage(
    private val policy: Policy,
    private val registrations: RegistrationRepository,
    private val patients: Patients,
) {
    /** The registrations from [from] to [until], days in India, day by day. */
    @Transactional(readOnly = true)
    fun report(
        from: LocalDate,
        until: LocalDate,
    ): CoverageReport {
        policy.require(ConsentPermissions.VIEW_COVERAGE, Purpose.STATUTORY)
        val period = CoveragePeriod.of(from, until)
        return CoverageReport(period, registrations.coverage(period))
    }

    /** One page of the patients registered from [from] to [until] without consent, newest first, after the page [cursor] came with. */
    @Transactional(readOnly = true)
    fun withoutConsent(
        from: LocalDate,
        until: LocalDate,
        cursor: String?,
        limit: Int,
    ): UnconsentedPage<UnconsentedPatient> {
        policy.require(ConsentPermissions.VIEW_COVERAGE, Purpose.STATUTORY)
        val period = CoveragePeriod.of(from, until)
        val page = registrations.withoutConsent(period, cursor?.let(CoverageCursor::decode), limit)
        val labels = patients.labels(page.items.map { it.patientId })
        // A registration identity no longer has a record of has nothing to follow up.
        return UnconsentedPage(
            page.items.mapNotNull { registration ->
                labels[registration.patientId]?.let { UnconsentedPatient(registration, it) }
            },
            page.next,
        )
    }
}

/**
 * Keeps consent's own record of each registration, which the coverage report counts. It runs as
 * the system, for an event, so it checks no permission; identity audited the registration.
 * Patients imported from a lab's LIS are not registrations (ADR-036), and identity announces none.
 */
@Service
internal class RegistrationRecords(
    private val registrations: RegistrationRepository,
) {
    /** Safe to repeat: a registration already recorded is left as it is. */
    @Transactional
    fun record(
        patient: PatientId,
        registeredAt: Instant,
    ) = registrations.record(patient, registeredAt)
}

/** Hears of each registration from identity. */
@Component
internal class PatientRegisteredListener(
    private val records: RegistrationRecords,
) {
    @TenantEventListener
    fun on(event: PatientRegistered) = records.record(event.patientId, event.occurredAt)
}
