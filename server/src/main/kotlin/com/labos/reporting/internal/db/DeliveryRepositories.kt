package com.labos.reporting.internal.db

import com.labos.identity.PatientId
import com.labos.identity.PractitionerId
import com.labos.integration.MessageChannel
import com.labos.integration.MessageId
import com.labos.platform.TenantContext
import com.labos.platform.UserId
import com.labos.platform.atUtc
import com.labos.reporting.ReportId
import com.labos.reporting.ReportVersionId
import com.labos.reporting.internal.db.jooq.Tables.DELIVERY
import com.labos.reporting.internal.db.jooq.Tables.DELIVERY_CODE
import com.labos.reporting.internal.db.jooq.Tables.DELIVERY_SETTINGS
import com.labos.reporting.internal.db.jooq.tables.records.DeliveryCodeRecord
import com.labos.reporting.internal.db.jooq.tables.records.DeliveryRecord
import com.labos.reporting.internal.domain.Delivery
import com.labos.reporting.internal.domain.DeliveryCode
import com.labos.reporting.internal.domain.DeliverySettings
import com.labos.reporting.internal.domain.DeliveryStatus
import org.jooq.DSLContext
import org.springframework.stereotype.Repository
import java.time.Instant
import java.util.UUID

/** The current lab's delivery settings (ADR-050). */
@Repository
internal class DeliverySettingsRepository(
    private val dsl: DSLContext,
) {
    /** The lab's settings, or the defaults when it has never changed them. */
    fun current(): DeliverySettings =
        dsl
            .selectFrom(DELIVERY_SETTINGS)
            .fetchOne()
            ?.let { DeliverySettings(it.automatic, it.linkDays, it.version, it.holdForDues) }
            ?: DeliverySettings.DEFAULT

    /** Keeps [settings] if the lab's are still at [expectedVersion]; whether they were. */
    fun save(
        settings: DeliverySettings,
        expectedVersion: Int,
        at: Instant,
        by: UserId,
    ): Boolean =
        if (expectedVersion == 0) {
            dsl
                .insertInto(DELIVERY_SETTINGS)
                .set(DELIVERY_SETTINGS.TENANT_ID, TenantContext.current().value)
                .set(DELIVERY_SETTINGS.AUTOMATIC, settings.automatic)
                .set(DELIVERY_SETTINGS.LINK_DAYS, settings.linkDays)
                .set(DELIVERY_SETTINGS.HOLD_FOR_DUES, settings.holdForDues)
                .set(DELIVERY_SETTINGS.UPDATED_AT, at.atUtc())
                .set(DELIVERY_SETTINGS.UPDATED_BY, by.value)
                .set(DELIVERY_SETTINGS.VERSION, 1)
                .onConflict(DELIVERY_SETTINGS.TENANT_ID)
                .doNothing()
                .execute() == 1
        } else {
            dsl
                .update(DELIVERY_SETTINGS)
                .set(DELIVERY_SETTINGS.AUTOMATIC, settings.automatic)
                .set(DELIVERY_SETTINGS.LINK_DAYS, settings.linkDays)
                .set(DELIVERY_SETTINGS.HOLD_FOR_DUES, settings.holdForDues)
                .set(DELIVERY_SETTINGS.UPDATED_AT, at.atUtc())
                .set(DELIVERY_SETTINGS.UPDATED_BY, by.value)
                .set(DELIVERY_SETTINGS.VERSION, expectedVersion + 1)
                .where(DELIVERY_SETTINGS.VERSION.eq(expectedVersion))
                .execute() == 1
        }
}

/**
 * The current lab's deliveries of signed reports (REQ-REPT-012). Row-level security limits every
 * query to that lab, for staff and for a patient opening a link alike.
 */
