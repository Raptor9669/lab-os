package com.labos.consent.internal.db

import com.labos.consent.internal.db.jooq.Tables.CAPTURE
import com.labos.consent.internal.db.jooq.Tables.CONSENT_RECORD
import com.labos.consent.internal.db.jooq.Tables.MOBILE_CHECK
import com.labos.consent.internal.db.jooq.Tables.NOTICE_TEMPLATE
import com.labos.consent.internal.db.jooq.Tables.NOTICE_VERSION
import com.labos.consent.internal.domain.Capture
import com.labos.consent.internal.domain.CaptureChannel
import com.labos.consent.internal.domain.CaptureSummary
import com.labos.consent.internal.domain.ConsentEnd
import com.labos.consent.internal.domain.Guardian
import com.labos.consent.internal.domain.NoticeVersionRef
import com.labos.consent.internal.domain.OpenConsent
import com.labos.consent.internal.domain.PurposeChoice
import com.labos.identity.PatientId
import com.labos.platform.Ids
import com.labos.platform.TenantContext
import com.labos.platform.atUtc
import org.jooq.Condition
import org.jooq.DSLContext
import org.jooq.impl.DSL
import org.springframework.stereotype.Repository
import java.time.Instant
import java.util.UUID

/** The current lab's captures and consent records. Row-level security limits every query to that lab. */
@Repository
internal class CaptureRepository(
    private val dsl: DSLContext,
) {
    /** Stores [capture]; false when another capture cites its code already. */
    fun insert(capture: Capture): Boolean =
        dsl
            .insertInto(CAPTURE)
            .set(CAPTURE.ID, capture.id)
            .set(CAPTURE.TENANT_ID, TenantContext.current().value)
            .set(CAPTURE.PATIENT_ID, capture.patientId.value)
            .set(CAPTURE.NOTICE_VERSION_ID, capture.notice.id)
            .set(CAPTURE.LANGUAGE, capture.language)
            .set(CAPTURE.CHANNEL, capture.channel.code)
            .set(CAPTURE.MOBILE_CHECK_ID, capture.mobileCheckId)
            .set(CAPTURE.CAPTURED_AT, capture.capturedAt.atUtc())
            .set(CAPTURE.CAPTURED_BY, capture.capturedBy)
            .set(CAPTURE.INVITATION_ID, capture.invitationId)
            .set(CAPTURE.GUARDIAN_NAME, capture.guardian?.name)
            .set(CAPTURE.RETENTION_CLASS, CAPTURE_RETENTION_CLASS)
            .onConflict(CAPTURE.MOBILE_CHECK_ID)
            .doNothing()
            .execute() == 1

    /** Holds [patient]'s captures to one at a time until the transaction ends. */
    fun lockPatient(patient: PatientId) {
        dsl.select(DSL.field("pg_advisory_xact_lock(hashtextextended({0}, 0))", Any::class.java, "consent.capture:$patient")).fetch()
    }

    /** [patient]'s open consent record for [purpose], if any, locked until the transaction ends. */
    fun openRecordForUpdate(
        patient: PatientId,
        purpose: String,
    ): UUID? =
        dsl
            .select(CONSENT_RECORD.ID)
            .from(CONSENT_RECORD)
            .where(CONSENT_RECORD.PATIENT_ID.eq(patient.value), CONSENT_RECORD.PURPOSE.eq(purpose), CONSENT_RECORD.ENDED_AT.isNull)
            .forUpdate()
            .fetchOne(CONSENT_RECORD.ID)

    fun insertRecord(
        patient: PatientId,
        purpose: String,
        capture: UUID,
        givenAt: Instant,
    ) {
        dsl
            .insertInto(CONSENT_RECORD)
            .set(CONSENT_RECORD.ID, Ids.new())
            .set(CONSENT_RECORD.TENANT_ID, TenantContext.current().value)
            .set(CONSENT_RECORD.PATIENT_ID, patient.value)
            .set(CONSENT_RECORD.PURPOSE, purpose)
            .set(CONSENT_RECORD.CAPTURE_ID, capture)
            .set(CONSENT_RECORD.GIVEN_AT, givenAt.atUtc())
            .set(CONSENT_RECORD.RETENTION_CLASS, RECORD_RETENTION_CLASS)
            .execute()
    }

    /** Ends open record [id] at [at], for [reason], because of [capture]. */
    fun endRecord(
        id: UUID,
        at: Instant,
        reason: ConsentEnd,
        capture: UUID,
    ) {
        dsl
            .update(CONSENT_RECORD)
            .set(CONSENT_RECORD.ENDED_AT, at.atUtc())
            .set(CONSENT_RECORD.ENDED_REASON, reason.code)
            .set(CONSENT_RECORD.ENDED_BY_CAPTURE_ID, capture)
            .where(CONSENT_RECORD.ID.eq(id), CONSENT_RECORD.ENDED_AT.isNull)
            .execute()
    }

    /** Ends consent record [id] as withdrawn by [withdrawal], at [at] (ADR-032). */
    fun withdrawRecord(
        id: UUID,
        at: Instant,
        withdrawal: UUID,
    ) {
        dsl
            .update(CONSENT_RECORD)
            .set(CONSENT_RECORD.ENDED_AT, at.atUtc())
            .set(CONSENT_RECORD.ENDED_REASON, ConsentEnd.WITHDRAWN.code)
            .set(CONSENT_RECORD.ENDED_BY_WITHDRAWAL_ID, withdrawal)
            .where(CONSENT_RECORD.ID.eq(id), CONSENT_RECORD.ENDED_AT.isNull)
            .execute()
    }

    /** When [patient] gave the consent for [purpose] they hold now; null when they hold none. */
    fun openGivenAt(
        patient: PatientId,
        purpose: String,
    ): Instant? =
        dsl
            .select(CONSENT_RECORD.GIVEN_AT)
            .from(CONSENT_RECORD)
            .where(CONSENT_RECORD.PATIENT_ID.eq(patient.value), CONSENT_RECORD.PURPOSE.eq(purpose), CONSENT_RECORD.ENDED_AT.isNull)
            .fetchOne(CONSENT_RECORD.GIVEN_AT)
            ?.toInstant()

    /** Whether any of [patients] withdrew a consent for [purpose] after [since]. */
    fun withdrewAfter(
        patients: Collection<PatientId>,
        purpose: String,
        since: Instant,
    ): Boolean =
        dsl.fetchExists(
            CONSENT_RECORD,
            CONSENT_RECORD.PATIENT_ID.`in`(patients.map { it.value }),
            CONSENT_RECORD.PURPOSE.eq(purpose),
            CONSENT_RECORD.ENDED_REASON.eq(ConsentEnd.WITHDRAWN.code),
            CONSENT_RECORD.ENDED_AT.gt(since.atUtc()),
        )

    /** [patient]'s open consents, each with the notice version it was given under. */
    fun openConsents(patient: PatientId): List<OpenConsent> =
        dsl
            .select(CONSENT_RECORD.PURPOSE, CONSENT_RECORD.GIVEN_AT, NOTICE_VERSION.NUMBER)
            .from(CONSENT_RECORD)
            .join(CAPTURE)
            .on(CAPTURE.TENANT_ID.eq(CONSENT_RECORD.TENANT_ID), CAPTURE.ID.eq(CONSENT_RECORD.CAPTURE_ID))
            .join(NOTICE_VERSION)
            .on(NOTICE_VERSION.TENANT_ID.eq(CAPTURE.TENANT_ID), NOTICE_VERSION.ID.eq(CAPTURE.NOTICE_VERSION_ID))
            .where(CONSENT_RECORD.PATIENT_ID.eq(patient.value), CONSENT_RECORD.ENDED_AT.isNull)
            .fetch { (purpose, givenAt, number) -> OpenConsent(purpose, givenAt.toInstant(), number) }

    /** [patient]'s captures, each with the purposes its notice version offered. */
    fun summaries(patient: PatientId): List<CaptureSummary> =
        dsl
            .select(CAPTURE.CAPTURED_AT, NOTICE_VERSION.NUMBER, NOTICE_TEMPLATE.PURPOSES)
            .from(CAPTURE)
            .join(NOTICE_VERSION)
            .on(NOTICE_VERSION.TENANT_ID.eq(CAPTURE.TENANT_ID), NOTICE_VERSION.ID.eq(CAPTURE.NOTICE_VERSION_ID))
            .join(NOTICE_TEMPLATE)
            .on(NOTICE_TEMPLATE.TEMPLATE.eq(NOTICE_VERSION.TEMPLATE), NOTICE_TEMPLATE.VERSION.eq(NOTICE_VERSION.TEMPLATE_VERSION))
            .where(CAPTURE.PATIENT_ID.eq(patient.value))
            .fetch { (at, number, purposes) -> CaptureSummary(at.toInstant(), number, purposes.filterNotNull().toSet()) }

    /** [patient]'s latest capture, with the choice they made on each purpose. */
    fun latest(patient: PatientId): Capture? = find(CAPTURE.PATIENT_ID.eq(patient.value))

    /** The language each of [patients] was last shown the notice in, by patient; one who never consented is left out. */
    fun latestLanguages(patients: Collection<PatientId>): Map<PatientId, String> =
        if (patients.isEmpty()) {
            emptyMap()
        } else {
            dsl
                .selectDistinct(CAPTURE.PATIENT_ID, CAPTURE.LANGUAGE)
                .on(CAPTURE.PATIENT_ID)
                .from(CAPTURE)
                .where(CAPTURE.PATIENT_ID.`in`(patients.map { it.value }))
                .orderBy(CAPTURE.PATIENT_ID, CAPTURE.CAPTURED_AT.desc(), CAPTURE.ID.desc())
                .fetchMap({ PatientId(it.value1()) }, { it.value2() })
        }

    fun find(id: UUID): Capture? = find(CAPTURE.ID.eq(id))

    /** The capture that answered [invitation], if the patient has recorded their choices through it. */
    fun answering(invitation: UUID): Capture? = find(CAPTURE.INVITATION_ID.eq(invitation))

    private fun find(condition: Condition): Capture? {
        val record =
            dsl
                .select(CAPTURE.asterisk(), NOTICE_VERSION.NUMBER, NOTICE_TEMPLATE.PURPOSES, MOBILE_CHECK.MOBILE, MOBILE_CHECK.RELATIONSHIP)
                .from(CAPTURE)
                .join(NOTICE_VERSION)
                .on(NOTICE_VERSION.TENANT_ID.eq(CAPTURE.TENANT_ID), NOTICE_VERSION.ID.eq(CAPTURE.NOTICE_VERSION_ID))
                .join(NOTICE_TEMPLATE)
                .on(NOTICE_TEMPLATE.TEMPLATE.eq(NOTICE_VERSION.TEMPLATE), NOTICE_TEMPLATE.VERSION.eq(NOTICE_VERSION.TEMPLATE_VERSION))
                .join(MOBILE_CHECK)
                .on(MOBILE_CHECK.TENANT_ID.eq(CAPTURE.TENANT_ID), MOBILE_CHECK.ID.eq(CAPTURE.MOBILE_CHECK_ID))
                .where(condition)
                .orderBy(CAPTURE.CAPTURED_AT.desc(), CAPTURE.ID.desc())
                .limit(1)
                .fetchOne() ?: return null
        val id = record.get(CAPTURE.ID)
        val given =
            dsl
                .select(CONSENT_RECORD.PURPOSE)
                .from(CONSENT_RECORD)
                .where(CONSENT_RECORD.CAPTURE_ID.eq(id))
                .fetchSet(CONSENT_RECORD.PURPOSE)
        return Capture(
            id = id,
            patientId = PatientId(record.get(CAPTURE.PATIENT_ID)),
            notice = NoticeVersionRef(record.get(CAPTURE.NOTICE_VERSION_ID), record.get(NOTICE_VERSION.NUMBER)),
            language = record.get(CAPTURE.LANGUAGE),
            channel = CaptureChannel.fromCode(record.get(CAPTURE.CHANNEL)),
            mobileCheckId = record.get(CAPTURE.MOBILE_CHECK_ID),
            mobileLastFour = record.get(MOBILE_CHECK.MOBILE).takeLast(LAST_DIGITS),
            capturedAt = record.get(CAPTURE.CAPTURED_AT).toInstant(),
            capturedBy = record.get(CAPTURE.CAPTURED_BY),
            choices = record.get(NOTICE_TEMPLATE.PURPOSES).filterNotNull().map { PurposeChoice(it, it in given) },
            invitationId = record.get(CAPTURE.INVITATION_ID),
            guardian = record.get(CAPTURE.GUARDIAN_NAME)?.let { Guardian(it, record.get(MOBILE_CHECK.RELATIONSHIP)) },
        )
    }

    private companion object {
        const val CAPTURE_RETENTION_CLASS = "consent.capture"
        const val RECORD_RETENTION_CLASS = "consent.consent-record"
        const val LAST_DIGITS = 4
    }
}
