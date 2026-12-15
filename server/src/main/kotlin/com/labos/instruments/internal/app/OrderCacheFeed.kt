package com.labos.instruments.internal.app

import com.labos.catalog.Tests
import com.labos.instruments.internal.db.AcceptedSampleRepository
import com.labos.instruments.internal.domain.AcceptedSample
import com.labos.instruments.internal.domain.AcceptedTest
import com.labos.platform.TenantEventListener
import com.labos.specimen.events.SpecimenAccepted
import org.springframework.stereotype.Component
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/**
 * Keeps each sample the lab accepts, with what its tests measure, and sends it to the order cache
 * of the analyzers at its site that are mapped for its tests (REQ-INST-007, guide §11.4).
 */
@Service
internal class OrderCacheFeed(
    private val samples: AcceptedSampleRepository,
    private val tests: Tests,
    private val devices: AnalyzerDevices,
) {
    /** Records [event]'s sample, once: a repeat of the event changes nothing. */
    @Transactional
    fun accepted(event: SpecimenAccepted) {
        val versions = tests.versions(event.items.map { it.testVersionId })
        val sample =
            AcceptedSample(
                specimenId = event.specimenId,
                sampleId = event.sampleId,
                siteId = event.siteId,
                acceptedAt = event.occurredAt,
                tests =
                    event.items.map { item ->
                        val version = checkNotNull(versions[item.testVersionId]) { "Test version ${item.testVersionId} stays" }
                        AcceptedTest(item.orderItemId, item.testVersionId, version.testId, version.parameters.map { it.code })
                    },
            )
        if (samples.insert(sample, event.visitId.value)) devices.sendOrders(sample)
    }
}

/** Hears of each accepted sample from specimen. */
@Component
internal class SpecimenAcceptedListener(
    private val feed: OrderCacheFeed,
) {
    @TenantEventListener
    fun on(event: SpecimenAccepted) = feed.accepted(event)
}
