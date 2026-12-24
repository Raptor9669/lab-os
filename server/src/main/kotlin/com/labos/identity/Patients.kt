package com.labos.identity

import java.time.LocalDate

/**
 * What other modules may read about the current lab's patients (implementation guide §22.7). It
 * checks no permission of its own: the use case that calls it has checked its own, and records the
 * audit event for what it does with the answer.
 */
interface Patients {
    /** The mobile numbers on [patient]'s record, in the order the desk gave them; null when the lab has no such patient. */
    fun mobiles(patient: PatientId): List<PatientMobile>?

    /** [patient]'s own email address, for reports by email (ADR-081); null when the record has none, or the lab has no such patient. */
    fun email(patient: PatientId): String?

    /**
     * The first letter of each word of [patient]'s name, such as `R. K.`, for a page that mustn't
     * show the whole name; null when the lab has no such patient.
     */
    fun initials(patient: PatientId): String?

    /** The patients registered on [from] to [until], IST days, either end open, oldest first. */
    fun registeredBetween(
        from: LocalDate?,
        until: LocalDate?,
    ): List<PatientId>

    /** The patients with [numbers], such as `P00000123`, by number; a number the lab has no patient for is left out. */
    fun withNumbers(numbers: Collection<String>): Map<String, PatientId>

    /**
     * The patients with [references], the IDs the lab's earlier LIS gave them (ADR-036), by
     * reference in capitals, as Lab OS keeps them; a reference no patient has is left out.
     */
    fun withLabReferences(references: Collection<String>): Map<String, PatientId>

    /** The mobile numbers on each of [patients]' records, in the order the desk gave them; a patient without any is left out. */
    fun mobiles(patients: Collection<PatientId>): Map<PatientId, List<PatientMobile>>

    /** What a list shows of each of [patients], to tell them apart; a patient the lab has no record of is left out. */
    fun labels(patients: Collection<PatientId>): Map<PatientId, PatientLabel>

    /** [patient]'s details as they stand, for a record that keeps a copy of them; null when the lab has no such patient. */
    fun demographics(patient: PatientId): PatientDemographics?

    /**
     * The records of the person [patient] is (ADR-059): the record kept and every record merged
     * into it, whichever of them [patient] is; null when the lab has no such patient. A person's
     * history, dues and money are those of all their records.
     */
    fun records(patient: PatientId): PatientRecords?
}

/** One person's records: the one kept, and those merged into it, which take nothing new (ADR-059). */
data class PatientRecords(
    val kept: PatientId,
    val merged: Set<PatientId> = emptySet(),
) {
    val all: Set<PatientId> get() = merged + kept
}

/**
 * Who a patient is, as a visit copies it when it is made (implementation guide §22.11): their
 * patient ID, name, sex and birth date, which ranges and the report use.
 */
data class PatientDemographics(
    val number: String,
    val fullName: String,
    val sex: Sex,
    val birthDate: LocalDate,
    /** Whether the birth date was worked out from a year or an age the patient gave, not a date they knew. */
    val birthDateApproximate: Boolean,
    /** The days the patient may have been born on: the birth date alone when they knew it (ADR-128). */
    val born: BornBetween,
) {
    override fun toString(): String = "PatientDemographics($number)"
}

/** What a list shows of a patient: their patient ID, their name, and their ID in the lab's own LIS if it gave one. */
data class PatientLabel(
    val number: String,
    val fullName: String,
    val labReference: String?,
)

/**
 * A mobile number on a patient's record: ten digits, and whose number it is, such as `self` or
 * `parent`. Its string form shows the last four digits only.
 */
data class PatientMobile(
    val digits: String,
    val relationship: String,
) {
    val lastFour: String get() = digits.takeLast(LAST_DIGITS)

    override fun toString(): String = "PatientMobile(******$lastFour, $relationship)"

    private companion object {
        const val LAST_DIGITS = 4
    }
}
