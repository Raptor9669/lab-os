package com.labos.connect.internal.app

import com.labos.connect.internal.ConnectFeatures
import com.labos.connect.internal.ConnectPermissions
import com.labos.connect.internal.ConnectProperties
import com.labos.connect.internal.ca.CertificateRequests
import com.labos.connect.internal.ca.DeviceCertificateAuthority
import com.labos.connect.internal.ca.DeviceSubject
import com.labos.connect.internal.ca.Pem
import com.labos.connect.internal.ca.serial
import com.labos.connect.internal.db.DeviceMessageRepository
import com.labos.connect.internal.db.DeviceRepository
import com.labos.connect.internal.db.PairingRepository
import com.labos.connect.internal.db.SigningHelperRepository
import com.labos.connect.internal.domain.DeviceStatus
import com.labos.connect.internal.domain.EnrolmentCode
import com.labos.connect.internal.domain.InvalidHelperName
import com.labos.connect.internal.domain.Pairing
import com.labos.connect.internal.domain.PairingRefused
import com.labos.connect.internal.domain.Presence
import com.labos.connect.internal.domain.SigningHelper
import com.labos.connect.protocol.Channel
import com.labos.connect.protocol.PairingStarted
import com.labos.connect.protocol.PairingStatus
import com.labos.platform.Actor
import com.labos.platform.ActorContext
import com.labos.platform.AuditEntry
import com.labos.platform.AuditLog
import com.labos.platform.DeviceId
import com.labos.platform.Entitlements
import com.labos.platform.Ids
import com.labos.platform.Labs
import com.labos.platform.Policy
import com.labos.platform.Purpose
import com.labos.platform.RateLimit
import com.labos.platform.RateLimits
import com.labos.platform.ResourceNotFound
import com.labos.platform.TenantContext
import com.labos.platform.TenantEventListener
import com.labos.platform.TenantId
import com.labos.platform.TenantStatus
import com.labos.platform.Tenants
import com.labos.platform.UserDeactivated
import com.labos.platform.UserId
import com.labos.platform.nowMicros
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import org.springframework.stereotype.Service
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.annotation.Transactional
import org.springframework.transaction.support.TransactionSynchronization
import org.springframework.transaction.support.TransactionSynchronizationManager
import org.springframework.transaction.support.TransactionTemplate
import java.time.Clock
import java.util.UUID

/** Where a pairing stands, and once paired, the helper and its certificate. */
data class PairingState(
    val status: PairingStatus,
    val deviceId: DeviceId? = null,
    /** The helper's certificate, then the device CA's, in PEM. */
    val certificate: String? = null,
)

/**
 * Pairs a signing helper with its signatory (REQ-CONN-008, guide §10.4 step 1, ADR-049). The helper
 * starts a pairing for its lab with a certificate request, and shows the code it gets. The
 * signatory, signed in to the staff web, enters the code: the helper becomes theirs, a device of its
 * own kind, and the device CA issues its certificate, which the helper then fetches. A code is valid
 * for a short time and used once, and only its hash is kept; an unknown, used or expired code is
 * refused the same way. Starting and checking are rate-limited for each lab and address.
 */