@Repository
internal class DeliveryRepository(
    private val dsl: DSLContext,
) {
    /** Records [delivery]; false when it is a version's automatic delivery and one was made already. */
    fun insert(delivery: Delivery): Boolean =
        dsl
            .insertInto(DELIVERY)
            .set(DELIVERY.ID, delivery.id)
            .set(DELIVERY.TENANT_ID, TenantContext.current().value)
            .set(DELIVERY.REPORT_ID, delivery.reportId.value)
            .set(DELIVERY.VERSION_ID, delivery.versionId.value)
            .set(DELIVERY.PATIENT_ID, delivery.patientId.value)
            .set(DELIVERY.CHANNEL, delivery.channel.code)
            .set(DELIVERY.RECIPIENT, delivery.recipient)
            .set(DELIVERY.RELATIONSHIP, delivery.relationship)
            .set(DELIVERY.PRACTITIONER_ID, delivery.practitionerId?.value)
            .set(DELIVERY.LANGUAGE, delivery.language)
            .set(DELIVERY.TOKEN_HASH, delivery.tokenHash)
            .set(DELIVERY.MESSAGE_ID, delivery.messageId.value)
            .set(DELIVERY.STATUS, delivery.status.code)
            .set(DELIVERY.REQUESTED_BY, delivery.requestedBy?.value)
            .set(DELIVERY.QUEUED_AT, delivery.queuedAt.atUtc())
            .set(DELIVERY.EXPIRES_AT, delivery.expiresAt.atUtc())
            .set(DELIVERY.RETENTION_CLASS, RETENTION_CLASS)
            .onConflictDoNothing()
            .execute() == 1

    fun find(id: UUID): Delivery? = dsl.selectFrom(DELIVERY).where(DELIVERY.ID.eq(id)).fetchOne()?.let(::toDelivery)

    /** The delivery whose link's token hashes to [tokenHash], locked until the transaction ends when [lock]. */
    fun findByToken(
        tokenHash: String,
        lock: Boolean = false,
    ): Delivery? =
        dsl
            .selectFrom(DELIVERY)
            .where(DELIVERY.TOKEN_HASH.eq(tokenHash))
            .let { if (lock) it.forUpdate() else it }
            .fetchOne()
            ?.let(::toDelivery)

    /** [report]'s deliveries, the first first. */
    fun ofReport(report: ReportId): List<Delivery> =
        dsl
            .selectFrom(DELIVERY)
            .where(DELIVERY.REPORT_ID.eq(report.value))
            .orderBy(DELIVERY.QUEUED_AT, DELIVERY.ID)
            .fetch(::toDelivery)

    /** Whether [version] has gone out on its own already. */
    fun hasAutomatic(version: ReportVersionId): Boolean =
        dsl.fetchExists(DELIVERY, DELIVERY.VERSION_ID.eq(version.value).and(DELIVERY.REQUESTED_BY.isNull))

    /** Marks the delivery that [message] carries sent at [at], if it is still queued; whether it was. */
    fun markSent(
        message: MessageId,
        at: Instant,
    ): Boolean =
        dsl
            .update(DELIVERY)
            .set(DELIVERY.STATUS, DeliveryStatus.SENT.code)
            .set(DELIVERY.SENT_AT, at.atUtc())
            .where(DELIVERY.MESSAGE_ID.eq(message.value), DELIVERY.STATUS.eq(DeliveryStatus.QUEUED.code))
            .execute() == 1

    /** Marks the delivery that [message] carries failed at [at], if it is still queued; whether it was. */
    fun markFailed(
        message: MessageId,
        at: Instant,
    ): Boolean =
        dsl
            .update(DELIVERY)
            .set(DELIVERY.STATUS, DeliveryStatus.FAILED.code)
            .set(DELIVERY.FAILED_AT, at.atUtc())
            .where(DELIVERY.MESSAGE_ID.eq(message.value), DELIVERY.STATUS.eq(DeliveryStatus.QUEUED.code))
            .execute() == 1

    /** Records a wrong date of birth or code: the failures since the last success, and the lock, if they reached it. */
    fun recordFailedCheck(
        id: UUID,
        failure: Delivery.CheckFailure,
    ) {
        dsl
            .update(DELIVERY)
            .set(DELIVERY.FAILED_CHECKS, failure.failedChecks)
            .set(DELIVERY.LOCKED_UNTIL, failure.lockedUntil?.atUtc())
            .where(DELIVERY.ID.eq(id))
            .execute()
    }

    /** Opens the link at [at] with [opening], clearing the failures before it. */
    fun open(
        id: UUID,
        opening: Delivery.Opening,
        at: Instant,
    ) {
        dsl
            .update(DELIVERY)
            .set(DELIVERY.FAILED_CHECKS, 0)
            .setNull(DELIVERY.LOCKED_UNTIL)
            .set(DELIVERY.OPENING_HASH, opening.hash)
            .set(DELIVERY.OPENING_EXPIRES_AT, opening.expiresAt.atUtc())
            .set(DELIVERY.OPENED_AT, at.atUtc())
            .where(DELIVERY.ID.eq(id))
            .execute()
    }

    private fun toDelivery(record: DeliveryRecord): Delivery =
        Delivery(
            id = record.id,
            reportId = ReportId(record.reportId),
            versionId = ReportVersionId(record.versionId),
            patientId = PatientId(record.patientId),
            channel = MessageChannel.fromCode(record.channel),
            recipient = record.recipient,
            relationship = record.relationship,
            language = record.language,
            tokenHash = record.tokenHash,
            messageId = MessageId(record.messageId),
            status = DeliveryStatus.fromCode(record.status),
            requestedBy = record.requestedBy?.let(::UserId),
            queuedAt = record.queuedAt.toInstant(),
            sentAt = record.sentAt?.toInstant(),
            failedAt = record.failedAt?.toInstant(),
            expiresAt = record.expiresAt.toInstant(),
            failedChecks = record.failedChecks,
            lockedUntil = record.lockedUntil?.toInstant(),
            opening =
                record.openingHash?.let { hash ->
                    Delivery.Opening(hash, checkNotNull(record.openingExpiresAt) { "An opening has an expiry" }.toInstant())
                },
            openedAt = record.openedAt?.toInstant(),
            practitionerId = record.practitionerId?.let(::PractitionerId),
        )

    private companion object {
        const val RETENTION_CLASS = "reporting.delivery"
    }
}

