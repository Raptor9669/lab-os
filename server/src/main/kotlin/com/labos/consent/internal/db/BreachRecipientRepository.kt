package com.labos.consent.internal.db

import com.labos.consent.internal.db.jooq.Tables.BREACH_INCIDENT
import com.labos.consent.internal.db.jooq.Tables.BREACH_RECIPIENT
import com.labos.consent.internal.domain.PatientBreachNotice
import com.labos.consent.internal.domain.RecipientCounts
import com.labos.consent.internal.domain.RecipientStatus
import com.labos.identity.PatientId
import com.labos.integration.MessageId
import com.labos.platform.Ids
import com.labos.platform.TenantContext
import com.labos.platform.atUtc
import org.jooq.DSLContext
import org.jooq.impl.DSL
import org.springframework.stereotype.Repository
import java.time.Instant
import java.util.UUID

/** One patient on an incident's list who waits to be told. */
internal data class WaitingRecipient(
    val id: UUID,
    val patientId: PatientId,
)

/** A patient whose message was sent or failed, and the incident it was about. */
internal data class SettledRecipient(
    val breachId: UUID,
    val patientId: PatientId,
)

/**
 * The patients on each of the current lab's breach incidents, and the queue of those waiting to be
 * told (REQ-CONS-009, ADR-034). Row-level security limits every query to that lab.
 */
