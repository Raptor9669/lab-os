package com.labos.catalog.internal.app

import com.labos.catalog.TestId
import com.labos.catalog.TestVersionId
import com.labos.catalog.events.TestVersionActivated
import com.labos.catalog.internal.CatalogFeatures
import com.labos.catalog.internal.CatalogPermissions
import com.labos.catalog.internal.db.BaseTestRepository
import com.labos.catalog.internal.db.TestRepository
import com.labos.catalog.internal.domain.LabTest
import com.labos.catalog.internal.domain.TestCodeTaken
import com.labos.catalog.internal.domain.TestContent
import com.labos.catalog.internal.domain.TestContentForm
import com.labos.catalog.internal.domain.TestContentRules
import com.labos.catalog.internal.domain.TestRecord
import com.labos.catalog.internal.domain.TestVersion
import com.labos.catalog.internal.domain.TestVersionStatus
import com.labos.platform.ActorContext
import com.labos.platform.AuditEntry
import com.labos.platform.AuditLog
import com.labos.platform.Entitlements
import com.labos.platform.Ids
import com.labos.platform.Policy
import com.labos.platform.Purpose
import com.labos.platform.ResourceNotFound
import com.labos.platform.StaleVersion
import com.labos.platform.TenantContext
import com.labos.platform.nowMicros
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.Instant
import java.util.Locale
import java.util.UUID

/** The pathologist's decision on a test's draft. */
internal sealed interface TestDecision {
    data class Approve(
        val note: String?,
        /** Why it is right that somebody has no range; null when nobody said (ADR-129). */
        val rangeGapsReason: String?,
    ) : TestDecision

    data class Reject(
        val reason: String,
    ) : TestDecision
}

/**
 * Adds the lab's tests, and changes them only through versions the pathologist approves
 * (REQ-CATL-004, REQ-CATL-005, ADR-037). The lab admin or the pathologist writes a draft; only the
 * pathologist approves or rejects it. Each step names the version of the test it was based on, and
 * is audited.
 */
