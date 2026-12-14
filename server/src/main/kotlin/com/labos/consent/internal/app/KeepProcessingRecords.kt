package com.labos.consent.internal.app

import com.labos.consent.internal.ConsentPermissions
import com.labos.consent.internal.db.NoticeRepository
import com.labos.consent.internal.db.ProcessingReviewRepository
import com.labos.consent.internal.domain.Fiduciary
import com.labos.consent.internal.domain.NoticeNotPublished
import com.labos.consent.internal.domain.NoticeSource
import com.labos.consent.internal.domain.PatientNotice
import com.labos.consent.internal.domain.ProcessingDescription
import com.labos.consent.internal.domain.ProcessingPurpose
import com.labos.consent.internal.domain.ProcessingRecord
import com.labos.consent.internal.domain.ProcessingReview
import com.labos.consent.internal.domain.ProcessingReviewSummary
import com.labos.consent.internal.domain.RetentionLine
import com.labos.consent.internal.domain.RightPeriod
import com.labos.consent.internal.domain.RightsRequestType
import com.labos.consent.internal.files.ProcessingDescriptionFile
import com.labos.platform.ActorContext
import com.labos.platform.AuditEntry
import com.labos.platform.AuditLog
import com.labos.platform.Policy
import com.labos.platform.Purpose
import com.labos.platform.ResourceNotFound
import com.labos.platform.RetentionEntry
import com.labos.platform.RetentionSchedule
import com.labos.platform.TenantContext
import com.labos.platform.nowMicros
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.core.io.ResourceLoader
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

/**
 * The lab's records of processing (REQ-CONS-010, ADR-034), generated from its published notice,
 * the retention schedule, the rights-request periods and the processing description; and the
 * reviews the lab admin records, each keeping the record as it was.
 */
@Service
internal class KeepProcessingRecords(
    private val policy: Policy,
    private val notices: NoticeRepository,
    private val reviews: ProcessingReviewRepository,
    private val description: ProcessingDescription,
    private val retention: RetentionSchedule,
    private val periods: RightsRequestProperties,
    private val auditLog: AuditLog,
    private val clock: Clock,
) {
    @Transactional(readOnly = true)
    fun current(): ProcessingRecord {
        policy.require(ConsentPermissions.MANAGE_PROCESSING, Purpose.STATUTORY)
        return generate()
    }

    /** Keeps the record as it stands now, as the next review, with the reviewer's [note], if any. */
    @Transactional
    fun recordReview(note: String?): ProcessingReview {
        policy.require(ConsentPermissions.MANAGE_PROCESSING, Purpose.STATUTORY)
        reviews.lockNumbers()
        val review =
            ProcessingReview(
                number = reviews.latestNumber() + 1,
                recordedAt = clock.nowMicros(),
                recordedBy = requireNotNull(ActorContext.current().userId) { "Only staff review the records" }.value,
                note = note?.trim()?.takeIf { it.isNotEmpty() },
                record = generate(),
            )
        reviews.insert(review)
        auditLog.record(
            AuditEntry(
                action = "consent.processing.reviewed",
                entityType = ENTITY,
                entityId = TenantContext.current().value,
                purpose = Purpose.STATUTORY,
                detail = mapOf("number" to review.number, "notice" to "${review.record.notice.template} v${review.record.notice.version}"),
            ),
        )
        return review
    }

    @Transactional(readOnly = true)
    fun listReviews(): List<ProcessingReviewSummary> {
        policy.require(ConsentPermissions.MANAGE_PROCESSING, Purpose.STATUTORY)
        return reviews.all()
    }

    @Transactional(readOnly = true)
    fun review(number: Int): ProcessingReview {
        policy.require(ConsentPermissions.MANAGE_PROCESSING, Purpose.STATUTORY)
        return reviews.find(number) ?: throw ResourceNotFound(ENTITY)
    }

    private fun generate(): ProcessingRecord {
        val notice = notices.latestVersion(PatientNotice.TEMPLATE) ?: throw NoticeNotPublished()
        val text = notice.texts.firstOrNull { it.language == RetentionEntry.DEFAULT_LANGUAGE } ?: notice.texts.first()
        val details = notice.details
        return ProcessingRecord(
            generatedAt = clock.nowMicros(),
            confirmed = description.confirmed,
            fiduciary = Fiduciary(details.fiduciaryName, details.fiduciaryAddress, details.contactEmail, details.contactPhone),
            notice = NoticeSource(notice.template, notice.number, notice.publishedAt),
            purposes = text.purposes.map { ProcessingPurpose(it.code, it.title, it.description, it.data, description.purposeBasis) },
            principals = description.principals,
            processors = description.processors,
            safeguards = description.safeguards,
            storage = description.storage,
            retention =
                retention.entries.map {
                    RetentionLine(
                        it.key,
                        it.recordIn(RetentionEntry.DEFAULT_LANGUAGE),
                        it.periodIn(RetentionEntry.DEFAULT_LANGUAGE),
                        it.basisIn(RetentionEntry.DEFAULT_LANGUAGE),
                        it.confirmed,
                    )
                },
            rights = RightsRequestType.entries.map { RightPeriod(it.code, periods.periodFor(it).toDays().toInt()) },
        )
    }

    companion object {
        const val ENTITY = "consent.processing-review"
    }
}

/** Reads the processing description at start-up; the server doesn't start if it is invalid. */
@Configuration(proxyBeanMethods = false)
internal class ProcessingDescriptionConfiguration {
    @Bean
    fun processingDescription(
        properties: ConsentProperties,
        resourceLoader: ResourceLoader,
    ): ProcessingDescription = ProcessingDescriptionFile.read(resourceLoader.getResource(properties.processingDescription))
}
