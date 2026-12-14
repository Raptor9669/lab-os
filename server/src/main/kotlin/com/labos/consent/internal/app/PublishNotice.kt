package com.labos.consent.internal.app

import com.labos.consent.internal.ConsentPermissions
import com.labos.consent.internal.db.NoticeJson
import com.labos.consent.internal.db.NoticeRepository
import com.labos.consent.internal.db.NoticeTemplateRepository
import com.labos.consent.internal.domain.NoticeDetails
import com.labos.consent.internal.domain.NoticeTemplate
import com.labos.consent.internal.domain.NoticeTemplateSuperseded
import com.labos.consent.internal.domain.NoticeText
import com.labos.consent.internal.domain.NoticeVersion
import com.labos.platform.ActorContext
import com.labos.platform.AuditEntry
import com.labos.platform.AuditLog
import com.labos.platform.Ids
import com.labos.platform.Policy
import com.labos.platform.Purpose
import com.labos.platform.ResourceNotFound
import com.labos.platform.StaleVersion
import com.labos.platform.nowMicros
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.Instant
import java.util.UUID

/**
 * Publishes the current lab's notices (REQ-CONS-002). The lab admin fills a template's
 * placeholders with the lab's details, previews the notice in every language, and publishes it as
 * the notice's next version. Only the latest version of a template can be published, and each
 * publication needs the notice version it was based on.
 *
 * Every plan has the privacy kit, so nothing here checks an entitlement (ConsentConfiguration).
 */
@Service
internal class PublishNotice(
    private val policy: Policy,
    private val templates: NoticeTemplateRepository,
    private val notices: NoticeRepository,
    private val auditLog: AuditLog,
    private val clock: Clock,
) {
    /** The latest version of each template, which a lab publishes from. */
    @Transactional(readOnly = true)
    fun templates(): List<NoticeTemplate> {
        policy.require(ConsentPermissions.PUBLISH_NOTICE, Purpose.STATUTORY)
        return templates.latest()
    }

    /** The notice a publication would show, in every language, without publishing it. */
    @Transactional(readOnly = true)
    fun preview(
        template: String,
        templateVersion: Int,
        details: NoticeDetails,
    ): List<NoticeText> {
        policy.require(ConsentPermissions.PUBLISH_NOTICE, Purpose.STATUTORY)
        return publishable(template, templateVersion).render(details)
    }

    /**
     * Publishes the lab's notice from [template] as its next version, when its latest is still
     * [expectedVersion] (0 for the first).
     */
    @Transactional
    fun publish(
        template: String,
        templateVersion: Int,
        expectedVersion: Int,
        details: NoticeDetails,
    ): NoticeVersion {
        policy.require(ConsentPermissions.PUBLISH_NOTICE, Purpose.STATUTORY)
        val source = publishable(template, templateVersion)
        val by = checkNotNull(ActorContext.current().userId?.value) { "Only a person publishes a notice" }
        val now = clock.nowMicros()
        val noticeId = claimNextVersion(template, expectedVersion, now, by)

        val texts = source.render(details)
        val content = NoticeJson.write(texts)
        val published =
            NoticeVersion(
                id = Ids.new(),
                template = template,
                number = expectedVersion + 1,
                templateVersion = templateVersion,
                approval = source.approval,
                details = details,
                texts = texts,
                contentHash = NoticeJson.sha256(content),
                publishedAt = now,
                publishedBy = by,
            )
        notices.insertVersion(noticeId, published, content)
        auditLog.record(
            AuditEntry(
                "consent.notice.published",
                ENTITY,
                published.id,
                Purpose.STATUTORY,
                detail =
                    mapOf(
                        "template" to template,
                        "number" to published.number,
                        "templateVersion" to templateVersion,
                        "contentHash" to published.contentHash,
                    ),
            ),
        )
        return published
    }

    private fun publishable(
        template: String,
        version: Int,
    ): NoticeTemplate {
        val found = templates.find(template, version) ?: throw ResourceNotFound(TEMPLATE_ENTITY)
        if (templates.latestVersion(template) != version) throw NoticeTemplateSuperseded()
        return found
    }

    /** The notice's ID, once its version has moved on from [expectedVersion]; refused if someone published meanwhile. */
    private fun claimNextVersion(
        template: String,
        expectedVersion: Int,
        at: Instant,
        by: UUID,
    ): UUID {
        val notice = notices.find(template)
        if (notice == null) {
            if (expectedVersion != 0) throw StaleVersion()
            return Ids.new().also { if (!notices.insert(it, template, at, by)) throw StaleVersion() }
        }
        if (notice.version != expectedVersion || !notices.advance(notice.id, expectedVersion, at, by)) throw StaleVersion()
        return notice.id
    }

    private companion object {
        const val ENTITY = "consent.notice-version"
        const val TEMPLATE_ENTITY = "consent.notice-template"
    }
}
