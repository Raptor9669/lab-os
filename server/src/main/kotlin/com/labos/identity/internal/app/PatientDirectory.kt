package com.labos.identity.internal.app

import com.labos.identity.PatientDemographics
import com.labos.identity.PatientId
import com.labos.identity.PatientLabel
import com.labos.identity.PatientMobile
import com.labos.identity.PatientRecords
import com.labos.identity.Patients
import com.labos.identity.internal.db.PatientRepository
import com.labos.identity.internal.domain.BirthDatePrecision
import com.labos.platform.IST
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.LocalDate
import java.util.Locale

/** Answers other modules' questions about the current lab's patients. */
@Service
internal class PatientDirectory(
    private val patients: PatientRepository,
) : Patients {
    @Transactional(readOnly = true)
    override fun mobiles(patient: PatientId): List<PatientMobile>? =
        patients.findById(patient)?.details?.contacts?.map { PatientMobile(it.mobile.digits, it.relationship.code) }

    @Transactional(readOnly = true)
    override fun email(patient: PatientId): String? = patients.findById(patient)?.details?.email?.value

    @Transactional(readOnly = true)
    override fun initials(patient: PatientId): String? = patients.findById(patient)?.details?.name?.initials

    @Transactional(readOnly = true)
    override fun registeredBetween(
        from: LocalDate?,
        until: LocalDate?,
    ): List<PatientId> =
        patients.registeredBetween(
            from?.atStartOfDay(IST)?.toInstant(),
            until?.plusDays(1)?.atStartOfDay(IST)?.toInstant(),
        )

    @Transactional(readOnly = true)
    override fun withNumbers(numbers: Collection<String>): Map<String, PatientId> = patients.idsByNumber(numbers)

    @Transactional(readOnly = true)
    override fun withLabReferences(references: Collection<String>): Map<String, PatientId> =
        patients.idsByLabReference(references.map { it.trim().uppercase(Locale.ROOT) }.toSet())

    @Transactional(readOnly = true)
    override fun mobiles(patients: Collection<PatientId>): Map<PatientId, List<PatientMobile>> =
        this.patients.contactsOf(patients).mapValues { (_, contacts) ->
            contacts.map { PatientMobile(it.mobile.digits, it.relationship.code) }
        }

    @Transactional(readOnly = true)
    override fun labels(patients: Collection<PatientId>): Map<PatientId, PatientLabel> =
        this.patients.summaries(patients).mapValues { (_, summary) ->
            PatientLabel(summary.number.value, summary.fullName, summary.labReference?.value)
        }

    @Transactional(readOnly = true)
    override fun demographics(patient: PatientId): PatientDemographics? =
        patients.findById(patient)?.let {
            PatientDemographics(
                number = it.number.value,
                fullName = it.details.name.asEntered,
                sex = it.details.sex,
                birthDate = it.details.birthDate.date,
                birthDateApproximate = it.details.birthDate.precision != BirthDatePrecision.EXACT,
                born = it.details.birthDate.between,
            )
        }

    @Transactional(readOnly = true)
    override fun records(patient: PatientId): PatientRecords? {
        val record = patients.findById(patient) ?: return null
        val kept = record.mergedInto ?: record.id
        return PatientRecords(kept, patients.mergedInto(kept))
    }
}
