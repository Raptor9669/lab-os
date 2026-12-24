package com.labos.connect.internal.app

import com.labos.connect.AnalyzerMessageReceiver
import com.labos.connect.DeviceMessageRefused
import com.labos.connect.PrintJobId
import com.labos.connect.SigningHelperReceiver
import com.labos.connect.events.PrintJobPrinted
import com.labos.connect.internal.ConnectProperties
import com.labos.connect.internal.ca.CertificateRequests
import com.labos.connect.internal.ca.DeviceCertificateAuthority
import com.labos.connect.internal.ca.DeviceSubject
import com.labos.connect.internal.ca.Pem
import com.labos.connect.internal.ca.serial
import com.labos.connect.internal.db.DeviceInboxRepository
import com.labos.connect.internal.db.DeviceMessageRepository
import com.labos.connect.internal.db.DeviceRepository
import com.labos.connect.internal.db.PrintJobRepository
import com.labos.connect.internal.domain.DeviceStatus
import com.labos.connect.internal.domain.DueJob
import com.labos.connect.internal.domain.PrintJobStatus
import com.labos.connect.protocol.Ack
import com.labos.connect.protocol.AnalyzerMessage
import com.labos.connect.protocol.CertificateIssued
import com.labos.connect.protocol.CertificateRequest
import com.labos.connect.protocol.DeviceKind
import com.labos.connect.protocol.Hello
import com.labos.connect.protocol.MessageType
import com.labos.connect.protocol.Outcome
import com.labos.connect.protocol.Payload
import com.labos.connect.protocol.ProtocolCodec
import com.labos.connect.protocol.ProtocolVersions
import com.labos.connect.protocol.ProtocolViolation
import com.labos.connect.protocol.SignDeclined
import com.labos.connect.protocol.SignResponse
import com.labos.connect.protocol.SigningCertificate
import com.labos.connect.protocol.Welcome
import com.labos.platform.Actor
import com.labos.platform.ActorContext
import com.labos.platform.AuditEntry
import com.labos.platform.AuditLog
import com.labos.platform.DeviceId
import com.labos.platform.Ids
import com.labos.platform.Purpose
import com.labos.platform.SiteId
import com.labos.platform.TenantContext
import com.labos.platform.TenantId
import com.labos.platform.UserId
import com.labos.platform.nowMicros
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.ObjectProvider
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Service
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.security.cert.CertificateException
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.UUID

/** A device whose certificate the channel accepted: who it is, for every message it sends. */
data class ConnectedDevice(
    val tenantId: TenantId,
    val deviceId: DeviceId,
    val kind: DeviceKind,
    /** An agent's site; null for a signing helper. */
    val siteId: SiteId?,
    /** A signing helper's signatory; null for an agent. */
    val userId: UserId?,
    /** Where its channel came from, or null when that can't be told. */
    val address: String?,
) {
    init {
        require((kind == DeviceKind.AGENT) == (siteId != null && userId == null)) { "An agent has a site; a signing helper, a signatory" }
    }
}

/** A message other modules queued for a device, to send now. */
internal data class QueuedMessage(
    val id: UUID,
    val payload: Payload,
)

/**
 * What the channel does for each device (REQ-CONN-002 to REQ-CONN-005, ADR-042, ADR-043). The
 * device's certificate is its credential, checked by [admit] when it connects, so there are no
 * staff permissions to check; each call runs in the device's tenant, as the device, in a
 * transaction of its own.
 */
