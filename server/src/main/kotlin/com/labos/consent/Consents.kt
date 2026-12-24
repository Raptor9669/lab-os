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

    /**
     * The language [patient] last read the lab's notice in, such as `hi`, for messages to them;
     * null when they have never recorded their choices.
     */
    fun language(patient: PatientId): String?
}

/**
 * The purposes other modules act on, by the codes every patient notice template uses for them
 * (resources/consent/notices/README.md). A template version that drops or renames one stops what
 * depends on it, so a change to them is a change to this list too.
 */
object ConsentPurposes {
    /** Testing the patient's samples and reporting the results: what the lab is for (ADR-133). */
    const val TESTING = "testing-and-reporting"

    /** Reports sent as a link in a WhatsApp message (plan §11). */
    const val REPORT_BY_WHATSAPP = "report-by-whatsapp"

    /** Reports sent as a link in a text message. */
    const val REPORT_BY_SMS = "report-by-sms"

    /** Reports sent as a link by email, to the patient's own address (ADR-081). */
    const val REPORT_BY_EMAIL = "report-by-email"

    /** What a bill came to, sent in a WhatsApp message (ADR-159). */
    const val BILL_BY_WHATSAPP = "bill-by-whatsapp"

    /** What a bill came to, sent in a text message. */
    const val BILL_BY_SMS = "bill-by-sms"
}