@Service
internal class PairSigningHelper(
    private val tenants: Tenants,
    private val entitlements: Entitlements,
    private val policy: Policy,
    private val pairings: PairingRepository,
    private val helpers: SigningHelperRepository,
    private val devices: DeviceRepository,
    private val authority: DeviceCertificateAuthority,
    private val rateLimits: RateLimits,
    private val properties: ConnectProperties,
    private val auditLog: AuditLog,
    private val clock: Clock,
    transactionManager: PlatformTransactionManager,
) {
    private val transactions = TransactionTemplate(transactionManager)
    private val starts = RateLimit("connect.pairing", properties.pairing.attemptsPerLab, properties.pairing.attemptPeriod)
    private val checks = RateLimit("connect.pairing.check", properties.pairing.checksPerPairing, properties.pairing.attemptPeriod)

    /** Starts a pairing in [lab] for the key in [certificateRequest], sent from [from]; null when the lab can't take one. */
    fun start(
        lab: String,
        certificateRequest: String,
        from: String,
    ): PairingStarted? {
        rateLimits.take(starts, "${lab.lowercase()}:$from")
        // Checked now, so a request the CA won't sign is refused before a code is shown.
        CertificateRequests.publicKeyOf(certificateRequest)
        val tenant = activeLab(lab) ?: return null
        val code = EnrolmentCode.issue()
        val now = clock.nowMicros()
        val pairing = Pairing(Ids.new(), certificateRequest, now, now + properties.pairing.codeLifetime)
        TenantContext.runAs(tenant) {
            ActorContext.runAs(Actor.SYSTEM) { transactions.executeWithoutResult { pairings.insert(pairing, code.hash) } }
        }
        return PairingStarted(pairing.id, code.display, pairing.expiresAt)
    }

    /** Where the pairing [id] of [lab] stands; null when the lab has no such pairing. */
    fun check(
        lab: String,
        id: UUID,
        from: String,
    ): PairingState? {
        rateLimits.take(checks, "$id:$from")
        val tenant = activeLab(lab) ?: return null
        return TenantContext.runAs(tenant) {
            ActorContext.runAs(Actor.SYSTEM) {
                transactions.execute {
                    pairings.find(id)?.let { pairing ->
                        PairingState(pairing.status(clock.instant()), pairing.deviceId, pairing.certificate)
                    }
                }
            }
        }
    }

    /**
     * The signed-in signatory enters the [code] their helper shows, and calls the PC it is on
     * [name]: the helper becomes theirs, with a certificate of its own.
     */
    @Transactional
    fun pair(
        code: String,
        name: String,
    ): SigningHelper {
        entitlements.require(ConnectFeatures.DEVICES)
        policy.require(ConnectPermissions.PAIR_SIGNING_HELPERS, Purpose.CARE)
        val signatory = checkNotNull(ActorContext.current().userId) { "Only a person pairs a signing helper" }
        val named = name.trim()
        if (named.isEmpty() || named.length > MAX_NAME_LENGTH) throw InvalidHelperName()
        val entered = EnrolmentCode.parse(code) ?: throw PairingRefused()
        val now = clock.nowMicros()
        val pairing = pairings.lockOpen(entered.hash, now) ?: throw PairingRefused()
        val helper = SigningHelper(DeviceId(Ids.new()), signatory, named, DeviceStatus.ACTIVE, now)
        helpers.insert(helper)
        val expiresAt = now + properties.certificates.lifetime
        val certificate =
            authority.issue(CertificateRequests.publicKeyOf(pairing.csr), DeviceSubject(TenantContext.current(), helper.id), now, expiresAt)
        devices.insertCertificate(helper.id, certificate.serial(), now, expiresAt)
        pairings.paired(pairing.id, signatory, helper.id, Pem.write(certificate, authority.certificate), now)
        auditLog.record(
            AuditEntry(
                "connect.signing-helper.paired",
                EnrolDevice.ENTITY,
                helper.id.value,
                Purpose.CARE,
                detail = mapOf("pairing" to pairing.id, "certificate" to certificate.serial()),
            ),
        )
        return helper
    }

    private fun activeLab(lab: String): TenantId? = tenants.findBySlug(lab.lowercase())?.takeIf { it.status == TenantStatus.ACTIVE }?.id

    private companion object {
        const val MAX_NAME_LENGTH = InvalidHelperName.MAX_LENGTH
    }
}

/**
 * Signing helpers as staff see them (REQ-CONN-008): a signatory sees and revokes their own; the lab
 * admin sees and revokes everyone's, as for any device; and a deactivated account's helpers are
 * revoked at once (plan §11). Revoking refuses the helper's certificates from then on and closes
 * its channel, and the sign requests still waiting for it expire.
 */
