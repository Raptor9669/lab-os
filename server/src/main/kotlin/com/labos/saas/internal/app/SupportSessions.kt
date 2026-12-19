package com.labos.saas.internal.app

import com.labos.platform.ActorContext
import com.labos.platform.AuditEntry
import com.labos.platform.AuditLog
import com.labos.platform.Idempotency
import com.labos.platform.IdempotentResponse
import com.labos.platform.Ids
import com.labos.platform.Policy
import com.labos.platform.Purpose
import com.labos.platform.ResourceNotFound
import com.labos.platform.SignedInOperator
import com.labos.platform.SupportScope
import com.labos.platform.TenantContext
import com.labos.platform.TenantId
import com.labos.platform.Tenants
import com.labos.platform.execute
import com.labos.platform.nowMicros
import com.labos.saas.events.SupportSessionEnded
import com.labos.saas.events.SupportSessionStarted
import com.labos.saas.internal.SaasPermissions
import com.labos.saas.internal.db.SupportSessionRepository
import com.labos.saas.internal.domain.EndedBy
import com.labos.saas.internal.domain.SupportRequestLapsed
import com.labos.saas.internal.domain.SupportRules
import com.labos.saas.internal.domain.SupportSession
import com.labos.saas.internal.domain.SupportSessionNotActive
import com.labos.saas.internal.domain.SupportSessionSettled
import com.labos.saas.internal.domain.SupportStatus
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Component
import org.springframework.stereotype.Service
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.net.URI
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.Clock
import java.time.Instant
import java.util.Base64
import java.util.UUID

/** An operator's request for a support session, before it is checked. */
internal data class SupportRequest(
    val scope: SupportScope,
    val reason: String,
    val minutes: Int,
)

/** A link into a lab for an active session's operator, good once until [expiresAt]. */
internal data class SupportEntryLink(
    val url: URI,
    val expiresAt: Instant,
)

/** What requesting a session returns, and what a retry with the same key gets again. */
internal data class SupportRequestReceipt(
    val sessionId: UUID,
)

/**
 * Our team's side of support sessions, in the ops console (REQ-SAAS-007, ADR-089): requesting one,
 * withdrawing a request, ending a session, and entering the lab while one is active. Each acts on
 * one lab inside its own tenant context, so row-level security holds as for anyone.
 */
