package com.labos.billing.internal.app

import com.labos.billing.BillId
import com.labos.billing.internal.BillingFeatures
import com.labos.billing.internal.BillingPermissions
import com.labos.billing.internal.db.BillMessageRepository
import com.labos.billing.internal.db.BillRepository
import com.labos.billing.internal.domain.Bill
import com.labos.billing.internal.domain.BillCancelled
import com.labos.billing.internal.domain.BillMessage
import com.labos.billing.internal.domain.BillOfClient
import com.labos.billing.internal.domain.PatientNotReachable
import com.labos.consent.ConsentPurposes
import com.labos.consent.Consents
import com.labos.identity.PatientId
import com.labos.identity.Patients
import com.labos.integration.MessageChannel
import com.labos.integration.MessageNames
import com.labos.integration.Messaging
import com.labos.integration.OutboundMessage
import com.labos.platform.ActorContext
import com.labos.platform.AuditEntry
import com.labos.platform.AuditLog
import com.labos.platform.Entitlements
import com.labos.platform.Ids
import com.labos.platform.Labs
import com.labos.platform.Paise
import com.labos.platform.Policy
import com.labos.platform.Purpose
import com.labos.platform.ResourceNotFound
import com.labos.platform.nowMicros
import com.labos.pricing.Pricing
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

/**
 * Tells a patient by WhatsApp or SMS what their bill came to, what they paid and what is due (REQ-BILL-032,
 * ADR-159), when the desk asks. It names no test and isn't the bill, which the desk prints.
 */
@Service
internal class MessageBills(
    private val entitlements: Entitlements,
    private val policy: Policy,
    private val bills: BillRepository,
    private val find: FindBills,
    private val sent: BillMessageRepository,
    private val pricing: Pricing,
    private val patients: Patients,
    private val consents: Consents,
    private val labs: Labs,
    private val messaging: Messaging,
    private val auditLog: AuditLog,
    private val clock: Clock,
) {
    /**
     * Sends bill [id]'s message to its patient, by WhatsApp when they agreed to bills that way, otherwise by SMS.
     *
     * @throws BillCancelled if the bill is cancelled: it asks for nothing.
     * @throws BillOfClient if a client pays it, whose prices aren't the patient's to see.
     * @throws PatientNotReachable if the patient has no mobile number, or agreed to neither channel.
     */
    @Transactional
    fun send(id: BillId): Bill {
        entitlements.require(BillingFeatures.BILLS)
        policy.require(BillingPermissions.CREATE_BILLS, Purpose.BILLING)
        val details = sendable(id)
        val bill = details.bill
        val channel = channelFor(bill.patientId) ?: throw PatientNotReachable()
        val mobile = mobileOf(bill.patientId) ?: throw PatientNotReachable()
        val message = messaging.send(message(details, channel, mobile))
        val by = checkNotNull(ActorContext.current().userId) { "Staff send bills" }
        sent.insert(BillMessage(Ids.new(), bill.id, channel, message.value, clock.nowMicros(), by))
        auditLog.record(
            AuditEntry("billing.bill.messaged", "billing.bill", bill.id.value, Purpose.BILLING, mapOf("channel" to channel.code)),
        )
        return bill
    }

    /** Bill [id], unless it is cancelled or a client's to pay. */
    private fun sendable(id: BillId): BillDetails {
        val bill =
            bills.find(id)?.takeIf { policy.allows(BillingPermissions.CREATE_BILLS, it.siteId) } ?: throw ResourceNotFound("bill")
        val details = find.details(listOf(bill)).single()
        if (details.cancelled) throw BillCancelled()
        if (paidByClient(bill)) throw BillOfClient()
        return details
    }

    private fun paidByClient(bill: Bill): Boolean =
        bill.rateCard?.let { card -> card.client != null || card.id?.let(pricing::card)?.onCredit == true } == true

    private fun message(
        details: BillDetails,
        channel: MessageChannel,
        mobile: String,
    ): OutboundMessage {
        val patient = details.bill.patientId
        return OutboundMessage(
            channel = channel,
            recipient = mobile,
            template = TEMPLATE,
            language = consents.language(patient)?.takeIf { it in LANGUAGES } ?: LANGUAGES.first(),
            parameters =
                mapOf(
                    "labName" to MessageNames.labName(labs.current().legalName),
                    "number" to details.bill.number,
                    "total" to rupees(details.bill.total - details.credited),
                    "paid" to rupees(details.paid),
                    "due" to rupees(details.due),
                    "privacy" to consents.privacyLink(patient),
                ),
            // The privacy link is the patient's credential, so nothing of the message is kept once it is sent.
            sensitive = true,
        )
    }

    private fun channelFor(patient: PatientId): MessageChannel? =
        when {
            consents.has(patient, ConsentPurposes.BILL_BY_WHATSAPP) -> MessageChannel.WHATSAPP
            consents.has(patient, ConsentPurposes.BILL_BY_SMS) -> MessageChannel.SMS
            else -> null
        }

    /** The patient's own mobile number, or the first on their record when none is their own. */
    private fun mobileOf(patient: PatientId): String? {
        val mobiles = patients.mobiles(patient).orEmpty()
        return (mobiles.firstOrNull { it.relationship == SELF } ?: mobiles.firstOrNull())?.digits
    }

    private companion object {
        const val TEMPLATE = "billing.bill-summary"
        const val SELF = "self"
        const val PAISE_IN_RUPEE = 100
        val LANGUAGES = listOf("en", "hi")

        /** [amount] in plain rupees and paise, such as `1250.00`, as a template's variable takes it. */
        fun rupees(amount: Paise): String =
            "${amount.value / PAISE_IN_RUPEE}.${(amount.value % PAISE_IN_RUPEE).toString().padStart(2, '0')}"
    }
}
