package com.labos.consent.internal.app

import com.labos.consent.internal.db.PrivacyLinkRepository
import com.labos.consent.internal.domain.PrivacyLink
import com.labos.identity.PatientId
import com.labos.platform.Ids
import com.labos.platform.PatientLinkKind
import com.labos.platform.PatientLinkToken
import com.labos.platform.PatientPages
import com.labos.platform.TenantContext
import com.labos.platform.nowMicros
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.util.UUID

/**
 * Links to patients' privacy pages, at `/p/<token>` (ADR-032). Each message to a patient carries a
 * new one, which opens their page until it expires.
 */
@Service
internal class PrivacyLinks(
    private val links: PrivacyLinkRepository,
    private val pages: PatientPages,
    private val clock: Clock,
) : PatientLinkKind {
    override val prefix: String = PREFIX

    @Transactional(readOnly = true)
    override fun patientFor(token: PatientLinkToken): UUID? = find(token)?.patientId?.value

    /** The open link [token] belongs to. */
    @Transactional(readOnly = true)
    fun find(token: PatientLinkToken): PrivacyLink? = links.findByToken(token.hash)?.takeIf { it.isOpen(clock.instant()) }

    /** A new link to [patient]'s privacy page, for a message to them; it joins the caller's transaction. */
    @Transactional
    fun issue(patient: PatientId): String {
        val now = clock.nowMicros()
        val token = PatientLinkToken.issue(TenantContext.current())
        links.insert(PrivacyLink(Ids.new(), patient, now, now + PrivacyLink.LIFETIME), token.hash)
        return pages.link(this, token)
    }

    companion object {
        const val PREFIX = "p"
    }
}
