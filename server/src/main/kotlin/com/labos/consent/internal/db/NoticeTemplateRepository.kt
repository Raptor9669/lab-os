package com.labos.consent.internal.db

import com.labos.consent.internal.db.jooq.Tables.NOTICE_TEMPLATE
import com.labos.consent.internal.db.jooq.tables.records.NoticeTemplateRecord
import com.labos.consent.internal.domain.NoticeApproval
import com.labos.consent.internal.domain.NoticeTemplate
import org.jooq.DSLContext
import org.jooq.JSONB
import org.jooq.impl.DSL
import org.springframework.stereotype.Repository
import java.time.OffsetDateTime

/** The notice templates imported into this cell's database (a global table, guide §6.3). */
@Repository
internal class NoticeTemplateRepository(
    private val dsl: DSLContext,
) {
    fun all(): List<NoticeTemplate> =
        dsl
            .selectFrom(NOTICE_TEMPLATE)
            .orderBy(NOTICE_TEMPLATE.TEMPLATE, NOTICE_TEMPLATE.VERSION)
            .fetch(::toTemplate)

    fun find(
        id: String,
        version: Int,
    ): NoticeTemplate? =
        dsl
            .selectFrom(NOTICE_TEMPLATE)
            .where(NOTICE_TEMPLATE.TEMPLATE.eq(id), NOTICE_TEMPLATE.VERSION.eq(version))
            .fetchOne(::toTemplate)

    /** The latest version of each template, by template. */
    fun latest(): List<NoticeTemplate> =
        dsl
            .select(NOTICE_TEMPLATE.asterisk())
            .distinctOn(NOTICE_TEMPLATE.TEMPLATE)
            .from(NOTICE_TEMPLATE)
            .orderBy(NOTICE_TEMPLATE.TEMPLATE, NOTICE_TEMPLATE.VERSION.desc())
            .fetchInto(NOTICE_TEMPLATE)
            .map(::toTemplate)

    /** The template's latest version, or null when there is no such template. */
    fun latestVersion(id: String): Int? =
        dsl
            .select(DSL.max(NOTICE_TEMPLATE.VERSION))
            .from(NOTICE_TEMPLATE)
            .where(NOTICE_TEMPLATE.TEMPLATE.eq(id))
            .fetchOne()
            ?.value1()

    /** Imports [template], unless another server instance just did. True when this call did. */
    fun insertIfAbsent(
        template: NoticeTemplate,
        at: OffsetDateTime,
    ): Boolean =
        dsl
            .insertInto(NOTICE_TEMPLATE)
            .set(NOTICE_TEMPLATE.TEMPLATE, template.id)
            .set(NOTICE_TEMPLATE.VERSION, template.version)
            .set(NOTICE_TEMPLATE.APPROVED_BY, template.approval.approvedBy)
            .set(NOTICE_TEMPLATE.APPROVED_ON, template.approval.approvedOn)
            .set(NOTICE_TEMPLATE.APPROVAL_REFERENCE, template.approval.reference)
            .set(NOTICE_TEMPLATE.PURPOSES, template.purposes.toTypedArray())
            .set(NOTICE_TEMPLATE.TEXTS, JSONB.valueOf(NoticeJson.write(template.texts)))
            .set(NOTICE_TEMPLATE.IMPORTED_AT, at)
            .onConflictDoNothing()
            .execute() == 1

    private fun toTemplate(record: NoticeTemplateRecord): NoticeTemplate =
        NoticeTemplate(
            id = record.template,
            version = record.version,
            approval = NoticeApproval(record.approvedBy, record.approvedOn, record.approvalReference),
            purposes = record.purposes.filterNotNull(),
            texts = NoticeJson.read(record.texts.data()),
        )
}
