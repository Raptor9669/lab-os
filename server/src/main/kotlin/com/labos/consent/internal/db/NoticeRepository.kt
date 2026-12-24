package com.labos.consent.internal.db

import com.labos.consent.internal.db.jooq.Tables.NOTICE
import com.labos.consent.internal.db.jooq.Tables.NOTICE_TEMPLATE
import com.labos.consent.internal.db.jooq.Tables.NOTICE_VERSION
import com.labos.consent.internal.domain.NoticeApproval
import com.labos.consent.internal.domain.NoticeDetails
import com.labos.consent.internal.domain.NoticeVersion
import com.labos.consent.internal.domain.NoticeVersionSummary
import com.labos.platform.TenantContext
import com.labos.platform.atUtc
import org.jooq.DSLContext
import org.jooq.Record
import org.springframework.stereotype.Repository
import java.time.Instant
import java.util.UUID

/** The current lab's notices and their versions. Row-level security limits every query to that lab. */
@Repository
internal class NoticeRepository(
    private val dsl: DSLContext,
) {
    /** Whether the lab has published any notice. */
    fun anyPublished(): Boolean = dsl.fetchExists(NOTICE)

    /** The lab's notice from [template]: its ID and how many versions it has. */
    fun find(template: String): NoticeRef? =
        dsl
            .select(NOTICE.ID, NOTICE.VERSION)
            .from(NOTICE)
            .where(NOTICE.TEMPLATE.eq(template))
            .fetchOne { (id, version) -> NoticeRef(id, version) }

    /** Starts the lab's notice from [template] at its first version. False when another request just did. */
    fun insert(
        id: UUID,
        template: String,
        at: Instant,
        by: UUID,
    ): Boolean =
        dsl
            .insertInto(NOTICE)
            .set(NOTICE.ID, id)
            .set(NOTICE.TENANT_ID, TenantContext.current().value)
            .set(NOTICE.TEMPLATE, template)
            .set(NOTICE.VERSION, 1)
            .set(NOTICE.CREATED_AT, at.atUtc())
            .set(NOTICE.CREATED_BY, by)
            .set(NOTICE.UPDATED_AT, at.atUtc())
            .set(NOTICE.UPDATED_BY, by)
            .onConflictDoNothing()
            .execute() == 1

    /** Moves the notice on from [expectedVersion] to the next. False when another request published meanwhile. */
    fun advance(
        id: UUID,
        expectedVersion: Int,
        at: Instant,
        by: UUID,
    ): Boolean =
        dsl
            .update(NOTICE)
            .set(NOTICE.VERSION, expectedVersion + 1)
            .set(NOTICE.UPDATED_AT, at.atUtc())
            .set(NOTICE.UPDATED_BY, by)
            .where(NOTICE.ID.eq(id), NOTICE.VERSION.eq(expectedVersion))
            .execute() == 1

    /** Stores [version] of notice [noticeId], with its texts as [content], the JSON its hash is of. */
    fun insertVersion(
        noticeId: UUID,
        version: NoticeVersion,
        content: String,
    ) {
        dsl
            .insertInto(NOTICE_VERSION)
            .set(NOTICE_VERSION.ID, version.id)
            .set(NOTICE_VERSION.TENANT_ID, TenantContext.current().value)
            .set(NOTICE_VERSION.NOTICE_ID, noticeId)
            .set(NOTICE_VERSION.NUMBER, version.number)
            .set(NOTICE_VERSION.TEMPLATE, version.template)
            .set(NOTICE_VERSION.TEMPLATE_VERSION, version.templateVersion)
            .set(NOTICE_VERSION.FIDUCIARY_NAME, version.details.fiduciaryName)
            .set(NOTICE_VERSION.FIDUCIARY_ADDRESS, version.details.fiduciaryAddress)
            .set(NOTICE_VERSION.CONTACT_EMAIL, version.details.contactEmail)
            .set(NOTICE_VERSION.CONTACT_PHONE, version.details.contactPhone)
            .set(NOTICE_VERSION.LANGUAGES, version.languages.toTypedArray())
            .set(NOTICE_VERSION.CONTENT, content)
            .set(NOTICE_VERSION.CONTENT_HASH, version.contentHash)
            .set(NOTICE_VERSION.RETENTION_CLASS, RETENTION_CLASS)
            .set(NOTICE_VERSION.PUBLISHED_AT, version.publishedAt.atUtc())
            .set(NOTICE_VERSION.PUBLISHED_BY, version.publishedBy)
            .execute()
    }

    /** Every version of the lab's notice from [template], newest first. */
    fun versions(template: String): List<NoticeVersionSummary> =
        dsl
            .select(NOTICE_VERSION.NUMBER, NOTICE_VERSION.TEMPLATE_VERSION, NOTICE_VERSION.PUBLISHED_AT)
            .from(NOTICE_VERSION)
            .where(NOTICE_VERSION.TEMPLATE.eq(template))
            .orderBy(NOTICE_VERSION.NUMBER.desc())
            .fetch { (number, templateVersion, publishedAt) -> NoticeVersionSummary(number, templateVersion, publishedAt.toInstant()) }

    /** The latest version of the lab's notice from [template], if it published one. */
    fun latestVersion(template: String): NoticeVersion? = find(template)?.let { findVersion(template, it.version) }

    fun findVersion(
        template: String,
        number: Int,
    ): NoticeVersion? =
        dsl
            .select(NOTICE_VERSION.asterisk(), NOTICE_TEMPLATE.APPROVED_BY, NOTICE_TEMPLATE.APPROVED_ON, NOTICE_TEMPLATE.APPROVAL_REFERENCE)
            .from(NOTICE_VERSION)
            .join(NOTICE_TEMPLATE)
            .on(NOTICE_TEMPLATE.TEMPLATE.eq(NOTICE_VERSION.TEMPLATE), NOTICE_TEMPLATE.VERSION.eq(NOTICE_VERSION.TEMPLATE_VERSION))
            .where(NOTICE_VERSION.TEMPLATE.eq(template), NOTICE_VERSION.NUMBER.eq(number))
            .fetchOne(::toVersion)

    private fun toVersion(record: Record): NoticeVersion {
        val version = record.into(NOTICE_VERSION)
        return NoticeVersion(
            id = version.id,
            template = version.template,
            number = version.number,
            templateVersion = version.templateVersion,
            approval =
                NoticeApproval(
                    record.get(NOTICE_TEMPLATE.APPROVED_BY),
                    record.get(NOTICE_TEMPLATE.APPROVED_ON),
                    record.get(NOTICE_TEMPLATE.APPROVAL_REFERENCE),
                ),
            details = NoticeDetails.published(version.fiduciaryName, version.fiduciaryAddress, version.contactEmail, version.contactPhone),
            texts = NoticeJson.read(version.content),
            contentHash = version.contentHash,
            publishedAt = version.publishedAt.toInstant(),
            publishedBy = version.publishedBy,
        )
    }

    /** A lab's notice: its ID, and how many versions it has. */
    data class NoticeRef(
        val id: UUID,
        val version: Int,
    )

    private companion object {
        /** Kept as long as the consents given on it; the retention engine sets the date (plan §4.7). */
        const val RETENTION_CLASS = "consent.notice-version"
    }
}
