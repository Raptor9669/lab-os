package com.labos.consent.internal.app

import com.labos.consent.internal.ConsentPermissions
import com.labos.consent.internal.db.NoticeRepository
import com.labos.consent.internal.db.NoticeTemplateRepository
import com.labos.consent.internal.domain.Notice
import com.labos.consent.internal.domain.NoticeVersion
import com.labos.platform.Policy
import com.labos.platform.Purpose
import com.labos.platform.ResourceNotFound
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/** Shows the current lab's notices, and every version it published (REQ-CONS-002). */
@Service
internal class FindNotices(
    private val policy: Policy,
    private val templates: NoticeTemplateRepository,
    private val notices: NoticeRepository,
) {
    /** The lab's notice from [template], with no versions before the first is published. */
    @Transactional(readOnly = true)
    fun notice(template: String): Notice {
        policy.require(ConsentPermissions.VIEW_NOTICE, Purpose.STATUTORY)
        val versions = notices.versions(template)
        if (versions.isEmpty() && templates.latestVersion(template) == null) throw ResourceNotFound(NOTICE_ENTITY)
        return Notice(template, versions)
    }

    @Transactional(readOnly = true)
    fun version(
        template: String,
        number: Int,
    ): NoticeVersion {
        policy.require(ConsentPermissions.VIEW_NOTICE, Purpose.STATUTORY)
        return notices.findVersion(template, number) ?: throw ResourceNotFound(VERSION_ENTITY)
    }

    private companion object {
        const val NOTICE_ENTITY = "consent.notice"
        const val VERSION_ENTITY = "consent.notice-version"
    }
}
