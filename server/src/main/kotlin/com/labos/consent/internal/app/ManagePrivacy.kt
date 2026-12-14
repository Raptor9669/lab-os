package com.labos.consent.internal.app

import com.labos.consent.internal.ConsentPermissions
import com.labos.consent.internal.db.NoticeRepository
import com.labos.consent.internal.domain.ConsentStatus
import com.labos.consent.internal.domain.NoticeNotPublished
import com.labos.consent.internal.domain.NoticeVersion
import com.labos.consent.internal.domain.PatientConsents
import com.labos.consent.internal.domain.PatientNotice
import com.labos.consent.internal.domain.PrivacyLink
import com.labos.consent.internal.domain.Withdrawal
import com.labos.consent.internal.domain.WithdrawalChannel
import com.labos.identity.PatientId
import com.labos.identity.Patients
import com.labos.platform.ActorContext
import com.labos.platform.PatientLinkToken
import com.labos.platform.PermissionDenied
import com.labos.platform.Policy
import com.labos.platform.Purpose
import com.labos.platform.ResourceNotFound
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/** What the privacy page shows: the lab's notice, whose page it is, and where they stand on each purpose. */
internal data class PrivacyPage(
    val notice: NoticeVersion,
    val initials: String,
    val consents: PatientConsents,
    /**
     * The notice versions, by number, under which the patient gave a consent they still hold for
     * a purpose the latest notice no longer offers: the page names the purpose as that notice did.
     */
    val earlierNotices: Map<Int, NoticeVersion>,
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
        )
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
    private fun linkFor(token: PatientLinkToken): PrivacyLink {
        val patient = ActorContext.current().patientId?.let(::PatientId)
        return privacyLinks.find(token)?.takeIf { it.patientId == patient } ?: throw PermissionDenied(ConsentPermissions.MANAGE_PRIVACY)
    }
}
