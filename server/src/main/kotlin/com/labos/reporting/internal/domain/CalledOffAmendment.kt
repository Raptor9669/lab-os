package com.labos.reporting.internal.domain

/**
 * Whether this signed version still says what the lab's results do, so that the amendment replacing
 * it may be called off (ADR-141): each of its tests prints the same on [now], the report as it would
 * print now, and, unless it was an [interim], [now] has no other test and none still to come.
 */
fun ReportModel.standsAgainst(
    now: ReportModel,
    interim: Boolean,
): Boolean {
    val current = now.tests.associateBy { it.key() }
    val same = tests.all { signed -> current[signed.key()]?.results() == signed.results() }
    return same && now.withdrawn == withdrawn && now.comment == comment &&
        (interim || (now.tests.size == tests.size && now.pending.isEmpty()))
}

/** What tells one test of a report from another. */
private fun ReportModel.Test.key(): Pair<String, String> = sampleId to name

/** What a test says: its values with their units, ranges and flags, without what is only shown beside them. */
private fun ReportModel.Test.results(): List<ReportModel.Line> = lines.map { it.copy(earlier = emptyList()) }
