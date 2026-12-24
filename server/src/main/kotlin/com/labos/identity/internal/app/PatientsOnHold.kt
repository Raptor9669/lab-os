package com.labos.identity.internal.app

import com.labos.identity.PatientId
import com.labos.identity.internal.db.PatientRepository
import com.labos.platform.HeldPatients
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

/** What the retention engine and legal holds need to know of patients (ADR-115). */
@Service
internal class PatientsOnHold(
    private val patients: PatientRepository,
) : HeldPatients {
    @Transactional(readOnly = true)
    override fun numbers(patients: Set<UUID>): Map<UUID, String> =
        this.patients
            .summaries(patients.map(::PatientId))
            .entries
            .associate { (id, summary) -> id.value to summary.number.value }

    /** Joins the engine's transaction; a merged record names the one kept, and the one kept is asked for the rest. */
    @Transactional
    override fun recordsOf(patients: Set<UUID>): Set<UUID> =
        patients
            .mapNotNull { this.patients.findById(PatientId(it)) }
            .map { it.mergedInto ?: it.id }
            .toSet()
            .flatMap { kept -> this.patients.mergedInto(kept) + kept }
            .map { it.value }
            .toSet()
}
