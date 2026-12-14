package com.labos.catalog.internal.app

import com.labos.catalog.internal.CatalogFeatures
import com.labos.catalog.internal.CatalogPermissions
import com.labos.catalog.internal.db.BaseTestRepository
import com.labos.catalog.internal.db.TestMappingRepository
import com.labos.catalog.internal.domain.TestMapping
import com.labos.catalog.internal.domain.UnknownBaseTest
import com.labos.platform.ActorContext
import com.labos.platform.AuditEntry
import com.labos.platform.AuditLog
import com.labos.platform.Entitlements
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

/** The pathologist's decision on a proposed mapping. */
internal sealed interface MappingDecision {
    data class Approve(
        val note: String?,
    ) : MappingDecision

    data class Reject(
        val reason: String,
    ) : MappingDecision
}

/**
 * Proposes and reviews the current lab's mappings (REQ-CATL-003). A lab admin or the pathologist
 * proposes; only the pathologist approves or rejects. Each change needs the version it was based
 * on, and is audited with the base test it names.
 */
@Service
internal class ReviewMappings(
    private val entitlements: Entitlements,
    private val policy: Policy,
    private val baseTests: BaseTestRepository,
    private val mappings: TestMappingRepository,
    private val auditLog: AuditLog,
    private val clock: Clock,
) {
    /** Proposes [baseTest] for the lab test, or none when the base catalogue has no equivalent. */
    @Transactional
    fun propose(
        id: UUID,
        expectedVersion: Int,
        baseTest: String?,
    ): TestMapping {
        entitlements.require(CatalogFeatures.TESTS)
        policy.require(CatalogPermissions.PROPOSE, Purpose.QUALITY)
        if (baseTest != null && !baseTests.exists(baseTest)) throw UnknownBaseTest()
        return change(id, expectedVersion, "catalog.test-mapping.proposed") { mapping, by, at -> mapping.propose(baseTest, by, at) }
    }

    @Transactional
    fun review(
        id: UUID,
        expectedVersion: Int,
        decision: MappingDecision,
    ): TestMapping {
        entitlements.require(CatalogFeatures.TESTS)
        policy.require(CatalogPermissions.APPROVE, Purpose.QUALITY)
        val action =
            when (decision) {
                is MappingDecision.Approve -> "catalog.test-mapping.approved"
                is MappingDecision.Reject -> "catalog.test-mapping.rejected"
            }
        return change(id, expectedVersion, action) { mapping, by, at ->
            val reviewer = checkNotNull(by) { "Only a person reviews a mapping" }
            when (decision) {
                is MappingDecision.Approve -> mapping.approve(reviewer, at, decision.note)
                is MappingDecision.Reject -> mapping.reject(reviewer, at, decision.reason)
            }
        }
    }

    private fun change(
        id: UUID,
        expectedVersion: Int,
        action: String,
        transition: (TestMapping, UUID?, Instant) -> TestMapping,
    ): TestMapping {
        val current = mappings.find(id) ?: throw ResourceNotFound(ENTITY)
        if (current.version != expectedVersion) throw StaleVersion()
        val now = clock.nowMicros()
        val by = ActorContext.current().userId?.value
        val changed = transition(current, by, now)
        if (!mappings.update(changed, now, by)) throw StaleVersion()
        auditLog.record(AuditEntry(action, ENTITY, id, Purpose.QUALITY, detail = mapOf("baseTest" to changed.baseTestCode)))
        return changed.copy(version = current.version + 1)
    }

    private companion object {
        const val ENTITY = "catalog.test-mapping"
    }
}