@Repository
internal class BreachRecipientRepository(
    private val dsl: DSLContext,
) {
    /**
     * Adds [patients] to incident [breachId] at [at], as [status], leaving out any added already.
     * Returns how many were added.
     */
    fun addRecipients(
        breachId: UUID,
        patients: Collection<PatientId>,
        status: RecipientStatus,
        at: Instant,
    ): Int {
        if (patients.isEmpty()) return 0
        val tenant = TenantContext.current().value
        return patients.chunked(INSERT_BATCH).sumOf { chunk ->
            chunk
                .fold(
                    dsl.insertInto(
                        BREACH_RECIPIENT,
                        BREACH_RECIPIENT.ID,
                        BREACH_RECIPIENT.TENANT_ID,
                        BREACH_RECIPIENT.BREACH_ID,
                        BREACH_RECIPIENT.PATIENT_ID,
                        BREACH_RECIPIENT.ADDED_AT,
                        BREACH_RECIPIENT.STATUS,
                        BREACH_RECIPIENT.RETENTION_CLASS,
                    ),
                ) { insert, patient ->
                    insert.values(Ids.new(), tenant, breachId, patient.value, at.atUtc(), status.code, RETENTION_CLASS)
                }.onConflict(BREACH_RECIPIENT.BREACH_ID, BREACH_RECIPIENT.PATIENT_ID)
                .doNothing()
                .execute()
        }
    }

    /** How incident [breachId]'s patients stand. */
    fun recipientCounts(breachId: UUID): RecipientCounts {
        val byStatus =
            dsl
                .select(BREACH_RECIPIENT.STATUS, DSL.count())
                .from(BREACH_RECIPIENT)
                .where(BREACH_RECIPIENT.BREACH_ID.eq(breachId))
                .groupBy(BREACH_RECIPIENT.STATUS)
                .fetchMap(BREACH_RECIPIENT.STATUS, DSL.count())

        fun count(status: RecipientStatus): Int = byStatus[status.code] ?: 0
        return RecipientCounts(
            told = count(RecipientStatus.TOLD) + count(RecipientStatus.TOLD_OTHERWISE),
            toldOtherwise = count(RecipientStatus.TOLD_OTHERWISE),
            waiting = count(RecipientStatus.WAITING) + count(RecipientStatus.QUEUED),
            unreachable = count(RecipientStatus.UNREACHABLE),
            held = count(RecipientStatus.HELD),
        )
    }

    /** When incident [breachId]'s first and last patients were told; nulls before any was. */
    fun toldBetween(breachId: UUID): Pair<Instant?, Instant?> {
        val record =
            dsl
                .select(DSL.min(BREACH_RECIPIENT.SENT_AT), DSL.max(BREACH_RECIPIENT.SENT_AT))
                .from(BREACH_RECIPIENT)
                .where(
                    BREACH_RECIPIENT.BREACH_ID.eq(breachId),
                    BREACH_RECIPIENT.STATUS.`in`(RecipientStatus.TOLD.code, RecipientStatus.TOLD_OTHERWISE.code),
                ).fetchOne()
        return record?.value1()?.toInstant() to record?.value2()?.toInstant()
    }

    /**
     * Up to [limit] of incident [breachId]'s patients who wait to be told, locked until the
     * transaction ends; rows another sender holds are skipped, so two never tell the same patient.
     */
    fun claimWaiting(
        breachId: UUID,
        limit: Int,
    ): List<WaitingRecipient> =
        dsl
            .select(BREACH_RECIPIENT.ID, BREACH_RECIPIENT.PATIENT_ID)
            .from(BREACH_RECIPIENT)
            .where(BREACH_RECIPIENT.BREACH_ID.eq(breachId), BREACH_RECIPIENT.STATUS.eq(RecipientStatus.WAITING.code))
            .orderBy(BREACH_RECIPIENT.ADDED_AT, BREACH_RECIPIENT.ID)
            .limit(limit)
            .forUpdate()
            .skipLocked()
            .fetch { WaitingRecipient(it.value1(), PatientId(it.value2())) }

    /** The recipient's [message] is queued with the provider. */
    fun markQueued(
        recipientId: UUID,
        message: MessageId,
    ) {
        dsl
            .update(BREACH_RECIPIENT)
            .set(BREACH_RECIPIENT.STATUS, RecipientStatus.QUEUED.code)
            .set(BREACH_RECIPIENT.MESSAGE_ID, message.value)
            .where(BREACH_RECIPIENT.ID.eq(recipientId))
            .execute()
    }

    /** The provider took [message] at [at]: its patient is told. The incident and patient, if a breach message was waiting on it. */
    fun markTold(
        message: MessageId,
        at: Instant,
    ): SettledRecipient? =
        dsl
            .update(BREACH_RECIPIENT)
            .set(BREACH_RECIPIENT.STATUS, RecipientStatus.TOLD.code)
            .set(BREACH_RECIPIENT.SENT_AT, at.atUtc())
            .where(queued(message))
            .returning(BREACH_RECIPIENT.BREACH_ID, BREACH_RECIPIENT.PATIENT_ID)
            .fetchOne { SettledRecipient(it.breachId, PatientId(it.patientId)) }

    /** [message] failed for good: its patient is unreachable. The incident and patient, if a breach message was waiting on it. */
    fun markFailed(message: MessageId): SettledRecipient? =
        dsl
            .update(BREACH_RECIPIENT)
            .set(BREACH_RECIPIENT.STATUS, RecipientStatus.UNREACHABLE.code)
            .where(queued(message))
            .returning(BREACH_RECIPIENT.BREACH_ID, BREACH_RECIPIENT.PATIENT_ID)
            .fetchOne { SettledRecipient(it.breachId, PatientId(it.patientId)) }

    fun markUnreachable(recipientId: UUID) {
        dsl
            .update(BREACH_RECIPIENT)
            .set(BREACH_RECIPIENT.STATUS, RecipientStatus.UNREACHABLE.code)
            .where(BREACH_RECIPIENT.ID.eq(recipientId))
            .execute()
    }

    /** Incident [breachId]'s unreachable patients were told another way at [at]; how many they were. */
    fun markToldOtherwise(
        breachId: UUID,
        at: Instant,
    ): Int =
        dsl
            .update(BREACH_RECIPIENT)
            .set(BREACH_RECIPIENT.STATUS, RecipientStatus.TOLD_OTHERWISE.code)
            .set(BREACH_RECIPIENT.SENT_AT, at.atUtc())
            .where(BREACH_RECIPIENT.BREACH_ID.eq(breachId), BREACH_RECIPIENT.STATUS.eq(RecipientStatus.UNREACHABLE.code))
            .execute()

    private fun queued(message: MessageId) =
        BREACH_RECIPIENT.MESSAGE_ID.eq(message.value).and(BREACH_RECIPIENT.STATUS.eq(RecipientStatus.QUEUED.code))

    /** The notices of real incidents [patient] is on, newest first: what their privacy page shows. Drills are never shown. */
    fun noticesFor(patient: PatientId): List<PatientBreachNotice> =
        dsl
            .select(BREACH_INCIDENT.ID, BREACH_RECIPIENT.ADDED_AT, BREACH_INCIDENT.PATIENT_NOTICE)
            .from(BREACH_RECIPIENT)
            .join(BREACH_INCIDENT)
            .on(BREACH_INCIDENT.TENANT_ID.eq(BREACH_RECIPIENT.TENANT_ID), BREACH_INCIDENT.ID.eq(BREACH_RECIPIENT.BREACH_ID))
            .where(
                BREACH_RECIPIENT.PATIENT_ID.eq(patient.value),
                BREACH_INCIDENT.DRILL.isFalse,
                BREACH_INCIDENT.PATIENT_NOTICE.isNotNull,
            ).orderBy(BREACH_RECIPIENT.ADDED_AT.desc(), BREACH_INCIDENT.ID)
            .fetch { PatientBreachNotice(it.value1(), it.value2().toInstant(), BreachJson.readAll(it.value3())) }

    private companion object {
        const val RETENTION_CLASS = "consent.breach-recipient"
        const val INSERT_BATCH = 1000
    }
}
