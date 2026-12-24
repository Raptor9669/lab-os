package com.labos.consent.internal.app

import com.labos.consent.internal.db.CaptureRepository
import com.labos.consent.internal.db.WithdrawalRepository
import com.labos.consent.internal.domain.NoticeVersion
import com.labos.consent.internal.domain.PatientConsents
import com.labos.identity.PatientId
import com.labos.identity.Patients
import org.springframework.stereotype.Component

/**
 * Where a patient stands on each purpose, for the desk and for the patient's own privacy page. It
 * runs in the calling use case's transaction, which has checked its permission.
 */
@Component
internal class ConsentStandings(
    private val captures: CaptureRepository,
    private val withdrawals: WithdrawalRepository,
    private val patients: Patients,
    private val guardians: Guardians,
) {
    /**
     * [patient]'s consents against [notice], the lab's latest, if it has published one; with what
     * they withdrew on another of their merged records, as [ConsentLedger] counts it.
     */
    fun of(
        patient: PatientId,
        notice: NoticeVersion?,
    ): PatientConsents =
        PatientConsents.of(
            patientId = patient,
            child = guardians.neededFor(patient),
            currentPurposes = notice?.purposes.orEmpty(),
            open = captures.openConsents(patient),
            captures = captures.summaries(patient),
            withdrawn =
                withdrawals.withdrawnConsents(patient) + withdrawals.withdrawnOnOthers(patients.records(patient)?.all.orEmpty() - patient),
            lastCapture = captures.latest(patient),
        )
}
