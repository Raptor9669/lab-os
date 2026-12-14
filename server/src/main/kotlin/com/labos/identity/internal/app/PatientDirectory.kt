package com.labos.identity.internal.app

import com.labos.identity.PatientId
import com.labos.identity.PatientMobile
import com.labos.identity.Patients
import com.labos.identity.internal.db.PatientRepository
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/** Answers other modules' questions about the current lab's patients. */
@Service
internal class PatientDirectory(
    private val patients: PatientRepository,
) : Patients {
    @Transactional(readOnly = true)
    override fun mobiles(patient: PatientId): List<PatientMobile>? =
        patients.findById(patient)?.details?.contacts?.map { PatientMobile(it.mobile.digits, it.relationship.code) }

    @Transactional(readOnly = true)
    override fun initials(patient: PatientId): String? = patients.findById(patient)?.details?.name?.initials
}
