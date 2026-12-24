package com.labos.results.internal.app

import com.labos.catalog.OrderableTest
import com.labos.catalog.SampleStability
import com.labos.catalog.TestVersionDetails
import com.labos.catalog.Tests
import com.labos.orders.AddedTests
import com.labos.orders.VisitId
import com.labos.platform.ActorContext
import com.labos.platform.Entitlements
import com.labos.platform.Listing
import com.labos.platform.Policy
import com.labos.platform.Purpose
import com.labos.platform.ResourceNotFound
import com.labos.platform.Sites
import com.labos.platform.StaleVersion
import com.labos.platform.UserId
import com.labos.platform.nowMicros
import com.labos.results.internal.ResultsFeatures
import com.labos.results.internal.ResultsPermissions
import com.labos.results.internal.db.ReflexOrderRepository
import com.labos.results.internal.db.TestResultRepository
import com.labos.results.internal.domain.ReflexOrder
import com.labos.results.internal.domain.ReflexOrderId
import com.labos.results.internal.domain.ReflexTestUnavailable
import com.labos.results.internal.domain.Revision
import com.labos.specimen.SampleTests
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.Duration
import java.time.Instant

/** A waiting reflex test as a signatory decides on it: the test and value that called for it, the rule, and the test to add. */
internal data class ReflexRecord(
    val reflex: ReflexOrder,
    val source: TestResultRecord,
    val value: Revision,
    val rule: TestVersionDetails.Reflex,
    /** The test to add; null when it has no active version any more. */
    val test: OrderableTest?,
    /** Until when the sample keeps for the test to add; null when that test has no stability limits. */
    val keepsUntil: Instant?,
) {
    /** Never a sensitive test's value (ADR-079): staff allowed to see it open the test. */
    val valueShown: Boolean get() = !source.version.sensitive
}

/**
 * A signatory's decisions on reflex tests (REQ-RSLT-028, ADR-112): approving one adds the test to the
 * visit, priced now, and to the sample it is done on, all in one step or not at all.
 */
@Service
internal class DecideReflexes(
    private val entitlements: Entitlements,
    private val policy: Policy,
    private val sites: Sites,
    private val reflexes: ReflexOrderRepository,
    private val proposals: ReflexProposals,
    private val results: TestResultRepository,
    private val findResults: FindResults,
    private val tests: Tests,
    private val addedTests: AddedTests,
    private val sampleTests: SampleTests,
    private val clock: Clock,
) {
    /** The reflex tests waiting at the staff member's sites, or those of [visit]; oldest first. */
    @Transactional(readOnly = true)
    fun waiting(visit: VisitId?): Listing<ReflexRecord> {
        policy.require(ResultsPermissions.VIEW, Purpose.CARE)
        val seen = sites.all().map { it.id }.filter { policy.allows(ResultsPermissions.VIEW, it) }
        if (seen.isEmpty()) return Listing.none()
        return Listing.first(MAX_WAITING) { reflexes.waiting(seen, visit, it) }.map(::records)
    }

    /** Approves [id], seen at [version]: its test is added to the visit and put on a sample that still keeps. */
    @Transactional
    fun approve(
        id: ReflexOrderId,
        version: Int,
    ): ReflexOrder {
        val reflex = deciding(id, version)
        val source = checkNotNull(results.find(reflex.testResultId)) { "A reflex test's source is the lab's" }
        val test = tests.orderable(listOf(reflex.testId))[reflex.testId] ?: throw ReflexTestUnavailable()
        // The sample first, as the bench locks it first when it accepts or rejects one.
        val sample = sampleTests.hold(reflex.visitId, test.versionId, preferred = source.specimenId)
        val added = addedTests.add(reflex.visitId, reflex.testId)
        sampleTests.add(sample, added.item)
        val approved = reflex.approved(added.item, me(), clock.nowMicros())
        reflexes.decide(approved)
        proposals.record("results.reflex-order.approved", approved)
        return approved
    }

    /** Declines [id], seen at [version], for [note]. */
    @Transactional
    fun decline(
        id: ReflexOrderId,
        version: Int,
        note: String,
    ): ReflexOrder {
        val declined = deciding(id, version).declined(note, me(), clock.nowMicros())
        reflexes.decide(declined)
        proposals.record("results.reflex-order.declined", declined)
        return declined
    }

    /** [reflex] with what its screen shows. */
    @Transactional(readOnly = true)
    fun record(reflex: ReflexOrder): ReflexRecord = records(listOf(reflex)).single()

    private fun deciding(
        id: ReflexOrderId,
        version: Int,
    ): ReflexOrder {
        entitlements.require(ResultsFeatures.RESULTS)
        policy.require(ResultsPermissions.DECIDE_REFLEX, Purpose.CARE)
        val reflex =
            reflexes.lockAndFind(id)?.takeIf { policy.allows(ResultsPermissions.DECIDE_REFLEX, it.siteId) }
                ?: throw ResourceNotFound("reflex-order")
        if (reflex.version != version) throw StaleVersion()
        reflex.requireWaiting()
        return reflex
    }

    private fun me(): UserId = checkNotNull(ActorContext.current().userId) { "Staff decide on reflex tests" }

    private fun records(found: List<ReflexOrder>): List<ReflexRecord> {
        if (found.isEmpty()) return emptyList()
        val sources = findResults.records(results.findAll(found.map { it.testResultId }.toSet()).values.toList()).associateBy { it.test.id }
        val wanted = tests.approved(found.map { it.testId }.toSet())
        val limits = tests.stability(wanted.values.map { it.versionId })
        return found.map { reflex ->
            val source = checkNotNull(sources[reflex.testResultId]) { "A reflex test's source is the lab's" }
            val parameter = source.test.parameters.first { it.id == reflex.resultId }
            val definition = source.version.parameters.first { it.code == reflex.parameterCode }
            val test = wanted[reflex.testId]
            ReflexRecord(
                reflex = reflex,
                source = source,
                value = parameter.revisions.first { it.number == reflex.revision },
                rule = definition.reflexes.first { it.test == reflex.testId },
                test = test,
                keepsUntil = test?.let { limits[it.versionId] }?.let { keepsUntil(it, source.test.collectedAt) },
            )
        }
    }

    private fun keepsUntil(
        limits: SampleStability,
        collectedAt: Instant,
    ): Instant = collectedAt.plus(Duration.ofHours(limits.tightest.toLong()))

    private companion object {
        const val MAX_WAITING = 200
    }
}
