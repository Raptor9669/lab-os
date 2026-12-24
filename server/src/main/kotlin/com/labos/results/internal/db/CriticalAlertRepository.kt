package com.labos.results.internal.db

import com.labos.platform.SiteId
import com.labos.platform.TenantContext
import com.labos.platform.UserId
import com.labos.platform.atUtc
import com.labos.results.TestResultId
import com.labos.results.internal.db.jooq.Tables.CRITICAL_ALERT
import com.labos.results.internal.db.jooq.Tables.CRITICAL_CALL
import com.labos.results.internal.db.jooq.Tables.CRITICAL_POLICY
import com.labos.results.internal.db.jooq.Tables.TEST_RESULT
import com.labos.results.internal.db.jooq.tables.records.CriticalAlertRecord
import com.labos.results.internal.db.jooq.tables.records.CriticalCallRecord
import com.labos.results.internal.domain.AlertClosure
import com.labos.results.internal.domain.CallRelation
import com.labos.results.internal.domain.CriticalAlert
import com.labos.results.internal.domain.CriticalAlertId
import com.labos.results.internal.domain.CriticalCall
import com.labos.results.internal.domain.CriticalPolicy
import com.labos.results.internal.domain.Escalation
import com.labos.results.internal.domain.EscalationContact
import com.labos.results.internal.domain.EscalationStep
import org.jooq.Condition
import org.jooq.DSLContext
import org.springframework.stereotype.Repository
import java.time.Instant
import java.util.UUID

