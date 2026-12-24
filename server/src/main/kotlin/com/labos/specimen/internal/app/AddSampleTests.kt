package com.labos.specimen.internal.app

import com.labos.catalog.TestVersionId
import com.labos.catalog.Tests
import com.labos.orders.OrderItemId
import com.labos.orders.OrderItems
import com.labos.orders.VisitId
import com.labos.orders.Visits
import com.labos.platform.AuditEntry
import com.labos.platform.AuditLog
import com.labos.platform.Ids
import com.labos.platform.Purpose
import com.labos.platform.TenantContext
import com.labos.platform.nowMicros
import com.labos.specimen.SampleTests
import com.labos.specimen.SpecimenId
import com.labos.specimen.events.SpecimenTestAdded
import com.labos.specimen.internal.db.SpecimenRepository
import com.labos.specimen.internal.domain.NoSampleForTest
import com.labos.specimen.internal.domain.NoStabilityLimits
import com.labos.specimen.internal.domain.PastStability
import com.labos.specimen.internal.domain.Specimen
import com.labos.specimen.internal.domain.SpecimenStatus
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.Duration

/**
 * Puts a test added to a visit on a sample the lab already accepted (REQ-SPEC-019, ADR-112), taken
 * when the test needs it (ADR-130), while
 * it is within the test's fewest stability hours of any temperature: nobody records what a sample
 * is kept at once the lab has it.
 */
@Service
internal class AddSampleTests(
    private val specimens: SpecimenRepository,
    private val tests: Tests,
    private val visits: Visits,
    private val orderItems: OrderItems,
    private val auditLog: AuditLog,
    private val events: ApplicationEventPublisher,
    private val clock: Clock,
) : SampleTests {
    @Transactional(propagation = Propagation.MANDATORY)
    override fun hold(
        visit: VisitId,
        version: TestVersionId,
        preferred: SpecimenId,
    ): SpecimenId {
        val limits = tests.stability(listOf(version))[version] ?: throw NoStabilityLimits()
        val tube = checkNotNull(tests.tubes(listOf(version))[version]) { "A version names its tube" }
        val timing = tests.timings(listOf(version))[version]
        val candidates =
            specimens
                .ofVisit(visit)
                .filter { it.tube == tube && it.takesTests && (timing == null || it.timing == timing) }
                .sortedByDescending { it.id == preferred }
        if (candidates.isEmpty()) throw NoSampleForTest()
        val now = clock.nowMicros()
        val within =
            candidates.firstOrNull { sample ->
                Duration.between(checkNotNull(sample.collected).at, now) <= Duration.ofHours(limits.tightest.toLong())
            } ?: throw PastStability()
        // Read again under its lock: it may have been rejected or disposed of meanwhile.
        val held = checkNotNull(specimens.lockAndFind(within.id)) { "A sample stays" }
        if (!held.takesTests) throw NoSampleForTest()
        return held.id
    }

    @Transactional(propagation = Propagation.MANDATORY)
    override fun add(
        specimen: SpecimenId,
        item: OrderItemId,
    ) {
        val sample = checkNotNull(specimens.lockAndFind(specimen)) { "A held sample stays" }
        specimens.addItem(sample.id, item)
        orderItems.startProcessing(listOf(item))
        auditLog.record(
            AuditEntry(
                "specimen.sample.test-added",
                "specimen.specimen",
                sample.id.value,
                Purpose.CARE,
                detail = mapOf("sampleId" to sample.sampleId.value, "orderItem" to item.value),
            ),
        )
        val visit = checkNotNull(visits.find(sample.visitId)) { "A sample's visit stays" }
        events.publishEvent(
            SpecimenTestAdded(
                Ids.new(),
                TenantContext.current(),
                clock.nowMicros(),
                sample.id,
                sample.siteId,
                sample.visitId,
                sample.sampleId.value,
                checkNotNull(sample.accepted).at,
                visit.workOf(sample.items + item),
                item,
            ),
        )
    }

    /** Whether the lab has it accepted, on the bench or stored, so a test can still be done on it. */
    private val Specimen.takesTests: Boolean
        get() = rejection == null && (status == SpecimenStatus.ACCEPTED || status == SpecimenStatus.STORED)
}
