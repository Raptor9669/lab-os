package com.labos.instruments.internal.app

import com.labos.connect.DeviceMessages
import com.labos.connect.protocol.AnalyzerLink
import com.labos.connect.protocol.AnalyzerSetup
import com.labos.connect.protocol.Analyzers
import com.labos.connect.protocol.FlowControl
import com.labos.connect.protocol.LinkMode
import com.labos.connect.protocol.OrderCache
import com.labos.connect.protocol.OrderEntry
import com.labos.connect.protocol.Parity
import com.labos.connect.protocol.SerialSettings
import com.labos.instruments.internal.InstrumentsProperties
import com.labos.instruments.internal.db.AcceptedSampleRepository
import com.labos.instruments.internal.db.AnalyzerMappingRepository
import com.labos.instruments.internal.db.AnalyzerRepository
import com.labos.instruments.internal.domain.AcceptedSample
import com.labos.instruments.internal.domain.Analyzer
import com.labos.instruments.internal.domain.Link
import com.labos.platform.DeviceId
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import com.labos.instruments.internal.domain.FlowControl as LineFlowControl
import com.labos.instruments.internal.domain.Parity as LineParity

/**
 * What analyzers' devices are sent (ADR-043): each device its analyzers, whenever they change,
 * and each analyzer's order cache: the codes of an accepted sample's tests, for as long as the
 * sample may go on an analyzer. Called inside the transaction that changed what is sent; the
 * device gets it once that transaction commits.
 */
@Service
internal class AnalyzerDevices(
    private val analyzers: AnalyzerRepository,
    private val mappings: AnalyzerMappingRepository,
    private val samples: AcceptedSampleRepository,
    private val deviceMessages: DeviceMessages,
    private val properties: InstrumentsProperties,
    private val clock: Clock,
) {
    /** Sends [device] the analyzers it reaches now, replacing what it had and anything still waiting to go. */
    @Transactional(propagation = Propagation.MANDATORY)
    fun sendSetup(device: DeviceId) {
        val setups = analyzers.reachedBy(device).map(::setup)
        deviceMessages.queue(device, Analyzers(setups), clock.instant().plus(properties.setupKeepFor), SETUP_KEY)
    }

    /**
     * Sends [sample]'s entry to the order cache of each analyzer at its site with an approved mapping
     * for one of its tests. One whose tests were all dropped since is sent with none, which replaces
     * the entry the device has (ADR-144).
     */
    @Transactional(propagation = Propagation.MANDATORY)
    fun sendOrders(sample: AcceptedSample) {
        send(analyzers.at(sample.siteId), listOf(sample))
    }

    /**
     * Sends [analyzer] the entries of every sample accepted at its site that may still go on it:
     * after it is added, moved or newly mapped.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    fun sendOrders(analyzer: Analyzer) {
        send(listOf(analyzer), samples.acceptedSince(analyzer.siteId, clock.instant().minus(properties.orderCacheKeepFor)))
    }

    private fun send(
        to: List<Analyzer>,
        samples: List<AcceptedSample>,
    ) {
        if (to.isEmpty() || samples.isEmpty()) return
        val approved = mappings.approved(to.map { it.id })
        val now = clock.instant()
        val entries =
            to.flatMap { analyzer ->
                val mapped = approved[analyzer.id].orEmpty()
                samples.mapNotNull { sample ->
                    val codes = sample.codes(mapped)
                    val expiresAt = sample.acceptedAt.plus(properties.orderCacheKeepFor)
                    val emptied = codes.isEmpty() && sample.tests.any { it.dropped && mapped.any { code -> sample.test(code) == it } }
                    if ((codes.isEmpty() && !emptied) || !expiresAt.isAfter(now)) return@mapNotNull null
                    analyzer.settings.deviceId to OrderEntry(analyzer.id.value, sample.sampleId, codes, expiresAt)
                }
            }
        entries.groupBy({ it.first }, { it.second }).forEach { (device, forDevice) ->
            forDevice.chunked(OrderCache.MAX_ENTRIES).forEach { chunk ->
                deviceMessages.queue(device, OrderCache(chunk), chunk.maxOf { it.expiresAt })
            }
        }
    }

    private fun setup(analyzer: Analyzer): AnalyzerSetup {
        val settings = analyzer.settings
        return AnalyzerSetup.of(analyzer.id.value, settings.name, link(settings.link), settings.dialect)
    }

    private fun link(link: Link): AnalyzerLink =
        when (link) {
            is Link.Network -> {
                AnalyzerLink(if (link.listens) LinkMode.LISTEN else LinkMode.CONNECT, link.host, link.port, ordersPort = link.ordersPort)
            }

            is Link.Serial -> {
                val parity =
                    when (link.parity) {
                        LineParity.NONE -> Parity.NONE
                        LineParity.ODD -> Parity.ODD
                        LineParity.EVEN -> Parity.EVEN
                    }
                val flowControl =
                    when (link.flowControl) {
                        LineFlowControl.NONE -> FlowControl.NONE
                        LineFlowControl.RTS_CTS -> FlowControl.RTS_CTS
                        LineFlowControl.XON_XOFF -> FlowControl.XON_XOFF
                    }
                AnalyzerLink(
                    LinkMode.SERIAL,
                    serial = SerialSettings(link.port, link.baudRate, link.dataBits, parity, link.stopBits, flowControl),
                )
            }
        }

    private companion object {
        /** A device's analyzers: the latest replaces any still waiting. */
        const val SETUP_KEY = "analyzers"
    }
}