/** The current lab's critical alerts, the calls about them, and its call time (ADR-068). */
@Repository
internal class CriticalAlertRepository(
    private val dsl: DSLContext,
) {
    fun insert(alert: CriticalAlert) {
        dsl
            .insertInto(CRITICAL_ALERT)
            .set(CRITICAL_ALERT.ID, alert.id.value)
            .set(CRITICAL_ALERT.TENANT_ID, TenantContext.current().value)
            .set(CRITICAL_ALERT.TEST_RESULT_ID, alert.testResultId.value)
            .set(CRITICAL_ALERT.RESULT_ID, alert.resultId)
            .set(CRITICAL_ALERT.REVISION, alert.revision)
            .set(CRITICAL_ALERT.OPENED_AT, alert.openedAt.atUtc())
            .set(CRITICAL_ALERT.DUE_AT, alert.dueAt.atUtc())
            .set(CRITICAL_ALERT.CORRECTS, alert.corrects?.value)
            .execute()
    }

    /** The alert [test] opened last, if it ever had one. */
    fun latest(test: TestResultId): CriticalAlert? =
        dsl
            .selectFrom(CRITICAL_ALERT)
            .where(CRITICAL_ALERT.TEST_RESULT_ID.eq(test.value))
            .orderBy(CRITICAL_ALERT.OPENED_AT.desc(), CRITICAL_ALERT.ID)
            .limit(1)
            .fetchOne()
            ?.let { toAlert(it, emptyList()) }

    /** [test]'s open alert, if it has one, held until the transaction ends. */
    fun lockOpen(test: TestResultId): CriticalAlert? =
        dsl
            .selectFrom(CRITICAL_ALERT)
            .where(CRITICAL_ALERT.TEST_RESULT_ID.eq(test.value), CRITICAL_ALERT.CLOSED_AT.isNull)
            .forUpdate()
            .fetchOne()
            ?.let { toAlert(it, emptyList()) }

    /** Alert [id] with its calls, held until the transaction ends. */
    fun lockAndFind(id: CriticalAlertId): CriticalAlert? =
        dsl
            .selectFrom(CRITICAL_ALERT)
            .where(CRITICAL_ALERT.ID.eq(id.value))
            .forUpdate()
            .fetchOne()
            ?.let { toAlert(it, callsOf(listOf(id))[id].orEmpty()) }

    /** The alert that [message] sent to one of the lab's contacts, held until the transaction ends; null for any other message. */
    fun lockByEscalation(message: UUID): CriticalAlert? =
        dsl
            .selectFrom(CRITICAL_ALERT)
            .where(CRITICAL_ALERT.ESCALATION_MESSAGE_ID.eq(message).or(CRITICAL_ALERT.SECOND_ESCALATION_MESSAGE_ID.eq(message)))
            .forUpdate()
            .fetchOne()
            ?.let { toAlert(it, emptyList()) }

    fun find(id: CriticalAlertId): CriticalAlert? = list(CRITICAL_ALERT.ID.eq(id.value), limit = 1).singleOrNull()

    /** The open alerts of tests at [sites], soonest due first. */
    fun open(sites: Collection<SiteId>): List<CriticalAlert> =
        list(CRITICAL_ALERT.CLOSED_AT.isNull.and(atSites(sites)), limit = null, latestFirst = false)

    /** The alerts of tests at [sites] closed since [since], latest first, at most [limit]. */
    fun closedSince(
        sites: Collection<SiteId>,
        since: Instant,
        limit: Int,
    ): List<CriticalAlert> = list(CRITICAL_ALERT.CLOSED_AT.ge(since.atUtc()).and(atSites(sites)), limit, latestFirst = true)

    fun close(
        id: CriticalAlertId,
        at: Instant,
        closure: AlertClosure,
    ) {
        dsl
            .update(CRITICAL_ALERT)
            .set(CRITICAL_ALERT.CLOSED_AT, at.atUtc())
            .set(CRITICAL_ALERT.CLOSED_AS, closure.code)
            .where(CRITICAL_ALERT.ID.eq(id.value), CRITICAL_ALERT.CLOSED_AT.isNull)
            .execute()
    }

    fun insertCall(
        alert: CriticalAlertId,
        call: CriticalCall,
    ) {
        dsl
            .insertInto(CRITICAL_CALL)
            .set(CRITICAL_CALL.ID, call.id)
            .set(CRITICAL_CALL.TENANT_ID, TenantContext.current().value)
            .set(CRITICAL_CALL.ALERT_ID, alert.value)
            .set(CRITICAL_CALL.CALLED_AT, call.calledAt.atUtc())
            .set(CRITICAL_CALL.CALLED_BY, call.calledBy.value)
            .set(CRITICAL_CALL.PERSON, call.person)
            .set(CRITICAL_CALL.RELATION, call.relation.code)
            .set(CRITICAL_CALL.PHONE, call.phone)
            .set(CRITICAL_CALL.REACHED, call.reached)
            .set(CRITICAL_CALL.READ_BACK, call.readBack)
            .set(CRITICAL_CALL.NOTE, call.note)
            .execute()
    }

    /** The lab's call time, 30 minutes until the lab admin sets another, and its escalation contacts. */
    fun policy(): CriticalPolicy =
        dsl
            .selectFrom(CRITICAL_POLICY)
            .fetchOne()
            ?.let { record ->
                CriticalPolicy(
                    record.callWithinMinutes,
                    record.escalationName?.let { EscalationContact(it, checkNotNull(record.escalationMobile)) },
                    record.secondEscalationName?.let { EscalationContact(it, checkNotNull(record.secondEscalationMobile)) },
                )
            } ?: CriticalPolicy.DEFAULT

    /** Records that the contact [step] names was sent alert [id] as [messageId]; false if they were already. */
    fun escalated(
        id: CriticalAlertId,
        step: EscalationStep,
        messageId: UUID,
        at: Instant,
    ): Boolean {
        val (sentAt, message) =
            when (step) {
                EscalationStep.FIRST -> CRITICAL_ALERT.ESCALATED_AT to CRITICAL_ALERT.ESCALATION_MESSAGE_ID
                EscalationStep.SECOND -> CRITICAL_ALERT.SECOND_ESCALATED_AT to CRITICAL_ALERT.SECOND_ESCALATION_MESSAGE_ID
            }
        return dsl
            .update(CRITICAL_ALERT)
            .set(sentAt, at.atUtc())
            .set(message, messageId)
            .where(CRITICAL_ALERT.ID.eq(id.value), sentAt.isNull)
            .execute() == 1
    }

    /** Records that [messageId], sent about alert [id], failed for good: whose it was, or null if that is recorded already. */
    fun escalationFailed(
        id: CriticalAlertId,
        messageId: UUID,
        at: Instant,
    ): EscalationStep? =
        EscalationStep.entries.firstOrNull { step ->
            val (failedAt, message) =
                when (step) {
                    EscalationStep.FIRST -> CRITICAL_ALERT.ESCALATION_FAILED_AT to CRITICAL_ALERT.ESCALATION_MESSAGE_ID
                    EscalationStep.SECOND -> CRITICAL_ALERT.SECOND_ESCALATION_FAILED_AT to CRITICAL_ALERT.SECOND_ESCALATION_MESSAGE_ID
                }
            dsl
                .update(CRITICAL_ALERT)
                .set(failedAt, at.atUtc())
                .where(CRITICAL_ALERT.ID.eq(id.value), message.eq(messageId), failedAt.isNull)
                .execute() == 1
        }

    fun savePolicy(
        policy: CriticalPolicy,
        at: Instant,
        by: UserId,
    ) {
        dsl
            .insertInto(CRITICAL_POLICY)
            .set(CRITICAL_POLICY.TENANT_ID, TenantContext.current().value)
            .set(CRITICAL_POLICY.CALL_WITHIN_MINUTES, policy.callWithinMinutes)
            .set(CRITICAL_POLICY.ESCALATION_NAME, policy.escalation?.name)
            .set(CRITICAL_POLICY.ESCALATION_MOBILE, policy.escalation?.mobile)
            .set(CRITICAL_POLICY.SECOND_ESCALATION_NAME, policy.secondEscalation?.name)
            .set(CRITICAL_POLICY.SECOND_ESCALATION_MOBILE, policy.secondEscalation?.mobile)
            .set(CRITICAL_POLICY.UPDATED_AT, at.atUtc())
            .set(CRITICAL_POLICY.UPDATED_BY, by.value)
            .onConflict(CRITICAL_POLICY.TENANT_ID)
            .doUpdate()
            .set(CRITICAL_POLICY.CALL_WITHIN_MINUTES, policy.callWithinMinutes)
            .set(CRITICAL_POLICY.ESCALATION_NAME, policy.escalation?.name)
            .set(CRITICAL_POLICY.ESCALATION_MOBILE, policy.escalation?.mobile)
            .set(CRITICAL_POLICY.SECOND_ESCALATION_NAME, policy.secondEscalation?.name)
            .set(CRITICAL_POLICY.SECOND_ESCALATION_MOBILE, policy.secondEscalation?.mobile)
            .set(CRITICAL_POLICY.UPDATED_AT, at.atUtc())
            .set(CRITICAL_POLICY.UPDATED_BY, by.value)
            .execute()
    }

    private fun atSites(sites: Collection<SiteId>): Condition =
        CRITICAL_ALERT.TEST_RESULT_ID.`in`(
            dsl.select(TEST_RESULT.ID).from(TEST_RESULT).where(TEST_RESULT.SITE_ID.`in`(sites.map { it.value })),
        )

    private fun list(
        condition: Condition,
        limit: Int?,
        latestFirst: Boolean = false,
    ): List<CriticalAlert> {
        val query =
            dsl
                .selectFrom(CRITICAL_ALERT)
                .where(condition)
                .orderBy(if (latestFirst) CRITICAL_ALERT.CLOSED_AT.desc() else CRITICAL_ALERT.DUE_AT.asc(), CRITICAL_ALERT.ID)
        val records = if (limit == null) query.fetch() else query.limit(limit).fetch()
        val calls = callsOf(records.map { CriticalAlertId(it.id) })
        return records.map { toAlert(it, calls[CriticalAlertId(it.id)].orEmpty()) }
    }

    private fun callsOf(alerts: Collection<CriticalAlertId>): Map<CriticalAlertId, List<CriticalCall>> {
        if (alerts.isEmpty()) return emptyMap()
        return dsl
            .selectFrom(CRITICAL_CALL)
            .where(CRITICAL_CALL.ALERT_ID.`in`(alerts.map { it.value }))
            .orderBy(CRITICAL_CALL.CALLED_AT, CRITICAL_CALL.ID)
            .fetch()
            .groupBy({ CriticalAlertId(it.alertId) }, ::toCall)
    }

    private fun toAlert(
        record: CriticalAlertRecord,
        calls: List<CriticalCall>,
    ): CriticalAlert =
        CriticalAlert(
            id = CriticalAlertId(record.id),
            testResultId = TestResultId(record.testResultId),
            resultId = record.resultId,
            revision = record.revision,
            openedAt = record.openedAt.toInstant(),
            dueAt = record.dueAt.toInstant(),
            closedAt = record.closedAt?.toInstant(),
            closedAs = record.closedAs?.let(AlertClosure::fromCode),
            calls = calls,
            escalations =
                listOfNotNull(
                    record.escalatedAt?.let {
                        Escalation(EscalationStep.FIRST, it.toInstant(), record.escalationFailedAt?.toInstant())
                    },
                    record.secondEscalatedAt?.let {
                        Escalation(EscalationStep.SECOND, it.toInstant(), record.secondEscalationFailedAt?.toInstant())
                    },
                ),
            corrects = record.corrects?.let(::CriticalAlertId),
        )

    private fun toCall(record: CriticalCallRecord): CriticalCall =
        CriticalCall(
            id = record.id,
            calledAt = record.calledAt.toInstant(),
            calledBy = UserId(record.calledBy),
            person = record.person,
            relation = checkNotNull(CallRelation.fromCode(record.relation)) { "A call's relation is one we know" },
            phone = record.phone,
            reached = record.reached,
            readBack = record.readBack,
            note = record.note,
        )
}
