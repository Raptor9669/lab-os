package com.labos.consent

import com.labos.identity.PatientId

/**
 * Whether the current lab's patients consent to a purpose (implementation guide §22.8). Purposes
 * are the codes of the lab's notice, such as `report-by-whatsapp`. Ask at the moment of acting,
 * every time: a patient can withdraw at any moment.
 */
interface Consents {
    /** Whether [patient] consents to [purpose] now. */
    fun has(
        patient: PatientId,
        purpose: String,
    ): Boolean
}
