package com.labos.labconnect.signer

import com.labos.connect.protocol.Ack
import com.labos.connect.protocol.DeclineReason
import com.labos.connect.protocol.Outcome
import com.labos.connect.protocol.Payload
import com.labos.connect.protocol.ReportSignatures
import com.labos.connect.protocol.SignDeclined
import com.labos.connect.protocol.SignRequest
import com.labos.connect.protocol.SignResponse
import com.labos.labconnect.common.DeviceKeys
import com.labos.labconnect.common.Outbox
import org.slf4j.LoggerFactory
import java.security.MessageDigest
import java.security.cert.X509Certificate
import java.time.Clock
import java.time.Instant
import java.util.HexFormat
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Signs the batches the cloud asks the signatory to (guide §10.4 steps 3 and 4, ADR-049), one at a
 * time, off the channel's thread, as the signatory may take minutes over the PIN. It asks only
 * with the token's certificate the batch names, signs nothing but reports ([ReportSignatures]),
 * never signs a batch twice, and never without the signatory's PIN. What it answers is sent again
 * on the next connection until the cloud acknowledges it, so an answer is never lost to a dropped
 * connection.
 */
class Signer(
    private val token: SigningToken,
    private val approver: Approver,
    private val clock: Clock,
) : AutoCloseable {
    private val desk = Executors.newSingleThreadExecutor(Thread.ofPlatform().name("lab-connect-signing").daemon().factory())

    /** The batches taken, until they expire: a request sent again is not signed again. */
    private val taken = ConcurrentHashMap<UUID, Instant>()

    /** Answers not yet acknowledged, by message ID. */
    private val unanswered = ConcurrentHashMap<UUID, Answer>()

    @Volatile
    private var outbox: Outbox? = null

    /** A connection was welcomed: answers go on it from now on, those not yet acknowledged first. */
    fun connected(outbox: Outbox) {
        this.outbox = outbox
        val now = clock.instant()
        unanswered.entries.removeIf { (_, answer) -> !now.isBefore(answer.expiresAt) }
        unanswered.forEach { (id, answer) -> outbox.send(answer.payload, id) }
    }

    /** Takes [request], unless it was taken already. */
    fun requested(request: SignRequest) {
        val now = clock.instant()
        taken.entries.removeIf { (_, expiresAt) -> !now.isBefore(expiresAt) }
        if (taken.putIfAbsent(request.batchId, request.expiresAt) != null) {
            log.info("Batch {} was taken already", request.batchId)
            return
        }
        desk.execute { sign(request) }
    }

    /** Whether [ack] answered one of the helper's answers, and if so tells the signatory how it went. */
    fun acknowledged(ack: Ack): Boolean {
        val answer = unanswered.remove(ack.messageId) ?: return false
        when {
            ack.outcome == Outcome.FAILED -> {
                approver.tell(Notice(Notice.Level.WARNING, "Lab OS didn't take the signatures: ${ack.reason.orEmpty()}"))
            }

            answer.payload is SignResponse -> {
                approver.tell(Notice(Notice.Level.INFO, "Signed ${answer.payload.signatures.size} reports"))
            }
        }
        return true
    }

    override fun close() {
        desk.shutdownNow()
        desk.awaitTermination(1, TimeUnit.SECONDS)
    }

    private fun sign(request: SignRequest) {
        val payload =
            try {
                signed(request)
            } catch (failure: TokenFailure) {
                log.warn("Batch {} wasn't signed: {}", request.batchId, failure.message)
                approver.tell(Notice(Notice.Level.WARNING, failure.message.orEmpty()))
                SignDeclined(request.batchId, failure.reason, failure.message?.take(SignDeclined.MAX_DETAIL_LENGTH))
            }
        if (payload is SignDeclined && payload.reason == DeclineReason.EXPIRED && !clock.instant().isBefore(request.expiresAt)) {
            approver.tell(Notice(Notice.Level.WARNING, "A batch expired before it was signed: authorise it again in Lab OS"))
        }
        answer(payload, request.expiresAt)
    }

    /** The token's signatures of [request], or why there are none. */
    private fun signed(request: SignRequest): Payload {
        if (!clock.instant().isBefore(request.expiresAt)) return SignDeclined(request.batchId, DeclineReason.EXPIRED)
        val chain =
            token.certificates().firstOrNull { fingerprint(it.first()) == request.certificate }
                ?: throw TokenFailure(DeclineReason.CERTIFICATE_NOT_FOUND, "The token in this PC isn't the one registered in Lab OS")
        val certificate = chain.first()
        val data = request.items.map { it.bytes() }
        // Whoever sent it: the key is the signatory's own, good for far more than reports.
        if (!data.all { ReportSignatures.isToBeSigned(it, certificate) }) {
            throw TokenFailure(DeclineReason.NOT_A_REPORT, "Lab OS sent something that isn't a report to sign, so nothing was signed")
        }
        var prompt = SignPrompt(request.batchId, request.signatory, data.size, request.checksum(), certificate, request.expiresAt)
        while (true) {
            val pin =
                when (val approval = approver.approve(prompt)) {
                    Approval.Declined -> return SignDeclined(request.batchId, DeclineReason.DECLINED)
                    Approval.TimedOut -> return SignDeclined(request.batchId, DeclineReason.EXPIRED)
                    is Approval.Approved -> approval.pin
                }
            try {
                val signatures = token.sign(certificate, data, pin)
                return SignResponse(
                    request.batchId,
                    DeviceKeys.pem(certificate),
                    request.items.zip(signatures) { item, value -> SignResponse.Signed.of(item.reportId, value) },
                )
            } catch (failure: TokenFailure) {
                // A mistyped PIN may be typed again; a locked token won't take one.
                if (failure.reason != DeclineReason.PIN_REFUSED || failure.locked) throw failure
                prompt = prompt.copy(retry = "The token refused the PIN. Type it again.")
            } finally {
                pin.fill(Char.MIN_VALUE)
            }
        }
    }

    private fun answer(
        payload: Payload,
        expiresAt: Instant,
    ) {
        val id = UUID.randomUUID()
        unanswered[id] = Answer(payload, expiresAt)
        outbox?.send(payload, id)
    }

    private class Answer(
        val payload: Payload,
        val expiresAt: Instant,
    )

    companion object {
        private val log = LoggerFactory.getLogger(Signer::class.java)

        /** A certificate's SHA-256 fingerprint, in lower-case hex, as sign requests name it. */
        fun fingerprint(certificate: X509Certificate): String =
            HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(certificate.encoded))
    }
}