@Service
internal class ManageTests(
    private val entitlements: Entitlements,
    private val policy: Policy,
    private val tests: TestRepository,
    private val baseTests: BaseTestRepository,
    private val auditLog: AuditLog,
    private val events: ApplicationEventPublisher,
    private val clock: Clock,
) {
    /** Adds a test with the lab's [code] for it, and [form] as its first version, a draft. */
    @Transactional
    fun create(
        code: String,
        form: TestContentForm,
    ): TestRecord {
        entitlements.require(CatalogFeatures.TESTS)
        policy.require(CatalogPermissions.EDIT_TESTS, Purpose.QUALITY)
        val testCode = LabTest.code(code)
        val content = checked(form, of = null)
        val now = clock.nowMicros()
        val by = actor()
        val test = LabTest(Ids.new(), testCode, FIRST, now)
        if (!tests.insert(test, by)) throw TestCodeTaken()
        tests.insertVersion(TestVersion(Ids.new(), test.id, FIRST, TestVersionStatus.DRAFT, content, now, by), by)
        auditLog.record(
            AuditEntry(
                "catalog.test.created",
                ENTITY,
                test.id,
                Purpose.QUALITY,
                detail =
                    mapOf(
                        "code" to testCode,
                        "number" to FIRST,
                    ),
            ),
        )
        return checkNotNull(tests.record(test.id))
    }

    /**
     * Saves [form] as the draft of test [id], which was at [expectedVersion]; with no draft open,
     * it starts one, numbered after the last version.
     */
    @Transactional
    fun saveDraft(
        id: UUID,
        expectedVersion: Int,
        form: TestContentForm,
    ): TestRecord {
        entitlements.require(CatalogFeatures.TESTS)
        policy.require(CatalogPermissions.EDIT_TESTS, Purpose.QUALITY)
        val content = checked(form, of = id)
        val now = clock.nowMicros()
        val by = actor()
        advance(id, expectedVersion, now, by)
        val draft =
            tests.openVersion(id)?.saved(content, now, by)?.also(tests::updateVersion)
                ?: TestVersion(Ids.new(), id, tests.nextNumber(id), TestVersionStatus.DRAFT, content, now, by).also {
                    tests.insertVersion(it, by)
                }
        auditLog.record(AuditEntry("catalog.test-version.drafted", ENTITY, id, Purpose.QUALITY, detail = mapOf("number" to draft.number)))
        return checkNotNull(tests.record(id))
    }

    /** The pathologist's [decision] on the draft of test [id], which was at [expectedVersion]. */
    @Transactional
    fun review(
        id: UUID,
        expectedVersion: Int,
        decision: TestDecision,
    ): TestRecord {
        entitlements.require(CatalogFeatures.TESTS)
        policy.require(CatalogPermissions.APPROVE_TESTS, Purpose.QUALITY)
        val reviewer = checkNotNull(ActorContext.current().userId) { "Only a person reviews a test" }.value
        val now = clock.nowMicros()
        val test = advance(id, expectedVersion, now, reviewer)
        val draft = tests.openVersion(id) ?: throw ResourceNotFound(DRAFT)
        val reviewed =
            when (decision) {
                is TestDecision.Approve -> draft.approved(reviewer, now, said(decision.note), said(decision.rangeGapsReason))
                is TestDecision.Reject -> draft.rejected(reviewer, now, decision.reason.trim())
            }
        tests.updateVersion(reviewed)
        val action = if (decision is TestDecision.Approve) "catalog.test-version.approved" else "catalog.test-version.rejected"
        val detail = mapOf("number" to draft.number) + listOfNotNull(reviewed.rangeGapsReason?.let { "rangeGapsAccepted" to true })
        auditLog.record(AuditEntry(action, ENTITY, id, Purpose.QUALITY, detail = detail))
        if (decision is TestDecision.Approve) {
            events.publishEvent(
                TestVersionActivated(Ids.new(), TenantContext.current(), now, TestId(id), TestVersionId(draft.id), test.code, draft.number),
            )
        }
        return checkNotNull(tests.record(id))
    }

    /**
     * Stops ordering test [id], which was at [expectedVersion], or orders it again when not [retired]
     * (REQ-CATL-020, ADR-148). It keeps its code and versions, and what was ordered before is finished.
     */
    @Transactional
    fun setRetired(
        id: UUID,
        expectedVersion: Int,
        retired: Boolean,
    ): TestRecord {
        entitlements.require(CatalogFeatures.TESTS)
        policy.require(CatalogPermissions.EDIT_TESTS, Purpose.QUALITY)
        val now = clock.nowMicros()
        val by = actor()
        val test = advance(id, expectedVersion, now, by)
        if ((test.retiredAt != null) != retired) {
            tests.setRetired(id, now.takeIf { retired }, by)
            auditLog.record(
                AuditEntry(
                    if (retired) "catalog.test.retired" else "catalog.test.restored",
                    ENTITY,
                    id,
                    Purpose.QUALITY,
                    mapOf("code" to test.code),
                ),
            )
        }
        return checkNotNull(tests.record(id))
    }

    /**
     * Moves test [id] on from [expected], before changing it; refuses a change based on what the
     * test was. The test's row stays locked until the change commits, so changes to it queue.
     */
    private fun advance(
        id: UUID,
        expected: Int,
        at: Instant,
        by: UUID?,
    ): LabTest {
        val test = tests.find(id) ?: throw ResourceNotFound(ENTITY)
        if (test.version != expected || !tests.advance(id, expected, at, by)) throw StaleVersion()
        return test
    }

    /** [form], checked, as a version of test [of], or of a new one when null: a reflex rule never adds its own test (ADR-112). */
    private fun checked(
        form: TestContentForm,
        of: UUID?,
    ): TestContent {
        val codes = form.parameters.map { it.baseTest.trim().uppercase(Locale.ROOT) }.toSet()
        val units = baseTests.findByCodes(codes).mapValues { (_, baseTest) -> baseTest.unit }
        val reflexTests = tests.codes(form.parameters.flatMap { parameter -> parameter.reflexes.map { it.testId } }.toSet()).keys
        return TestContentRules.check(form, units, reflexTests - setOfNotNull(of))
    }

    private fun said(text: String?): String? = text?.trim()?.takeIf { it.isNotEmpty() }

    private fun actor(): UUID? = ActorContext.current().userId?.value

    private companion object {
        const val ENTITY = "catalog.test"
        const val DRAFT = "catalog.test-draft"
        const val FIRST = 1
    }
}
