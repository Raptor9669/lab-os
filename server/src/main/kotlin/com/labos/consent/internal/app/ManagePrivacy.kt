package com.labos.consent.internal.app

import com.labos.consent.internal.ConsentPermissions
import com.labos.consent.internal.db.BreachRecipientRepository
import com.labos.consent.internal.db.NoticeRepository
import com.labos.consent.internal.db.RightsRequestRepository
import com.labos.consent.internal.domain.CodeScope
import com.labos.consent.internal.domain.ConsentStatus
import com.labos.consent.internal.domain.MobileCheck
import com.labos.consent.internal.domain.MobileNotOnRecord
import com.labos.consent.internal.domain.Nominee
import com.labos.consent.internal.domain.NoticeNotPublished
import com.labos.consent.internal.domain.NoticeVersion
import com.labos.consent.internal.domain.PatientBreachNotice
import com.labos.consent.internal.domain.PatientConsents
import com.labos.consent.internal.domain.PatientNotice
import com.labos.consent.internal.domain.PrivacyLink
import com.labos.consent.internal.domain.RequestAsked
import com.labos.consent.internal.domain.RequestChannel
import com.labos.consent.internal.domain.RightsRequest
import com.labos.consent.internal.domain.RightsRequestType
import com.labos.consent.internal.domain.Withdrawal
import com.labos.consent.internal.domain.WithdrawalChannel
import com.labos.consent.internal.domain.WrongCode
import com.labos.identity.PatientId
import com.labos.identity.PatientMobile
import com.labos.identity.Patients
import com.labos.integration.MessageChannel
import com.labos.platform.ActorContext
import com.labos.platform.PatientLinkToken
import com.labos.platform.PermissionDenied
import com.labos.platform.Policy
import com.labos.platform.Purpose
import com.labos.platform.ResourceNotFound
import com.labos.platform.RetentionEntry
import com.labos.platform.RetentionSchedule
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Duration
import java.util.UUID

/** What the privacy page shows: the lab's notice, whose page it is, where they stand on each purpose, and their requests. */
internal data class PrivacyPage(
    val notice: NoticeVersion,
    val initials: String,
    val consents: PatientConsents,
    /**
     * The notice versions, by number, under which the patient gave a consent they still hold for
     * a purpose the latest notice no longer offers: the page names the purpose as that notice did.
     */
    val earlierNotices: Map<Int, NoticeVersion>,
    /** The patient's rights requests, newest first (ADR-033). */
    val requests: List<RightsRequest> = emptyList(),
    val nominee: Nominee? = null,
    /** How long the lab takes to answer each type of request, as the page publishes it. */
    val periods: Map<RightsRequestType, Duration> = emptyMap(),
    /** The retention schedule's entries, which name the records an erasure kept. */
    val retention: List<RetentionEntry> = emptyList(),
    /** The notices of breaches the patient was told of, newest first (ADR-034). */
    val breaches: List<PatientBreachNotice> = emptyList(),
)

/**
 * What the page for making a request shows: how long the lab takes to answer each type, the
 * numbers a code can go to, and the code sent through it, if any.
 */
internal data class RequestPage(
    val notice: NoticeVersion,
    val initials: String,
    val periods: Map<RightsRequestType, Duration>,
    val mobiles: List<PatientMobile>,
    val check: MobileCheck?,
)

/**
 * The patient's own privacy page, opened from a link in a message (ADR-032). The patient sees what
 * they consent to and withdraws what they choose, on their own record only: the link fixes whose.
 */
