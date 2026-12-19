package com.labos.instruments.internal.app

import com.labos.catalog.Tests
import com.labos.instruments.internal.db.AcceptedSampleRepository
import com.labos.instruments.internal.domain.AcceptedSample
import com.labos.instruments.internal.domain.AcceptedTest
import com.labos.orders.VisitId
import com.labos.platform.SiteId
import com.labos.platform.TenantEventListener
import com.labos.specimen.SpecimenId
import com.labos.specimen.events.SpecimenAccepted
import com.labos.specimen.events.SpecimenAliquoted
import org.springframework.stereotype.Component
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Instant

/**
 * Keeps each sample the lab accepts, with what its tests measure, and sends it to the order cache
 * of the analyzers at its site that are mapped for its tests (REQ-INST-007, guide §11.4).
 */
@Service
internal class OrderCacheFeed(
    private val samples: AcceptedSampleRepository,
    private val tests: Tests,
    private val devices: AnalyzerDevices,
    private val unmatched: ResolveUnmatchedResults,
) {
    /** Records [event]'s sample, once: a repeat of the event changes nothing. */
    @Transactional
    fun accepted(event: SpecimenAccepted) {
        record(event.specimenId, event.sampleId, event.siteId, event.visitId, event.occurredAt, event.items)
    }

    /**
     * Records [event]'s aliquot, once, with the tests it takes from the sample it was poured from
     * (ADR-065), and sends that sample's entry again without them.
     */
    @Transactional
    fun aliquoted(event: SpecimenAliquoted) {
        if (!record(event.specimenId, event.sampleId, event.siteId, event.visitId, event.occurredAt, event.items)) return
        samples.find(event.aliquotOf)?.let(devices::sendOrders)
    }

    private fun record(
        specimen: SpecimenId,
        sampleId: String,
        site: SiteId,
        visit: VisitId,
        acceptedAt: Instant,
        items: List<SpecimenAccepted.Item>,
    ): Boolean {
        val versions = tests.versions(items.map { it.testVersionId })
        val sample =
            AcceptedSample(
                specimenId = specimen,
                sampleId = sampleId,
                siteId = site,
                acceptedAt = acceptedAt,
                tests =
                    items.map { item ->
                        val version = checkNotNull(versions[item.testVersionId]) { "Test version ${item.testVersionId} stays" }
                        AcceptedTest(item.orderItemId, item.testVersionId, version.testId, version.parameters.map { it.code })
                    },
            )
        if (!samples.insert(sample, visit.value)) return false
        // Sent as recorded: without the tests a later aliquot of it holds.
        samples.find(specimen)?.let { recorded ->
            devices.sendOrders(recorded)
            // Results the analyzers sent for it before it was known, as during an outage, attach now (ADR-092).
            unmatched.attach(recorded)
        }
        return true
    }
}

/** Hears of each accepted sample, and each aliquot, from specimen. */
@Component
internal class SpecimenAcceptedListener(
    private val feed: OrderCacheFeed,
) {
    @TenantEventListener
    fun on(event: SpecimenAccepted) = feed.accepted(event)

    @TenantEventListener
    fun on(event: SpecimenAliquoted) = feed.aliquoted(event)
}
