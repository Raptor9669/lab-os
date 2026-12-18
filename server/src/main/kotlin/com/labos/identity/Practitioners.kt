package com.labos.identity

/**
 * What other modules may read about the current lab's practitioners (ADR-057). It checks no
 * permission of its own: the use case that calls it has checked its own.
 */
interface Practitioners {
    /** [practitioner] as a visit names its referring doctor; null when the lab has no such practitioner. */
    fun referring(practitioner: PractitionerId): ReferringPractitioner?

    /** The mobile number [practitioner] gave for the doctor's copy of reports (ADR-080); null when the lab has none. */
    fun mobile(practitioner: PractitionerId): String?
}

/** A practitioner as a record that keeps a copy of who referred the patient holds them. */
data class ReferringPractitioner(
    val id: PractitionerId,
    val fullName: String,
    /** Such as `MBBS, MD`; null when the desk didn't note it. */
    val qualification: String?,
)
