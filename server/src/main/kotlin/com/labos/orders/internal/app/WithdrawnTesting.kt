package com.labos.orders.internal.app

import com.labos.consent.ConsentPurposes
import com.labos.consent.Consents
import com.labos.consent.events.ConsentGiven
import com.labos.consent.events.ConsentWithdrawn
import com.labos.identity.PatientId
import com.labos.identity.Patients
import com.labos.orders.VisitId
import com.labos.orders.internal.OrdersFeatures
import com.labos.orders.internal.OrdersPermissions
import com.labos.orders.internal.db.TestingWithdrawalRepository
import com.labos.orders.internal.db.VisitRepository
import com.labos.orders.internal.domain.Visit
import com.labos.platform.AuditEntry
import com.labos.platform.AuditLog
import com.labos.platform.Entitlements
import com.labos.platform.Listing
import com.labos.platform.Policy
import com.labos.platform.Purpose
import com.labos.platform.Sites
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/**
 * The visits of patients who withdrew their consent to testing while tests were still to be done
 * (REQ-ORDR-021, ADR-133). Each says so, and the desk sees them in one list, to cancel the tests.
 * Nothing stops on its own: a sample may be at the bench, and a critical value may be waiting for
 * its call, so a person decides.
 */
@Service
internal class WithdrawnTesting(
    private val entitlements: Entitlements,
    private val policy: Policy,
    private val sites: Sites,
    private val patients: Patients,
    private val consents: Consents,
    private val visits: VisitRepository,
    private val withdrawals: TestingWithdrawalRepository,
    private val auditLog: AuditLog,
) {
    /** The visits at the staff member's sites with tests to cancel, the earliest withdrawn first, at most [MAX_LISTED]. */
    @Transactional(readOnly = true)
    fun waiting(): Listing<Visit> {
        entitlements.require(OrdersFeatures.VISITS)
        policy.require(OrdersPermissions.CANCEL_TESTS, Purpose.CARE)
        val visible = sites.all().map { it.id }.filter { policy.allows(OrdersPermissions.CANCEL_TESTS, it) }
        return if (visible.isEmpty()) Listing.none() else Listing.first(MAX_LISTED) { visits.testingWithdrawn(visible, it) }
    }

    /** Asks how the consent stands now, so hearing of a withdrawal twice, or after a newer consent, ends the same. */
    @Transactional
    fun withdrawn(event: ConsentWithdrawn) {
        if (ConsentPurposes.TESTING !in event.purposes || consents.has(event.patientId, ConsentPurposes.TESTING)) return
        withdrawals.open(recordsOf(event.patientId), event.occurredAt).forEach { record("orders.visit.testing-withdrawn", it) }
    }

    /** The person consented again: their visits' tests go on. */
    @Transactional
    fun given(event: ConsentGiven) {
        if (ConsentPurposes.TESTING !in event.purposes || !consents.has(event.patientId, ConsentPurposes.TESTING)) return
        withdrawals.end(recordsOf(event.patientId), event.occurredAt).forEach { record("orders.visit.testing-consented", it) }
    }

    /** A withdrawal counts for the person, on whichever of their records it was made (ADR-059). */
    private fun recordsOf(patient: PatientId): Set<PatientId> = patients.records(patient)?.all ?: setOf(patient)

    private fun record(
        action: String,
        visit: VisitId,
    ) = auditLog.record(AuditEntry(action, "orders.visit", visit.value, Purpose.STATUTORY))

    private companion object {
        const val MAX_LISTED = 200
    }
}
