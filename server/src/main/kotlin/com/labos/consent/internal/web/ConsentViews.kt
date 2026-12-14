package com.labos.consent.internal.web

import com.labos.consent.internal.domain.Notice
import com.labos.consent.internal.domain.NoticeApproval
import com.labos.consent.internal.domain.NoticeDetails
import com.labos.consent.internal.domain.NoticeTemplate
import com.labos.consent.internal.domain.NoticeText
import com.labos.consent.internal.domain.NoticeVersion
import com.labos.consent.internal.domain.NoticeVersionSummary
import com.labos.platform.atUtc
import com.labos.consent.internal.web.api.model.Notice as NoticeView
import com.labos.consent.internal.web.api.model.NoticeApproval as NoticeApprovalView
import com.labos.consent.internal.web.api.model.NoticeDetails as NoticeDetailsView
import com.labos.consent.internal.web.api.model.NoticePurpose as NoticePurposeView
import com.labos.consent.internal.web.api.model.NoticeSection as NoticeSectionView
import com.labos.consent.internal.web.api.model.NoticeTemplate as NoticeTemplateView
import com.labos.consent.internal.web.api.model.NoticeText as NoticeTextView
import com.labos.consent.internal.web.api.model.NoticeVersion as NoticeVersionView
import com.labos.consent.internal.web.api.model.NoticeVersionSummary as NoticeVersionSummaryView

// Maps the consent module's domain to its contract (contracts/openapi/consent/consent.yaml).

internal fun NoticeDetailsView.toDetails(): NoticeDetails = NoticeDetails.of(fiduciaryName, fiduciaryAddress, contactEmail, contactPhone)

internal fun NoticeTemplate.toView(): NoticeTemplateView = NoticeTemplateView(id, version, languages, purposes, approval.toView())

internal fun NoticeText.toView(): NoticeTextView =
    NoticeTextView(
        language = language,
        title = title,
        introduction = introduction,
        purposes = purposes.map { NoticePurposeView(it.code, it.title, it.description, it.data) },
        sections = sections.map { NoticeSectionView(it.heading, it.paragraphs) },
    )

internal fun Notice.toView(): NoticeView = NoticeView(template, version, versions.map { it.toView() })

internal fun NoticeVersion.toView(): NoticeVersionView =
    NoticeVersionView(
        template = template,
        number = number,
        templateVersion = templateVersion,
        approval = approval.toView(),
        details = NoticeDetailsView(details.fiduciaryName, details.fiduciaryAddress, details.contactEmail, details.contactPhone),
        texts = texts.map { it.toView() },
        contentHash = contentHash,
        publishedAt = publishedAt.atUtc(),
    )

private fun NoticeVersionSummary.toView(): NoticeVersionSummaryView = NoticeVersionSummaryView(number, templateVersion, publishedAt.atUtc())

private fun NoticeApproval.toView(): NoticeApprovalView = NoticeApprovalView(approvedBy, approvedOn, reference)
