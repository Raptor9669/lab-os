package com.labos.results.internal.app

import com.labos.catalog.TestId
import com.labos.catalog.TestVersionDetails
import com.labos.catalog.TestVersionId
import com.labos.catalog.Tests
import com.labos.platform.ActorContext
import com.labos.platform.AuditEntry
import com.labos.platform.AuditLog
import com.labos.platform.Entitlements
import com.labos.platform.FieldError
import com.labos.platform.Ids
import com.labos.platform.Policy
import com.labos.platform.Purpose
import com.labos.platform.ResourceNotFound
import com.labos.platform.SiteId
import com.labos.platform.Sites
import com.labos.platform.TenantContext
import com.labos.platform.nowMicros
import com.labos.results.TestResultId
import com.labos.results.events.ResultRangesCorrected
import com.labos.results.internal.ResultsFeatures
import com.labos.results.internal.ResultsPermissions
import com.labos.results.internal.db.CollectedAfter
import com.labos.results.internal.db.RangeCorrectionRepository
import com.labos.results.internal.db.TestResultRepository
import com.labos.results.internal.domain.InvalidRangeCorrection
import com.labos.results.internal.domain.NoRangesInForce
import com.labos.results.internal.domain.RangeChange
import com.labos.results.internal.domain.RangeCorrection
import com.labos.results.internal.domain.RangeCorrections
import com.labos.results.internal.domain.RangesChangedAgain
import com.labos.results.internal.domain.TestResult
import com.labos.results.internal.domain.TestResultStatus
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.Duration

/** A test result a corrected range changes, and what it changes. */
internal data class AffectedResult(
    val record: TestResultRecord,
    val changes: List<RangeChange>,
)

/** The results the ranges of [version], the test's active one, change; [more] when there are others beyond those listed. */
internal data class AffectedResults(
    val version: TestVersionDetails,
    val items: List<AffectedResult>,
    val more: Boolean,
)

/** What approving a correction did: how many tests were read again, and how many validated ones wait to be sent back. */
internal data class CorrectedRanges(
    val correction: RangeCorrection,
    val reread: Int,
    val toSendBack: Int,
)

/**
 * A reference range approved wrongly is corrected in a new version of the test (ADR-037), which reads
 * the visits registered from then on. For those before it, a signatory sees which results the
 * corrected ranges change (REQ-RSLT-034), and approves reading them again (REQ-RSLT-035, ADR-145):
 * an open test at once, a validated one when it is sent back to the bench. Nothing is changed unasked.
 */
