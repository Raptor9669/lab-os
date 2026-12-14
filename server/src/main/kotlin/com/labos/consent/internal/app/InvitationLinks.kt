package com.labos.consent.internal.app

import com.labos.consent.internal.db.InvitationRepository
import com.labos.platform.PatientLinkKind
import com.labos.platform.PatientLinkToken
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.util.UUID

/**
 * Invitations' links, at `/c/<token>` (ADR-031). A link lets its patient choose while the
 * invitation is open, and shows what they recorded once it is answered, until it would have
 * expired. A replaced or expired link opens nothing.
 */
@Service
internal class InvitationLinks(
    private val invitations: InvitationRepository,
    private val clock: Clock,
) : PatientLinkKind {
    override val prefix: String = PREFIX

    @Transactional(readOnly = true)
    override fun patientFor(token: PatientLinkToken): UUID? =
        invitations.findByToken(token.hash)?.takeIf { it.opensAt(clock.instant()) }?.patientId?.value

    companion object {
        const val PREFIX = "c"
    }
}
