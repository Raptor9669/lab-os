package com.labos.consent.internal.app

import com.labos.consent.internal.db.InvitationRepository
import com.labos.consent.internal.db.PrivacyLinkRepository
import com.labos.consent.internal.domain.InvitationEnd
import com.labos.identity.PatientId
import com.labos.identity.events.PatientContactRemoved
import com.labos.platform.TenantEventListener
import org.springframework.stereotype.Component
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Instant

/**
 * Closes a patient's privacy page links and open invitation when a number or address leaves their
 * record (ADR-140): whoever has the old number could otherwise read and withdraw their consent. It
 * runs as the system, for an event; identity audited the change.
 */
@Service
internal class CloseLinks(
    private val privacyLinks: PrivacyLinkRepository,
    private val invitations: InvitationRepository,
) {
    /** Closes those made before [removedAt]; one made since went to the record as it now is. */
    @Transactional
    fun contactRemoved(
        patient: PatientId,
        removedAt: Instant,
    ) {
        privacyLinks.closeAll(patient, removedAt)
        invitations.closeOpen(patient, removedAt, InvitationEnd.NUMBER_REMOVED)
    }
}

/** Hears from identity of a number or address taken off a patient's record. */
@Component
internal class ContactRemovedListener(
    private val links: CloseLinks,
) {
    @TenantEventListener
    fun on(event: PatientContactRemoved) = links.contactRemoved(event.patientId, event.occurredAt)
}