@Service
internal class ChannelService(
    private val devices: DeviceRepository,
    private val printJobs: PrintJobRepository,
    private val deviceMessages: DeviceMessageRepository,
    private val inbox: DeviceInboxRepository,
    private val analyzerMessages: ObjectProvider<AnalyzerMessageReceiver>,
    private val signing: ObjectProvider<SigningHelperReceiver>,
    private val authority: DeviceCertificateAuthority,
    private val watch: DeviceWatch,
    private val properties: ConnectProperties,
    private val auditLog: AuditLog,
    private val events: ApplicationEventPublisher,
    private val clock: Clock,
    transactionManager: PlatformTransactionManager,
) {
    private val transactions = TransactionTemplate(transactionManager)
    private val codec = ProtocolCodec()

    /**
     * The device [subject] names, when it may connect with the certificate [serial]: the device
     * isn't revoked, the CA issued it that certificate, and no newer one of its has been used.
     * Using a newer certificate supersedes the older ones. [address] is where the channel came from.
     */
    fun admit(
        subject: DeviceSubject,
        serial: String,
        address: String?,
    ): ConnectedDevice? =
        TenantContext.runAs(subject.tenantId) {
            ActorContext.runAs(Actor.device(subject.deviceId)) {
                transactions.execute {
                    val device = devices.channelDevice(subject.deviceId)?.takeIf { it.status == DeviceStatus.ACTIVE }
                    val certificate = device?.let { devices.certificate(it.id, serial) }?.takeUnless { it.superseded }
                    if (device == null || certificate == null) {
                        null
                    } else {
                        devices.supersedeOlder(device.id, certificate, clock.nowMicros())
                        ConnectedDevice(subject.tenantId, device.id, device.kind, device.siteId, device.userId, address)
                    }
                }
            }
        }

    /**
     * Agrees the protocol version for the agent's [hello], sent at [sentAt] by its clock, and
     * records its version and clock, and watches it from then on (ADR-121). Null when the agent speaks no version the server speaks.
     */
    fun greet(
        device: ConnectedDevice,
        hello: Hello,
        sentAt: Instant,
    ): Welcome? {
        val version = ProtocolVersions.agree(hello.protocolVersions) ?: return null
        return inside(device) {
            val now = clock.nowMicros()
            val offset = Duration.between(sentAt, now)
            devices.greeted(device.deviceId, hello.agentVersion.take(MAX_VERSION_LENGTH), version, offset, device.address, now)
            if (device.kind == DeviceKind.AGENT) watch.start(device.deviceId, now)
            Welcome(version, device.deviceId.value, now, properties.channel.heartbeat.toSeconds().toInt())
        }
    }

    /** Records the device's heartbeat; says whether it may stay connected. */
    fun heartbeat(device: ConnectedDevice): Boolean =
        inside(device) {
            devices.seen(device.deviceId, clock.nowMicros()) ==
                DeviceStatus.ACTIVE
        }

    /**
     * Records how the print job or queued message [ack] acknowledges went; an acknowledgement of
     * anything else, or a repeat, changes nothing.
     */
    fun acknowledged(
        device: ConnectedDevice,
        ack: Ack,
    ) {
        inside(device) {
            val now = clock.nowMicros()
            val done = ack.outcome == Outcome.DONE
            val status = if (done) PrintJobStatus.PRINTED else PrintJobStatus.FAILED
            val job = PrintJobId(ack.messageId)
            if (printJobs.complete(job, device.deviceId, status, ack.reason, now)) {
                if (done) events.publishEvent(PrintJobPrinted(Ids.new(), device.tenantId, now, job))
            } else {
                val completed = deviceMessages.complete(ack.messageId, device.deviceId, done, ack.reason, now)
                if (completed && !done) log.warn("Device {} couldn't take message {}: {}", device.deviceId, ack.messageId, ack.reason)
            }
        }
    }

    /**
     * Hands the analyzer [message], which the device sent as [messageId], to the instruments
     * module, once: a repeat is only acknowledged. The acknowledgement says whether it is stored,
     * or why it was refused.
     */
    fun analyzerMessage(
        device: ConnectedDevice,
        messageId: UUID,
        message: AnalyzerMessage,
    ): Ack {
        val receiver = analyzerMessages.ifAvailable ?: return Ack.failed(messageId, "This server doesn't take analyzer messages")
        return try {
            inside(device) {
                if (inbox.receive(device.deviceId, messageId, clock.nowMicros())) {
                    receiver.received(device.deviceId, messageId, message)
                }
            }
            Ack.done(messageId)
        } catch (refused: DeviceMessageRefused) {
            log.warn("Refused analyzer message {} from device {}: {}", messageId, device.deviceId, refused.message)
            Ack.failed(messageId, refused.message.orEmpty())
        }
    }

    /**
     * Hands what a signing helper sent about signing to the reporting module (ADR-049), as the
     * helper's signatory acting through it. It isn't kept in the inbox: the reporting module takes a
     * repeat as it took the first, so a helper whose acknowledgement was lost hears the same again.
     * The acknowledgement says whether it was taken, or why not.
     */
    fun signingMessage(
        device: ConnectedDevice,
        messageId: UUID,
        payload: Payload,
    ): Ack {
        val signatory = checkNotNull(device.userId) { "Only a signing helper signs" }
        val receiver = signing.ifAvailable ?: return Ack.failed(messageId, "This server doesn't take signatures")
        return try {
            TenantContext.runAs(device.tenantId) {
                ActorContext.runAs(Actor.user(signatory, deviceId = device.deviceId)) { deliver(receiver, payload) }
            }
            Ack.done(messageId)
        } catch (refused: DeviceMessageRefused) {
            log.info("Signing helper {}'s {} was refused: {}", device.deviceId, MessageType.of(payload).code, refused.message)
            Ack.failed(messageId, refused.message.orEmpty())
        } catch (invalid: CertificateException) {
            Ack.failed(messageId, "The certificate couldn't be read: ${invalid.message}")
        }
    }

    private fun deliver(
        receiver: SigningHelperReceiver,
        payload: Payload,
    ) {
        when (payload) {
            is SigningCertificate -> {
                receiver.certificateOffered(Pem.certificates(payload.chain).ifEmpty { throw CertificateException("No certificate") })
            }

            is SignResponse -> {
                val certificate = Pem.certificates(payload.certificate).firstOrNull() ?: throw CertificateException("No certificate")
                val signatures = payload.signatures.associate { it.reportId to it.bytes() }
                if (signatures.size != payload.signatures.size) throw DeviceMessageRefused("A report was signed twice")
                receiver.signed(payload.batchId, certificate, signatures)
            }

            is SignDeclined -> {
                receiver.declined(payload.batchId, payload.reason, payload.detail)
            }

            else -> {
                error("${MessageType.of(payload).code} isn't about signing")
            }
        }
    }

    /**
     * Issues a certificate for the key in [request], the device's message [messageId], once: a
     * repeat of a message already processed gives null, and the device is only acknowledged.
     * Throws [com.labos.connect.internal.domain.CertificateRequestInvalid] for a request the CA
     * doesn't sign.
     */
    fun certificateRequested(
        device: ConnectedDevice,
        messageId: UUID,
        request: CertificateRequest,
    ): CertificateIssued? {
        val publicKey = CertificateRequests.publicKeyOf(request.csr)
        return inside(device) {
            val now = clock.nowMicros()
            if (!inbox.receive(device.deviceId, messageId, now)) return@inside null
            val expiresAt = now + properties.certificates.lifetime
            val certificate = authority.issue(publicKey, DeviceSubject(device.tenantId, device.deviceId), now, expiresAt)
            devices.insertCertificate(device.deviceId, certificate.serial(), now, expiresAt)
            auditLog.record(
                AuditEntry(
                    "connect.device.certificate-issued",
                    EnrolDevice.ENTITY,
                    device.deviceId.value,
                    Purpose.CARE,
                    detail = mapOf("certificate" to certificate.serial(), "expiresAt" to expiresAt.toString()),
                ),
            )
            CertificateIssued(messageId, Pem.write(certificate, authority.certificate))
        }
    }

    /** The device's jobs to send now, oldest first. */
    fun dueJobs(device: ConnectedDevice): List<DueJob> =
        inside(device) {
            val now = clock.nowMicros()
            printJobs.due(device.deviceId, now, now - properties.printJobs.resendAfter, MAX_JOBS_AT_ONCE)
        }

    /**
     * The messages queued for the device to send now, oldest first. One whose payload can't be read
     * again is failed rather than sent.
     */
    fun dueMessages(device: ConnectedDevice): List<QueuedMessage> =
        inside(device) {
            val now = clock.nowMicros()
            deviceMessages.due(device.deviceId, now, now - properties.printJobs.resendAfter, MAX_JOBS_AT_ONCE).mapNotNull { due ->
                try {
                    QueuedMessage(due.id, codec.payload(checkNotNull(MessageType.fromCode(due.type)) { "Type ${due.type}" }, due.payload))
                } catch (unreadable: ProtocolViolation) {
                    deviceMessages.complete(due.id, device.deviceId, done = false, reason = unreadable.message, at = now)
                    null
                }
            }
        }

    /** Records that [messages] went to the device. */
    fun messagesSent(
        device: ConnectedDevice,
        messages: Collection<UUID>,
    ) {
        if (messages.isEmpty()) return
        inside(device) { deviceMessages.sent(messages, clock.nowMicros()) }
    }

    /** Records that [jobs] went to the device. */
    fun sent(
        device: ConnectedDevice,
        jobs: Collection<PrintJobId>,
    ) {
        if (jobs.isEmpty()) return
        inside(device) { printJobs.sent(jobs, clock.nowMicros()) }
    }

    private fun <T> inside(
        device: ConnectedDevice,
        work: () -> T,
    ): T =
        TenantContext.runAs(device.tenantId) {
            ActorContext.runAs(Actor.device(device.deviceId, device.siteId)) {
                transactions.execute { work() }
            }
        }

    private companion object {
        const val MAX_VERSION_LENGTH = 64
        const val MAX_JOBS_AT_ONCE = 20
        val log = LoggerFactory.getLogger(ChannelService::class.java)
    }
}
