package com.labos.consent.internal.domain

import java.time.Instant
import java.util.UUID

/**
 * What the deployment says of its processing, in consent/processing.yaml (ADR-034): whose data,
 * which processors, the safeguards and where the data is kept. Unconfirmed until counsel and the
 * lab confirm it.
 */
data class ProcessingDescription(
    val confirmed: Boolean,
    /** The basis for the purposes of a lab's notice, each of which the patient consents to. */
    val purposeBasis: String,
    val principals: List<String>,
    val processors: List<Processor>,
    val safeguards: List<String>,
    val storage: String,
)

data class Processor(
    val name: String,
    val service: String,
    val location: String,
)

/**
 * The lab's records of processing as generated at [generatedAt] (REQ-CONS-010): who it is, each
 * purpose of its notice, whose data, the processors, the safeguards, where the data is kept, how
 * long each kind of record is kept, and the period for answering each rights request.
 */
data class ProcessingRecord(
    val generatedAt: Instant,
    val confirmed: Boolean,
    val fiduciary: Fiduciary,
    val notice: NoticeSource,
    val purposes: List<ProcessingPurpose>,
    val principals: List<String>,
    val processors: List<Processor>,
    val safeguards: List<String>,
    val storage: String,
    val retention: List<RetentionLine>,
    val rights: List<RightPeriod>,
)

data class Fiduciary(
    val name: String,
    val address: String,
    val contactEmail: String,
    val contactPhone: String,
)

/** The notice version the purposes come from. */
data class NoticeSource(
    val template: String,
    val version: Int,
    val publishedAt: Instant,
)

data class ProcessingPurpose(
    val code: String,
    val title: String,
    val description: List<String>,
    val data: List<String>,
    val basis: String,
)

data class RetentionLine(
    val key: String,
    val record: String,
    val period: String,
    val basis: String,
    val confirmed: Boolean,
)

data class RightPeriod(
    val type: String,
    val days: Int,
)

/** A review of the records of processing, numbered in order, with the record exactly as it was kept. */
data class ProcessingReview(
    val number: Int,
    val recordedAt: Instant,
    val recordedBy: UUID,
    val note: String?,
    val record: ProcessingRecord,
)

/** A review without its record, for the list of reviews. */
data class ProcessingReviewSummary(
    val number: Int,
    val recordedAt: Instant,
    val note: String?,
)
