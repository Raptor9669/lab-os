package com.labos.connect.internal.app

import com.labos.connect.ConnectedHelper
import com.labos.connect.PresenceEvidence
import com.labos.connect.SignatureRequest
import com.labos.connect.SigningHelpers
import com.labos.connect.internal.ConnectProperties
import com.labos.connect.internal.db.DeviceRepository
import com.labos.connect.internal.db.SigningHelperRepository
import com.labos.connect.internal.domain.Presence
import com.labos.connect.protocol.SignRequest
import com.labos.platform.DeviceId
import com.labos.platform.SiteId
import com.labos.platform.UserId
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

/**
 * Signatories' signing helpers, as the reporting module reaches them (ADR-049): which is connected,
 * whether it is at a site, and the sign requests queued for it.
 */
@Service
internal class SigningHelperService(
    private val helpers: SigningHelperRepository,
    private val devices: DeviceRepository,
    private val outbox: DeviceOutbox,
    private val properties: ConnectProperties,
    private val clock: Clock,
) : SigningHelpers {
    @Transactional(readOnly = true)
    override fun connected(user: UserId): ConnectedHelper? =
        helpers.connected(user, clock.instant() - properties.channel.offlineAfter)?.let { ConnectedHelper(it.id, it.name) }

    @Transactional(readOnly = true)
    override fun presence(
        helper: DeviceId,
        site: SiteId,
    ): PresenceEvidence? {
        val now = clock.instant()
        val connected = helpers.find(helper)?.takeIf { it.presence(now, properties.channel.offlineAfter) == Presence.ONLINE }
        val address = connected?.address ?: return null
        val agent = devices.agentAt(site, address, now - properties.channel.offlineAfter) ?: return null
        return PresenceEvidence(agent.id, agent.name, address)
    }

    @Transactional(propagation = Propagation.MANDATORY)
    override fun requestSignatures(
        helper: DeviceId,
        request: SignatureRequest,
    ) {
        val message =
            SignRequest(
                batchId = request.batchId,
                signatory = request.signatory,
                certificate = request.certificateFingerprint,
                expiresAt = request.expiresAt,
                items = request.items.map { SignRequest.ToSign.of(it.reportId, it.toBeSigned) },
            )
        outbox.queue(helper, message, request.expiresAt, key = "sign:${request.batchId}")
    }
}