@Service
internal class ManagePrivacy(
    private val policy: Policy,
    private val patients: Patients,
    private val notices: NoticeRepository,
    private val standings: ConsentStandings,
    private val privacyLinks: PrivacyLinks,
    private val withdrawer: ConsentWithdrawer,
    private val requests: RightsRequestRepository,
    private val mobileChecks: MobileChecks,
    private val intake: RightsRequestIntake,
    private val properties: RightsRequestProperties,
    private val schedule: RetentionSchedule,
    private val breaches: BreachRecipientRepository,
) {
    @Transactional(readOnly = true)
    fun open(token: PatientLinkToken): PrivacyPage {
        policy.require(ConsentPermissions.MANAGE_PRIVACY, Purpose.STATUTORY)
        val patient = linkFor(token).patientId
        val notice = notices.latestVersion(PatientNotice.TEMPLATE) ?: throw NoticeNotPublished()
        val consents = standings.of(patient, notice)
        val earlier =
            consents.purposes
                .filter { it.status == ConsentStatus.GIVEN && it.purpose !in notice.purposes }
                .mapNotNull { it.noticeVersion }
                .distinct()
                .associateWith { number -> checkNotNull(notices.findVersion(PatientNotice.TEMPLATE, number)) }
        return PrivacyPage(
            notice = notice,
            initials = patients.initials(patient) ?: throw ResourceNotFound("patient"),
            consents = consents,
            earlierNotices = earlier,
            requests = requests.forPatient(patient),
            nominee = requests.currentNominee(patient),
            periods = periods(),
            retention = schedule.entries,
            breaches = breaches.noticesFor(patient),
        )
    }

    /** The page for making a request, with the code [mobileCheckId] the patient was sent through it, if any. */
    @Transactional(readOnly = true)
    fun requestPage(
        token: PatientLinkToken,
        mobileCheckId: UUID?,
    ): RequestPage {
        policy.require(ConsentPermissions.MANAGE_PRIVACY, Purpose.STATUTORY)
        val link = linkFor(token)
        val patient = link.patientId
        return RequestPage(
            notice = notices.latestVersion(PatientNotice.TEMPLATE) ?: throw NoticeNotPublished(),
            initials = patients.initials(patient) ?: throw ResourceNotFound("patient"),
            periods = periods(),
            mobiles = patients.mobiles(patient).orEmpty(),
            check = mobileCheckId?.let { mobileChecks.unused(patient, it, CodeScope.PrivacyPage(link.id)) },
        )
    }

    /** Sends a code, to confirm who is asking, to the number at [mobileIndex] of the patient's record, by [channel], in [language]. */
    @Transactional
    fun sendRequestCode(
        token: PatientLinkToken,
        mobileIndex: Int,
        channel: MessageChannel,
        language: String,
    ): MobileCheck {
        policy.require(ConsentPermissions.MANAGE_PRIVACY, Purpose.STATUTORY)
        val link = linkFor(token)
        val number = patients.mobiles(link.patientId)?.getOrNull(mobileIndex) ?: throw MobileNotOnRecord()
        val notice = mobileChecks.noticeIn(language)
        return mobileChecks.send(link.patientId, number, channel, language, notice, CodeScope.PrivacyPage(link.id))
    }

    /** Checks the code in a transaction of its own, so a wrong one counts. Call it before [makeRequest]. */
    @Transactional(noRollbackFor = [WrongCode::class])
    fun checkRequestCode(
        token: PatientLinkToken,
        mobileCheckId: UUID,
        code: String,
    ) {
        policy.require(ConsentPermissions.MANAGE_PRIVACY, Purpose.STATUTORY)
        val link = linkFor(token)
        mobileChecks.attempt(link.patientId, mobileCheckId, code, CodeScope.PrivacyPage(link.id))
    }

    /** Makes the request [asked], its identity checked by the code [checkRequestCode] accepted. */
    @Transactional
    fun makeRequest(
        token: PatientLinkToken,
        asked: RequestAsked,
        mobileCheckId: UUID,
        code: String,
    ): RightsRequest {
        policy.require(ConsentPermissions.MANAGE_PRIVACY, Purpose.STATUTORY)
        val link = linkFor(token)
        return intake.open(link.patientId, asked, RequestChannel.WEB, link, IdentityProof.Code(mobileCheckId, code))
    }

    /** Withdraws the patient's consent to [purposes]. */
    @Transactional
    fun withdraw(
        token: PatientLinkToken,
        purposes: List<String>,
    ): Withdrawal {
        policy.require(ConsentPermissions.MANAGE_PRIVACY, Purpose.STATUTORY)
        val link = linkFor(token)
        return withdrawer.withdraw(link.patientId, purposes, WithdrawalChannel.WEB, link)
    }

    /** The open link [token] belongs to, when it is the current patient's. */
    private fun periods(): Map<RightsRequestType, Duration> = RightsRequestType.entries.associateWith(properties::periodFor)

    private fun linkFor(token: PatientLinkToken): PrivacyLink {
        val patient = ActorContext.current().patientId?.let(::PatientId)
        return privacyLinks.find(token)?.takeIf { it.patientId == patient } ?: throw PermissionDenied(ConsentPermissions.MANAGE_PRIVACY)
    }
}
