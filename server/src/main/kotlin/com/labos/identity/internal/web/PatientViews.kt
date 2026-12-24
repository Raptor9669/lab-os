package com.labos.identity.internal.web

import com.labos.identity.Sex
import com.labos.identity.internal.app.MergeDetails
import com.labos.identity.internal.app.PatientMatch
import com.labos.identity.internal.domain.AgeUnit
import com.labos.identity.internal.domain.BirthDate
import com.labos.identity.internal.domain.BirthDatePrecision
import com.labos.identity.internal.domain.BirthInput
import com.labos.identity.internal.domain.ContactRelationship
import com.labos.identity.internal.domain.CorrectionForm
import com.labos.identity.internal.domain.InvalidBirthInput
import com.labos.identity.internal.domain.Patient
import com.labos.identity.internal.domain.PatientForm
import com.labos.identity.internal.domain.PatientSummary
import com.labos.identity.internal.web.api.model.PatientRegistration
import com.labos.platform.atUtc
import java.time.LocalDate
import com.labos.identity.internal.web.api.model.Address as AddressView
import com.labos.identity.internal.web.api.model.Age as AgeView
import com.labos.identity.internal.web.api.model.BirthDate as BirthDateView
import com.labos.identity.internal.web.api.model.BirthInput as BirthInputView
import com.labos.identity.internal.web.api.model.Contact as ContactView
import com.labos.identity.internal.web.api.model.MergedInto as MergedIntoView
import com.labos.identity.internal.web.api.model.Patient as PatientView
import com.labos.identity.internal.web.api.model.PatientCorrection as PatientCorrectionView
import com.labos.identity.internal.web.api.model.PatientMatch as PatientMatchView
import com.labos.identity.internal.web.api.model.PatientSummary as PatientSummaryView
import com.labos.identity.internal.web.api.model.Sex as SexView

// Mapping between the contract's models and the domain. The contract's enum values are the
// domain's codes, so enums map by code.

internal fun PatientRegistration.toForm(): PatientForm =
    PatientForm(
        fullName = fullName,
        sex = Sex.fromCode(sex.value),
        birth = birth.toInput(),
        contacts = contacts.orEmpty().map { it.toForm() },
        addressLine = address?.line,
        pincode = address?.pincode,
        labReference = labReference,
        email = email,
        abhaNumber = abhaNumber,
        abhaAddress = abhaAddress,
    )

internal fun ContactView.toForm(): PatientForm.ContactForm =
    PatientForm.ContactForm(
        mobile,
        ContactRelationship.fromCode(relationship.value),
    )

internal fun PatientCorrectionView.toForm(): CorrectionForm =
    CorrectionForm(fullName = fullName, sex = Sex.fromCode(sex.value), birth = birth?.toInput(), reason = reason)

/** Exactly one of the date, the year or the age. */
private fun BirthInputView.toInput(): BirthInput {
    val given =
        listOfNotNull(
            dateOfBirth?.let(BirthInput::OnDate),
            birthYear?.let(BirthInput::InYear),
            age?.let { BirthInput.AtAge(it.value, AgeUnit.fromCode(it.unit.value)) },
        )
    return given.singleOrNull() ?: throw InvalidBirthInput()
}

internal fun Patient.toView(
    today: LocalDate,
    merge: MergeDetails? = null,
): PatientView =
    PatientView(
        id = id.value,
        patientNumber = number.value,
        fullName = details.name.asEntered,
        nameScript = details.name.script,
        sex = details.sex.toView(),
        birthDate = details.birthDate.toView(),
        age = details.birthDate.ageToday(today),
        contacts = details.contacts.map { ContactView(it.mobile.digits, ContactView.Relationship.forValue(it.relationship.code)) },
        address = details.address?.let { AddressView(line = it.line, pincode = it.pincode?.value) },
        labReference = details.labReference?.value,
        email = details.email?.value,
        abhaNumber = details.abha.number?.digits,
        abhaAddress = details.abha.address?.value,
        registeredAt = registeredAt.atUtc(),
        version = version,
        mergedInto =
            merge?.let {
                MergedIntoView(
                    mergeId = it.merge.id.value,
                    patientId = it.kept.id.value,
                    patientNumber = it.kept.number.value,
                    fullName = it.kept.fullName,
                    mergedAt = it.merge.mergedAt.atUtc(),
                )
            },
    )

internal fun PatientSummary.toView(today: LocalDate): PatientSummaryView =
    PatientSummaryView(
        id = id.value,
        patientNumber = number.value,
        fullName = fullName,
        sex = sex.toView(),
        birthDate = birthDate.toView(),
        age = birthDate.ageToday(today),
        mobileEndings = mobileEndings,
        pincode = pincode?.value,
        labReference = labReference?.value,
        mergedIntoNumber = mergedIntoNumber?.value,
    )

internal fun PatientMatch.toView(today: LocalDate): PatientMatchView =
    PatientMatchView(
        patient = patient.toView(today),
        score = score.score,
        strength = PatientMatchView.Strength.forValue(score.strength.code),
        reasons = score.reasons.sortedBy { it.ordinal }.map { PatientMatchView.Reasons.forValue(it.code) },
    )

private fun Sex.toView(): SexView = SexView.forValue(code)

private fun BirthDate.toView(): BirthDateView =
    BirthDateView(
        date,
        // The contract says only that it was worked out from an age, not from which unit.
        BirthDateView.Precision.forValue(if (precision.fromAge) BirthDatePrecision.ESTIMATED.code else precision.code),
    )

private fun BirthDate.ageToday(today: LocalDate): AgeView = ageOn(today).let { AgeView(it.years, it.months, it.days) }
