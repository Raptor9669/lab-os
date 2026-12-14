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

    /**
     * A new link to [patient]'s privacy page, where they see and withdraw their consents
     * (ADR-032). Every message to a patient about their care or their data carries one, except a
     * one-time code. Ask for it in the transaction that sends the message, pass it as one of the
     * template's `links`, and mark the message sensitive: the link is the patient's credential.
     */
    fun privacyLink(patient: PatientId): String
}