@Service
internal class OperatorSupport(
    private val tenants: Tenants,
    private val sessions: SupportSessionRepository,
    private val endings: SupportEndings,
    private val operators: SignedInOperator,
    private val idempotency: Idempotency,
    private val policy: Policy,
    private val auditLog: AuditLog,
    private val properties: SupportProperties,
    private val clock: Clock,
    transactionManager: PlatformTransactionManager,
) {
    private val transactions = TransactionTemplate(transactionManager)
    private val readOnly = TransactionTemplate(transactionManager).apply { isReadOnly = true }

    /** The lab's latest sessions, the newest request first. */
    fun list(lab: TenantId): List<SupportSession> {
        policy.require(SaasPermissions.VIEW_LABS, Purpose.SUPPORT)
        return inLab(lab) { checkNotNull(readOnly.execute { sessions.latest(LIST_SIZE) }) }
    }

    fun get(
        lab: TenantId,
        id: UUID,
    ): SupportSession {
        policy.require(SaasPermissions.VIEW_LABS, Purpose.SUPPORT)
        return inLab(lab) { readOnly.execute { sessions.find(id) } ?: throw ResourceNotFound(SESSION) }
    }

    /** Asks the lab's admin for a session, as the signed-in operator. */
    fun request(
        lab: TenantId,
        idempotencyKey: UUID,
        request: SupportRequest,
    ): IdempotentResponse<SupportRequestReceipt> {
        policy.require(SaasPermissions.REQUEST_SUPPORT, Purpose.SUPPORT)
        val reason = SupportRules.check(request.reason, request.minutes)
        val operatorId = checkNotNull(ActorContext.current().operatorId) { "An operator requests support sessions" }
        val operatorName = operators.displayName()
        return inLab(lab) {
            idempotency.execute(idempotencyKey, REQUEST_OPERATION, request) {
                val session =
                    SupportSession(
                        id = Ids.new(),
                        operatorId = operatorId,
                        operatorName = operatorName,
                        scope = request.scope,
                        reason = reason,
                        minutes = request.minutes,
                        requestedAt = clock.nowMicros(),
                        status = SupportStatus.REQUESTED,
                    )
                sessions.insert(session)
                audit("saas.support-session.requested", session, mapOf("scope" to session.scope.code, "minutes" to session.minutes))
                IdempotentResponse.created(SupportRequestReceipt(session.id))
            }
        }
    }

    /** Withdraws a request still undecided; one withdrawn already stays as it is. */
    fun withdraw(
        lab: TenantId,
        id: UUID,
    ): SupportSession {
        policy.require(SaasPermissions.REQUEST_SUPPORT, Purpose.SUPPORT)
        return inLab(lab) {
            change(id) { session, now ->
                when (session.status) {
                    SupportStatus.WITHDRAWN -> {
                        session
                    }

                    SupportStatus.REQUESTED -> {
                        session.withdrawn(now, checkNotNull(ActorContext.current().operatorId)).also {
                            sessions.update(it)
                            audit("saas.support-session.withdrawn", it, emptyMap())
                        }
                    }

                    else -> {
                        throw SupportSessionSettled()
                    }
                }
            }
        }
    }

    /** Ends an active session before its time; one ended already stays as it is. */
    fun end(
        lab: TenantId,
        id: UUID,
    ): SupportSession {
        policy.require(SaasPermissions.REQUEST_SUPPORT, Purpose.SUPPORT)
        return inLab(lab) { change(id) { session, now -> endings.end(session, now, EndedBy.OPERATOR, ActorContext.current().operatorId) } }
    }

    /**
     * A link that lets the operator who requested active session [id] into the lab, once, within
     * 60 seconds (ADR-089). Only the code's hash is kept.
     */
    fun entryLink(
        lab: TenantId,
        id: UUID,
    ): SupportEntryLink {
        policy.require(SaasPermissions.REQUEST_SUPPORT, Purpose.SUPPORT)
        val operatorId = checkNotNull(ActorContext.current().operatorId) { "An operator enters a lab" }
        return inLab(lab) {
            checkNotNull(
                transactions.execute {
                    val session = sessions.lockAndFind(id)?.takeIf { it.operatorId == operatorId } ?: throw ResourceNotFound(SESSION)
                    val now = clock.nowMicros()
                    if (!session.activeAt(now)) throw SupportSessionNotActive()
                    val code = EntryCodes.issue()
                    val expiresAt = now.plus(SupportRules.ENTRY_VALID_FOR)
                    sessions.issueEntry(id, EntryCodes.hash(code), expiresAt)
                    SupportEntryLink(properties.entryLink(lab, id, code), expiresAt)
                },
            )
        }
    }

    private fun <T> inLab(
        lab: TenantId,
        work: () -> T,
    ): T {
        tenants.find(lab) ?: throw ResourceNotFound(LAB)
        return TenantContext.runAs(lab, work)
    }

    private fun change(
        id: UUID,
        action: (SupportSession, Instant) -> SupportSession,
    ): SupportSession =
        checkNotNull(
            transactions.execute {
                val session = sessions.lockAndFind(id) ?: throw ResourceNotFound(SESSION)
                action(session, clock.nowMicros())
            },
        )

    private fun audit(
        action: String,
        session: SupportSession,
        detail: Map<String, Any>,
    ) {
        auditLog.record(AuditEntry(action, ENTITY, session.id, Purpose.SUPPORT, detail = detail))
    }

    private companion object {
        const val LIST_SIZE = 50
        const val REQUEST_OPERATION = "saas.support-session.request"
        const val LAB = "saas.lab"
        const val SESSION = "saas.support-session"
        const val ENTITY = "saas.support-session"
    }
}

/**
 * The lab admin's side of support sessions, in the staff web (REQ-SAAS-008, ADR-089): seeing the
 * requests and sessions, approving or refusing a request, and ending a session.
 */
