package com.labos.identity.internal.domain

import com.labos.identity.PatientId
import com.labos.identity.Sex
import java.time.Instant
import java.time.LocalDate

/** The patient ID people read (implementation guide §6.4): P00012345, per lab, never reused. */
@JvmInline
value class PatientNumber private constructor(
    val value: String,
) {
    override fun toString(): String = value

    companion object {
        private const val DIGITS = 8
        private val ENTERED = Regex("""^[Pp]\s*(\d{1,18})$""")

        /** The number the lab's [sequence]th patient gets. */
        fun of(sequence: Long): PatientNumber {
            require(sequence > 0) { "Patient numbers start at 1" }
            return PatientNumber("P" + sequence.toString().padStart(DIGITS, '0'))
        }

        /** The number in [entered], with or without the leading zeros ("P12345", "p00012345"); null if it isn't one. */
        fun parse(entered: String): PatientNumber? =
            ENTERED.matchEntire(entered.trim())?.groupValues?.get(1)?.toLongOrNull()?.takeIf { it > 0 }?.let(::of)

        fun fromStored(value: String): PatientNumber = PatientNumber(value)
    }
}

/** The registration form as the desk filled it in, before it is checked. */
data class PatientForm(
    val fullName: String,
    val sex: Sex,
    val birth: BirthInput,
    val contacts: List<ContactForm> = emptyList(),
    val addressLine: String? = null,
    val pincode: String? = null,
    /** The patient's ID in the lab's own LIS (ADR-036). */
    val labReference: String? = null,
    /** The patient's own email address (ADR-081). */
    val email: String? = null,
    /** The patient's ABHA number and address, if they give them (ADR-119). */
    val abhaNumber: String? = null,
    val abhaAddress: String? = null,
) {
    data class ContactForm(
        val mobile: String,
        val relationship: ContactRelationship,
    )

    /** The checked details, with birth dates worked out on [today] in IST. */
    fun toDetails(today: LocalDate): PatientDetails {
        val line = addressLine?.trim()?.takeIf { it.isNotEmpty() }
        line?.let {
            if (it.length > Address.MAX_LINE_LENGTH) throw AddressTooLong()
            FreeText.requireNoAadhaar(it)
        }
        val pincode = pincode?.takeIf { it.isNotBlank() }?.let(Pincode::of)
        return PatientDetails(
            name = PatientName.of(fullName),
            sex = sex,
            birthDate = BirthDate.of(birth, today),
            contacts = contacts.toContacts(),
            address = Address(line, pincode).takeIf { line != null || pincode != null },
            labReference = labReference?.let(LabReference::of),
            email = email?.takeIf { it.isNotBlank() }?.let(EmailAddress::of),
            abha = Abha.of(abhaNumber, abhaAddress),
        )
    }
}

/** The checked numbers, in order, each given once. */
internal fun List<PatientForm.ContactForm>.toContacts(): List<Contact> {
    val contacts = map { Contact(MobileNumber.of(it.mobile), it.relationship) }
    if (contacts.map { it.mobile }.toSet().size < contacts.size) throw DuplicateContact()
    return contacts
}

/** A patient's checked details. */
data class PatientDetails(
    val name: PatientName,
    val sex: Sex,
    val birthDate: BirthDate,
    val contacts: List<Contact>,
    val address: Address?,
    val labReference: LabReference? = null,
    val email: EmailAddress? = null,
    val abha: Abha = Abha(),
) {
    val mobiles: Set<MobileNumber> get() = contacts.map { it.mobile }.toSet()
}

/** A registered patient. */
data class Patient(
    val id: PatientId,
    val number: PatientNumber,
    val details: PatientDetails,
    val registeredAt: Instant,
    val version: Int,
    /** The record this one is merged into, while it is (ADR-059). */
    val mergedInto: PatientId? = null,
)

/** What a search result or a match shows of a patient: enough for the desk to confirm who it is. */
data class PatientSummary(
    val id: PatientId,
    val number: PatientNumber,
    val fullName: String,
    val sex: Sex,
    val birthDate: BirthDate,
    /** The last four digits of each contact number, in the order they were given. */
    val mobileEndings: List<String>,
    val pincode: Pincode?,
    val labReference: LabReference? = null,
    /** The patient ID of the record this one is merged into, while it is (ADR-059). */
    val mergedIntoNumber: PatientNumber? = null,
)
