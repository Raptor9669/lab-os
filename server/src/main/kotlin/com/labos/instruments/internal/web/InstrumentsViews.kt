package com.labos.instruments.internal.web

import com.labos.astm.ControlText
import com.labos.catalog.TestId
import com.labos.instruments.internal.app.NewMapping
import com.labos.instruments.internal.app.QueuedResult
import com.labos.instruments.internal.db.MessageRecord
import com.labos.instruments.internal.db.StoredResult
import com.labos.instruments.internal.domain.Analyzer
import com.labos.instruments.internal.domain.AnalyzerSettings
import com.labos.instruments.internal.domain.FlowControl
import com.labos.instruments.internal.domain.Link
import com.labos.instruments.internal.domain.Parity
import com.labos.instruments.internal.domain.TestMapping
import com.labos.instruments.internal.web.api.model.AnalyzerLink
import com.labos.instruments.internal.web.api.model.AnalyzerMessage
import com.labos.instruments.internal.web.api.model.AnalyzerStatus
import com.labos.instruments.internal.web.api.model.Dialect
import com.labos.instruments.internal.web.api.model.HostQuery
import com.labos.instruments.internal.web.api.model.InstrumentResult
import com.labos.instruments.internal.web.api.model.MappingStatus
import com.labos.instruments.internal.web.api.model.NewTestMapping
import com.labos.instruments.internal.web.api.model.ResultOutcome
import com.labos.instruments.internal.web.api.model.SerialFlowControl
import com.labos.instruments.internal.web.api.model.SerialParity
import com.labos.instruments.internal.web.api.model.SerialSettings
import com.labos.instruments.internal.web.api.model.UnmatchedResult
import com.labos.platform.DeviceId
import com.labos.platform.atUtc
import com.labos.instruments.internal.web.api.model.Analyzer as AnalyzerView
import com.labos.instruments.internal.web.api.model.AnalyzerSettings as AnalyzerSettingsView
import com.labos.instruments.internal.web.api.model.LinkMode as LinkModeView
import com.labos.instruments.internal.web.api.model.TestMapping as TestMappingView

internal fun AnalyzerSettingsView.toSettings(): AnalyzerSettings =
    AnalyzerSettings(
        name = name,
        make = make,
        model = model,
        deviceId = DeviceId(deviceId),
        link = link.toLink(),
        dialect = dialect.value,
    )

/** The link as settings have it; a part its mode needs and doesn't have is refused by name. */
private fun AnalyzerLink.toLink(): Link =
    when (mode) {
        LinkModeView.CONNECT, LinkModeView.LISTEN -> {
            val missing = listOfNotNull("host".takeIf { host == null }, "port".takeIf { port == null })
            val (host, port) = (host ?: throw AnalyzerSettings.invalid(missing)) to (port ?: throw AnalyzerSettings.invalid(missing))
            Link.Network(listens = mode == LinkModeView.LISTEN, host, port, ordersPort)
        }

        LinkModeView.SERIAL -> {
            val line = serial ?: throw AnalyzerSettings.invalid(listOf("serialPort"))
            Link.Serial(
                line.port,
                line.baudRate,
                line.dataBits,
                Parity.fromCode(line.parity.value),
                line.stopBits,
                FlowControl.fromCode(line.flowControl.value),
            )
        }
    }

private fun Link.toView(): AnalyzerLink =
    when (this) {
        is Link.Network -> {
            AnalyzerLink(LinkModeView.forValue(mode.code), host = host, port = port, ordersPort = ordersPort)
        }

        is Link.Serial -> {
            val line =
                SerialSettings(
                    port,
                    baudRate,
                    dataBits,
                    SerialParity.forValue(parity.code),
                    stopBits,
                    SerialFlowControl.forValue(flowControl.code),
                )
            AnalyzerLink(LinkModeView.SERIAL, serial = line)
        }
    }

internal fun NewTestMapping.toNew(): NewMapping =
    NewMapping(code, TestId(testId), parameterCode, unitWhenNone, unitSpellings.orEmpty())

internal fun Analyzer.toView(): AnalyzerView =
    AnalyzerView(
        id = id.value,
        siteId = siteId.value,
        name = settings.name,
        make = settings.make,
        model = settings.model,
        deviceId = settings.deviceId.value,
        link = settings.link.toView(),
        dialect = Dialect.forValue(settings.dialect),
        status = AnalyzerStatus.forValue(status.code),
        version = version,
        liveSince = liveSince?.atUtc(),
    )

internal fun TestMapping.toView(): TestMappingView =
    TestMappingView(
        id = id,
        analyzerId = analyzerId.value,
        code = code,
        testId = testId.value,
        parameterCode = parameterCode,
        status = MappingStatus.forValue(status.code),
        createdAt = createdAt.atUtc(),
        version = version,
        unitWhenNone = unitWhenNone,
        unitSpellings = unitSpellings.takeIf { it.isNotEmpty() },
        approvedAt = approvedAt?.atUtc(),
        retiredAt = retiredAt?.atUtc(),
    )

internal fun MessageRecord.toView(): AnalyzerMessage =
    AnalyzerMessage(
        id = message.id,
        receivedAt = message.receivedAt.atUtc(),
        storedAt = message.storedAt.atUtc(),
        frames = ControlText.write(message.frames),
        queries = message.queries.map { HostQuery(it.record, it.sampleId, it.tests) },
        results = results.map { it.toView() },
        problem = message.problem,
    )

internal fun QueuedResult.toView(): UnmatchedResult =
    UnmatchedResult(
        result = unmatched.result.toView(),
        analyzerId = analyzer.id.value,
        analyzerName = analyzer.settings.name,
        receivedAt = unmatched.receivedAt.atUtc(),
    )

internal fun StoredResult.toView(): InstrumentResult =
    InstrumentResult(
        id = id.value,
        record = line.record,
        sampleId = line.sampleId,
        code = line.test,
        value = line.value,
        units = line.units,
        referenceRange = line.referenceRange,
        flags = line.flags,
        status = line.status,
        completedAt = line.completedAt,
        instrument = line.instrument,
        qc = line.qc,
        outcome = ResultOutcome.forValue(match.outcome.code),
        specimenId = match.specimenId?.value,
        parameterCode = match.parameterCode,
        resolvedAt = resolution?.at?.atUtc(),
        resolutionNote = resolution?.note,
        takenBackAt = takenBackAt?.atUtc(),
    )