@Service
internal class LabSupport(
    private val sessions: SupportSessionRepository,
    private val endings: SupportEndings,
    private val endScheduler: SupportEndScheduler,
    private val policy: Policy,
    private val auditLog: AuditLog,
    private val events: ApplicationEventPublisher,
    private val clock: Clock,
    transactionManager: PlatformTransactionManager,
) {
    private val transactions = TransactionTemplate(transactionManager)
    private val readOnly = TransactionTemplate(transactionManager).apply { isReadOnly = true }

    /** The lab's latest requests and sessions, the newest request first. */
    fun list(): List<SupportSession> {
        policy.require(SaasPermissions.APPROVE_SUPPORT, Purpose.SUPPORT)
        return checkNotNull(readOnly.execute { sessions.latest(LIST_SIZE) })
    }

    /** Approves a request, starting the session now for its minutes; one approved already stays as it is. */
    fun approve(id: UUID): SupportSession =
        decide(id) { session, now, by ->
            when {
                session.status == SupportStatus.APPROVED -> {
                    session
                }

                session.status != SupportStatus.REQUESTED -> {
                    throw SupportSessionSettled()
                }

                session.lapsedAt(now) -> {
                    throw SupportRequestLapsed()
                }

                else -> {
                    session.approved(now, by).also { approved ->
                        sessions.update(approved)
                        endScheduler.schedule(approved)
                        audit("saas.support-session.approved", approved)
                        events.publishEvent(
                            SupportSessionStarted(
                                Ids.new(),
                                TenantContext.current(),
                                now,
                                approved.id,
                                approved.operatorId,
                                approved.scope.code,
                                checkNotNull(approved.endsAt),
                            ),
                        )
                    }
                }
            }
        }

    /** Refuses a request; one refused already stays as it is. */
    fun refuse(id: UUID): SupportSession =
        decide(id) { session, now, by ->
            when {
                session.status == SupportStatus.REFUSED -> {
                    session
                }

                session.status != SupportStatus.REQUESTED -> {
                    throw SupportSessionSettled()
                }

                session.lapsedAt(now) -> {
                    throw SupportRequestLapsed()
                }

                else -> {
                    session.refused(now, by).also { refused ->
                        sessions.update(refused)
                        audit("saas.support-session.refused", refused)
                    }
                }
            }
        }

    /** Ends an active session before its time; one ended already stays as it is. */
    fun end(id: UUID): SupportSession = decide(id) { session, now, by -> endings.end(session, now, EndedBy.USER, by.value) }

    private fun decide(
        id: UUID,
        action: (SupportSession, Instant, com.labos.platform.UserId) -> SupportSession,
    ): SupportSession {
        policy.require(SaasPermissions.APPROVE_SUPPORT, Purpose.SUPPORT)
        val by = checkNotNull(ActorContext.current().userId) { "The lab admin decides support sessions" }
        return checkNotNull(
            transactions.execute {
                val session = sessions.lockAndFind(id) ?: throw ResourceNotFound(SESSION)
                action(session, clock.nowMicros(), by)
            },
        )
    }

    private fun audit(
        action: String,
        session: SupportSession,
    ) {
        auditLog.record(AuditEntry(action, ENTITY, session.id, Purpose.SUPPORT, detail = mapOf("operatorId" to session.operatorId)))
    }

    private companion object {
        const val LIST_SIZE = 50
        const val SESSION = "saas.support-session"
        const val ENTITY = "saas.support-session"
    }
}

/** Ends sessions, by someone's choice or at their end time, publishing [SupportSessionEnded] once for each. */
@Component
internal class SupportEndings(
    private val sessions: SupportSessionRepository,
    private val auditLog: AuditLog,
    private val events: ApplicationEventPublisher,
) {
    /**
     * Ends [session] at [now], by [type]: one still active ends; one already past its time or ended
     * stays as it is; one never approved can't be ended.
     */
    fun end(
        session: SupportSession,
        now: Instant,
        type: EndedBy,
        by: UUID?,
    ): SupportSession =
        when {
            session.status == SupportStatus.ENDED -> session
            session.status != SupportStatus.APPROVED -> throw SupportSessionNotActive()
            !session.activeAt(now) -> expire(session)
            else -> record(session.ended(now, type, by), "saas.support-session.ended")
        }

    /** Ends [session] at its end time, as the system, if it is still recorded as approved. */
    fun expire(session: SupportSession): SupportSession =
        if (session.status != SupportStatus.APPROVED) {
            session
        } else {
            record(session.ended(checkNotNull(session.endsAt), EndedBy.SYSTEM, null), "saas.support-session.expired")
        }

    private fun record(
        ended: SupportSession,
        action: String,
    ): SupportSession {
        sessions.update(ended)
        auditLog.record(
            AuditEntry(action, "saas.support-session", ended.id, Purpose.SUPPORT, detail = mapOf("operatorId" to ended.operatorId)),
        )
        events.publishEvent(
            SupportSessionEnded(
                Ids.new(),
                TenantContext.current(),
                checkNotNull(ended.endedAt),
                ended.id,
                ended.operatorId,
                checkNotNull(ended.endedByType).code,
            ),
        )
        return ended
    }
}

/** Single-use entry codes: 256 random bits as base64url, kept only as their SHA-256. */
internal object EntryCodes {
    private const val BYTES = 32
    private val random = SecureRandom()
    private val encoder = Base64.getUrlEncoder().withoutPadding()

    fun issue(): String = encoder.encodeToString(ByteArray(BYTES).also(random::nextBytes))

    fun hash(code: String): ByteArray = MessageDigest.getInstance("SHA-256").digest(code.toByteArray())

    fun matches(
        code: String,
        hash: ByteArray,
    ): Boolean = MessageDigest.isEqual(hash(code), hash)
}