/** The one-time codes sent to open report links (REQ-REPT-013). */
@Repository
internal class DeliveryCodeRepository(
    private val dsl: DSLContext,
) {
    fun insert(code: DeliveryCode) {
        dsl
            .insertInto(DELIVERY_CODE)
            .set(DELIVERY_CODE.ID, code.id)
            .set(DELIVERY_CODE.TENANT_ID, TenantContext.current().value)
            .set(DELIVERY_CODE.DELIVERY_ID, code.deliveryId)
            .set(DELIVERY_CODE.CODE_HASH, code.codeHash)
            .set(DELIVERY_CODE.MESSAGE_ID, code.messageId.value)
            .set(DELIVERY_CODE.SENT_AT, code.sentAt.atUtc())
            .set(DELIVERY_CODE.EXPIRES_AT, code.expiresAt.atUtc())
            .execute()
    }

    /** [delivery]'s code [id]. */
    fun find(
        delivery: UUID,
        id: UUID,
    ): DeliveryCode? =
        dsl
            .selectFrom(DELIVERY_CODE)
            .where(DELIVERY_CODE.ID.eq(id), DELIVERY_CODE.DELIVERY_ID.eq(delivery))
            .fetchOne()
            ?.let(::toCode)

    /** [delivery]'s code [id], locked until the transaction ends. */
    fun findForUpdate(
        delivery: UUID,
        id: UUID,
    ): DeliveryCode? =
        dsl
            .selectFrom(DELIVERY_CODE)
            .where(DELIVERY_CODE.ID.eq(id), DELIVERY_CODE.DELIVERY_ID.eq(delivery))
            .forUpdate()
            .fetchOne()
            ?.let(::toCode)

    fun countSentSince(
        delivery: UUID,
        since: Instant,
    ): Int = dsl.fetchCount(DELIVERY_CODE, DELIVERY_CODE.DELIVERY_ID.eq(delivery).and(DELIVERY_CODE.SENT_AT.ge(since.atUtc())))

    fun recordFailedAttempt(id: UUID) {
        dsl
            .update(DELIVERY_CODE)
            .set(DELIVERY_CODE.FAILED_ATTEMPTS, DELIVERY_CODE.FAILED_ATTEMPTS.plus(1))
            .where(DELIVERY_CODE.ID.eq(id))
            .execute()
    }

    fun markVerified(
        id: UUID,
        at: Instant,
    ) {
        dsl
            .update(DELIVERY_CODE)
            .set(DELIVERY_CODE.VERIFIED_AT, at.atUtc())
            .where(DELIVERY_CODE.ID.eq(id))
            .execute()
    }

    private fun toCode(record: DeliveryCodeRecord): DeliveryCode =
        DeliveryCode(
            id = record.id,
            deliveryId = record.deliveryId,
            codeHash = record.codeHash,
            messageId = MessageId(record.messageId),
            sentAt = record.sentAt.toInstant(),
            expiresAt = record.expiresAt.toInstant(),
            failedAttempts = record.failedAttempts,
            verifiedAt = record.verifiedAt?.toInstant(),
        )
}
