package com.labos.consent.internal.app

import com.labos.consent.internal.ConsentPermissions
import com.labos.consent.internal.db.WithdrawalRepository
import com.labos.consent.internal.domain.Withdrawal
import com.labos.consent.internal.domain.WithdrawalChannel
import com.labos.identity.PatientId
import com.labos.identity.Patients
import com.labos.platform.Policy
import com.labos.platform.Purpose
import com.labos.platform.ResourceNotFound
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

/**
 * Withdrawing consent at the desk (REQ-CONS-005, ADR-032). The patient asks, and the member of
 * staff who takes consent records it: no code, so withdrawing takes fewer steps than consenting.
 */
@Service
internal class WithdrawConsent(
    private val policy: Policy,
    private val patients: Patients,
    private val withdrawals: WithdrawalRepository,
    private val withdrawer: ConsentWithdrawer,
) {
    /** Withdraws [patient]'s consent to [purposes]. */
    @Transactional
    fun atDesk(
        patient: PatientId,
        purposes: List<String>,
    ): Withdrawal {
        policy.require(ConsentPermissions.CAPTURE_CONSENT, Purpose.STATUTORY)
        patients.mobiles(patient) ?: throw ResourceNotFound("patient")
        return withdrawer.withdraw(patient, purposes, WithdrawalChannel.DESK, link = null)
    }

    /** [patient]'s withdrawal [id]. */
    @Transactional(readOnly = true)
    fun find(
        patient: PatientId,
        id: UUID,
    ): Withdrawal {
        policy.require(ConsentPermissions.VIEW_CONSENT, Purpose.STATUTORY)
        return withdrawals.find(id)?.takeIf { it.patientId == patient } ?: throw ResourceNotFound("consent.withdrawal")
    }
}
