package com.labos.consent.internal.domain

import java.time.Instant
import java.util.UUID

/**
 * A version of a lab's notice: a template's text with the lab's details filled in, as patients are
 * shown it (REQ-CONS-002). It never changes once published; a change is a new version.
 */
data class NoticeVersion(
    val id: UUID,
    /** The template the notice comes from, which names the notice. */
    val template: String,
    /** 1 for the lab's first version of the notice, then 2, and so on. */
    val number: Int,
    val templateVersion: Int,
    /** Counsel's approval of the template version. */
    val approval: NoticeApproval,
    val details: NoticeDetails,
    /** The notice in each language, in the order they are offered. */
    val texts: List<NoticeText>,
    /** SHA-256 of the texts as stored, which the audit trail records. */
    val contentHash: String,
    val publishedAt: Instant,
    val publishedBy: UUID,
) {
    val languages: List<String> get() = texts.map { it.language }

    /** The purposes a patient consents to, in the notice's order; every language lists the same ones. */
    val purposes: List<String> get() = texts.first().purposes.map { it.code }
}

/** A published version in the notice's history. */
data class NoticeVersionSummary(
    val number: Int,
    val templateVersion: Int,
    val publishedAt: Instant,
)

/** A lab's notice from one template: every version it published, newest first. */
data class Notice(
    val template: String,
    val versions: List<NoticeVersionSummary>,
) {
    /** The latest version's number, 0 before the first: the notice's ETag. */
    val version: Int get() = versions.firstOrNull()?.number ?: 0
}