@Service
internal class ManageSigningHelpers(
    private val policy: Policy,
    private val labs: Labs,
    private val helpers: SigningHelperRepository,
    private val deviceMessages: DeviceMessageRepository,
    private val devices: DeviceRepository,
    private val channels: DeviceChannels,
    private val properties: ConnectProperties,
    private val auditLog: AuditLog,
    private val clock: Clock,
) {
    /** The signed-in signatory's own helpers, newest first, with the lab's ID a new one pairs with. */
    @Transactional(readOnly = true)
    fun mine(): MyHelpers {
        policy.require(ConnectPermissions.PAIR_SIGNING_HELPERS, Purpose.CARE)
        return MyHelpers(labs.current().slug, states(helpers.of(signedIn())))
    }

    /** Every helper in the lab, newest first: the lab admin's view. */
    @Transactional(readOnly = true)
    fun all(): List<HelperState> {
        policy.require(ConnectPermissions.VIEW_DEVICES, Purpose.CARE)
        return states(helpers.all())
    }

    /** Revokes one of the signed-in signatory's own helpers. */
    @Transactional
    fun revokeOwn(id: DeviceId): HelperState {
        policy.require(ConnectPermissions.PAIR_SIGNING_HELPERS, Purpose.CARE)
        val helper = helpers.lockAndFind(id)?.takeIf { it.userId == signedIn() } ?: throw ResourceNotFound("signing helper")
        return revoke(helper, "connect.signing-helper.revoked")
    }

    /** Revokes any helper in the lab: the lab admin's act. */
    @Transactional
    fun revokeAny(id: DeviceId): HelperState {
        policy.require(ConnectPermissions.REVOKE_DEVICES, Purpose.CARE)
        val helper = helpers.lockAndFind(id) ?: throw ResourceNotFound("signing helper")
        return revoke(helper, "connect.signing-helper.revoked")
    }

    /** Revokes every helper of [user], whose account was deactivated: the system's act, as the account no longer signs. */
    @Transactional
    fun revokeAllOf(user: UserId) {
        helpers.of(user).filter { it.status == DeviceStatus.ACTIVE }.forEach { found ->
            helpers.lockAndFind(found.id)?.let { revoke(it, "connect.signing-helper.revoked-with-account") }
        }
    }

    private fun revoke(
        helper: SigningHelper,
        action: String,
    ): HelperState {
        val now = clock.nowMicros()
        if (helper.status == DeviceStatus.REVOKED) return HelperState(helper, helper.presence(now, properties.channel.offlineAfter))
        val by = ActorContext.current().userId
        devices.revoke(helper.id, now, by)
        val expired = deviceMessages.expireAll(helper.id, "The signing helper was revoked", now)
        auditLog.record(
            AuditEntry(action, EnrolDevice.ENTITY, helper.id.value, Purpose.CARE, detail = mapOf("signatory" to helper.userId.value)),
        )
        TransactionSynchronizationManager.registerSynchronization(
            object : TransactionSynchronization {
                override fun afterCommit() = channels.disconnect(helper.id, Channel.CLOSE_REVOKED, "This signing helper was revoked")
            },
        )
        if (expired > 0) log.info("Revoking signing helper {} expired {} sign requests", helper.id, expired)
        val revoked = helper.copy(status = DeviceStatus.REVOKED, revokedAt = now, revokedBy = by)
        return HelperState(revoked, revoked.presence(now, properties.channel.offlineAfter))
    }

    private fun states(all: List<SigningHelper>): List<HelperState> {
        val now = clock.instant()
        return all.map { HelperState(it, it.presence(now, properties.channel.offlineAfter)) }
    }

    private fun signedIn(): UserId = checkNotNull(ActorContext.current().userId) { "Only a person has signing helpers" }

    private companion object {
        val log = LoggerFactory.getLogger(ManageSigningHelpers::class.java)
    }
}

/** A signing helper, and whether it is there now. */
data class HelperState(
    val helper: SigningHelper,
    val presence: Presence,
)

/** A signatory's own helpers, and the lab's ID a new helper asks for when it pairs. */
data class MyHelpers(
    val lab: String,
    val helpers: List<HelperState>,
)

/** Hears of deactivated accounts from platform, and revokes their signing helpers. */
@Component
internal class SigningHelperListener(
    private val manage: ManageSigningHelpers,
) {
    @TenantEventListener
    fun on(event: UserDeactivated) = manage.revokeAllOf(event.userId)
}
