package com.labos.billing.internal.db

import com.labos.identity.PatientId

/** A bill's or an advance's number, with the patient as it recorded them, for what refers to it. */
internal data class Voucher(
    val number: String,
    val patientId: PatientId,
    val patientNumber: String,
    val patientName: String,
) {
    override fun toString(): String = "Voucher($number)"
}