@Service
internal class CorrectRanges(
    private val entitlements: Entitlements,
    private val policy: Policy,
    private val sites: Sites,
    private val tests: Tests,
    private val readingVersions: ReadingVersions,
    private val results: TestResultRepository,
    private val corrections: RangeCorrectionRepository,
    private val findResults: FindResults,
    private val reread: RereadResults,
    private val auditLog: AuditLog,
    private val events: ApplicationEventPublisher,
    private val clock: Clock,
) {
    /** The results of [test] collected in the last [days] that its active version's ranges change, the latest collected first. */
    @Transactional(readOnly = true)
    fun affected(
        test: TestId,
        days: Int,
    ): AffectedResults {
        allowed()
        val version = inForce(test)
        val theirs = sites.all().map { it.id }.filter { policy.allows(ResultsPermissions.CORRECT_RANGES, it) }
        val found = if (theirs.isEmpty()) emptyList() else search(version, theirs, days)
        val listed = found.take(MAX_LISTED)
        val records = findResults.records(listed.map { it.first }).associateBy { it.test.id }
        return AffectedResults(
            version = version,
            items = listed.map { (result, changes) -> AffectedResult(records.getValue(result.id), changes) },
            more = found.size > MAX_LISTED,
        )
    }

    /** Has the results [ids] of [test] read against the ranges of [versionId], which must still be its active version, for [reason]. */
    @Transactional
    fun approve(
        test: TestId,
        versionId: TestVersionId,
        ids: List<TestResultId>,
        reason: String,
    ): CorrectedRanges {
        allowed()
        val kept = RangeCorrections.reason(reason)
        if (ids.isEmpty() || ids.size > RangeCorrections.MAX_TESTS || ids.toSet().size != ids.size) {
            throw InvalidRangeCorrection(listOf(FieldError("testResultIds", "Size")))
        }
        val version = inForce(test)
        if (version.id != versionId) throw RangesChangedAgain()
        val chosen = chosen(ids, version)
        val by = checkNotNull(ActorContext.current().userId) { "A signatory corrects ranges" }
        val correction = RangeCorrection(Ids.new(), test, versionId, kept, clock.nowMicros(), by)
        corrections.insert(correction)
        val (validated, open) = chosen.partition { it.status == TestResultStatus.VALIDATED }
        chosen.forEach { result ->
            corrections.apply(correction, result.id, validated = result.status == TestResultStatus.VALIDATED)
            auditLog.record(
                AuditEntry(
                    "results.test-result.ranges-corrected",
                    TestResultIntake.ENTITY,
                    result.id.value,
                    Purpose.CARE,
                    // The reason stays with the correction: the trail holds IDs.
                    mapOf("correction" to correction.id, "version" to versionId.value),
                ),
            )
        }
        open.forEach { reread.rangesCorrected(it.copy(rangesVersionId = versionId)) }
        validated.map { it.visitId }.distinct().forEach { visit ->
            events.publishEvent(ResultRangesCorrected(Ids.new(), TenantContext.current(), correction.approvedAt, visit))
        }
        return CorrectedRanges(correction, reread = open.size, toSendBack = validated.size)
    }

    /** The results [ids], held until the transaction ends, each of which [version]'s ranges must hold for. */
    private fun chosen(
        ids: List<TestResultId>,
        version: TestVersionDetails,
    ): List<TestResult> {
        val locked = results.lockAndFindAll(ids)
        val found =
            ids.map { id ->
                locked[id]?.takeIf { it.testId == version.testId && policy.allows(ResultsPermissions.CORRECT_RANGES, it.siteId) }
                    ?: throw ResourceNotFound("test-result")
            }
        val inUse = readingVersions.of(found)
        val errors =
            found.withIndex().mapNotNull { (index, result) ->
                val holds = !result.status.dropped && RangeCorrections.holdFor(inUse.getValue(result.id), version)
                if (holds) null else FieldError("testResultIds[$index]", "NotCorrectable")
            }
        if (errors.isNotEmpty()) throw InvalidRangeCorrection(errors)
        // One read by these ranges already needs nothing.
        return found.filter { (it.rangesVersionId ?: it.testVersionId) != version.id }
    }

    /** One more than is listed, if there are, of the results [version]'s ranges change at [theirs]. */
    private fun search(
        version: TestVersionDetails,
        theirs: List<SiteId>,
        days: Int,
    ): List<Pair<TestResult, List<RangeChange>>> {
        val since = clock.instant() - Duration.ofDays(days.toLong())
        val found = mutableListOf<Pair<TestResult, List<RangeChange>>>()
        var after: CollectedAfter? = null
        do {
            val page = corrections.readByOthers(version.testId, version.id, theirs, since, after, PAGE)
            val read = results.findAll(page.map { it.id })
            val inUse = readingVersions.of(read.values)
            page.mapNotNull { read[it.id] }.forEach { result ->
                val measured = inUse.getValue(result.id)
                if (!RangeCorrections.holdFor(measured, version)) return@forEach
                RangeCorrections.changes(result, measured, version).takeIf { it.isNotEmpty() }?.let { found += result to it }
            }
            after = page.lastOrNull()
        } while (page.size == PAGE && found.size <= MAX_LISTED)
        return found
    }

    private fun inForce(test: TestId): TestVersionDetails {
        val active = tests.approved(listOf(test))[test] ?: throw NoRangesInForce()
        return tests.versions(listOf(active.versionId)).getValue(active.versionId)
    }

    private fun allowed() {
        entitlements.require(ResultsFeatures.RESULTS)
        policy.require(ResultsPermissions.CORRECT_RANGES, Purpose.CARE)
    }

    private companion object {
        const val MAX_LISTED = RangeCorrections.MAX_TESTS
        const val PAGE = 500
    }
}
