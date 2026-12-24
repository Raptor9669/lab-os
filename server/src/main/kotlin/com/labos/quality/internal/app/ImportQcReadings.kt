package com.labos.quality.internal.app

import com.labos.instruments.AnalyzerId
import com.labos.instruments.AnalyzerSummary
import com.labos.instruments.Analyzers
import com.labos.instruments.QcMeasurements
import com.labos.instruments.events.QcResultReceived
import com.labos.platform.ActorContext
import com.labos.platform.AuditEntry
import com.labos.platform.AuditLog
import com.labos.platform.Entitlements
import com.labos.platform.FieldError
import com.labos.platform.Policy
import com.labos.platform.Purpose
import com.labos.platform.ResourceNotFound
import com.labos.platform.TenantEventListener
import com.labos.platform.UserId
import com.labos.platform.nowMicros
import com.labos.platform.todayInIst
import com.labos.quality.QcSubject
import com.labos.quality.internal.QualityFeatures
import com.labos.quality.internal.QualityPermissions
import com.labos.quality.internal.db.QcReadingRepository
import com.labos.quality.internal.db.QcRunRepository
import com.labos.quality.internal.db.QcSetupRepository
import com.labos.quality.internal.domain.AnalyzerRetired
import com.labos.quality.internal.domain.InvalidControlId
import com.labos.quality.internal.domain.InvalidDismissal
import com.labos.quality.internal.domain.MaterialUnusable
import com.labos.quality.internal.domain.QcControlId
import com.labos.quality.internal.domain.QcReader
import com.labos.quality.internal.domain.QcReading
import com.labos.quality.internal.domain.QcSetup
import com.labos.quality.internal.domain.ReadResult
import com.labos.quality.internal.domain.ReadingResolved
import com.labos.quality.internal.domain.ReadingStatus
import com.labos.quality.internal.domain.WaitingFor
import org.springframework.stereotype.Component
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.util.UUID

/** How many of an analyzer's waiting QC values were recorded, and how many wait still. */
internal data class ReadAgain(
    val recorded: Int,
    val waiting: Int,
)

/**
 * QC values read from analyzers (REQ-QUAL-013, REQ-QUAL-014, ADR-123): each is recorded in a run by
 * what the lab set up, or waits, with what it needs, until staff set that up and read it again, or
 * dismiss it with a reason. None is lost, and none is guessed.
 */
@Service
internal class ImportQcReadings(
    private val entitlements: Entitlements,
    private val policy: Policy,
    private val measurements: QcMeasurements,
    private val analyzers: Analyzers,
    private val setup: QcSetupRepository,
    private val readings: QcReadingRepository,
    private val runs: QcRunRepository,
    private val recorder: QcRunRecorder,
    private val auditLog: AuditLog,
    private val clock: Clock,
) {
    /** Records what [event]'s message had, as the system. One handled again changes nothing. */
    @Transactional
    fun received(event: QcResultReceived) {
        val sent =
            measurements.inMessage(event.messageId).map {
                QcReading(
                    id = it.id.value,
                    analyzerId = event.analyzerId,
                    messageId = event.messageId,
                    record = it.record,
                    receivedAt = it.receivedAt,
                    sampleId = it.sampleId,
                    code = it.code,
                    value = it.value,
                    units = it.units,
                    status = ReadingStatus.WAITING,
                    waitingFor = WaitingFor.CONTROL,
                )
            }
        record(event.analyzerId, readings.insertNew(sent))
    }

    /** Reads [analyzerId]'s waiting values again, now that the lab may have set up what they needed. */
    @Transactional
    fun readAgain(analyzerId: AnalyzerId): ReadAgain {
        entitlements.require(QualityFeatures.QC)
        policy.require(QualityPermissions.RECORD, Purpose.QUALITY)
        val analyzer = visibleAnalyzer(analyzerId, QualityPermissions.RECORD)
        val waiting = readings.lockWaiting(analyzer.id, AT_ONCE)
        val recorded = record(analyzer.id, waiting)
        return ReadAgain(recorded, readings.countWaiting(analyzer.id))
    }

    /** Dismisses the waiting value [id] for [reason]; it stays kept. */
    @Transactional
    fun dismiss(
        id: UUID,
        reason: String,
    ): QcReading {
        entitlements.require(QualityFeatures.QC)
        policy.require(QualityPermissions.RECORD, Purpose.QUALITY)
        val note = reason.trim()
        if (note.isEmpty() || note.length > QcReading.MAX_DISMISSAL || note.any(Char::isISOControl)) {
            throw InvalidDismissal(listOf(FieldError("reason", "Size")))
        }
        val reading = readings.lockAndFind(id) ?: throw ResourceNotFound("qc-reading")
        if (!mayAt(reading.analyzerId, QualityPermissions.RECORD)) throw ResourceNotFound("qc-reading")
        if (reading.status != ReadingStatus.WAITING) throw ReadingResolved()
        readings.dismiss(id, note, clock.nowMicros(), actor())
        auditLog.record(
            AuditEntry("quality.qc-reading.dismissed", READING, id, Purpose.QUALITY, mapOf("analyzer" to reading.analyzerId.value)),
        )
        return checkNotNull(readings.lockAndFind(id))
    }

    /** Says which material [analyzerId]'s [sampleId] is from now on, or none (REQ-QUAL-013). */
    @Transactional
    fun setControl(
        analyzerId: AnalyzerId,
        sampleId: String,
        materialId: UUID?,
    ): QcControlId? {
        entitlements.require(QualityFeatures.QC)
        policy.require(QualityPermissions.CONFIGURE, Purpose.QUALITY)
        val analyzer = visibleAnalyzer(analyzerId, QualityPermissions.CONFIGURE)
        val tidy = sampleId.trim()
        if (!QcControlId.SAMPLE_ID.matches(tidy)) throw InvalidControlId(listOf(FieldError("sampleId", "Format")))
        if (materialId != null) {
            if (analyzer.retired) throw AnalyzerRetired()
            val material = setup.findMaterials(listOf(materialId))[materialId] ?: throw ResourceNotFound("qc-material")
            if (!material.usableOn(clock.todayInIst())) throw MaterialUnusable()
        }
        if (readings.control(analyzer.id, tidy)?.materialId == materialId) return readings.control(analyzer.id, tidy)
        readings.setControl(analyzer.id, tidy, materialId, clock.nowMicros(), actor())
        auditLog.record(
            AuditEntry(
                "quality.qc-control-id.set",
                ManageQcSetup.MATERIAL,
                materialId ?: analyzer.id.value,
                Purpose.QUALITY,
                mapOf("analyzer" to analyzer.id.value, "on" to (materialId != null)),
            ),
        )
        return readings.control(analyzer.id, tidy)
    }

    /** Records [waiting] of [analyzer] where the lab's set-up allows, and says what each of the rest waits for. */
    private fun record(
        analyzer: AnalyzerId,
        waiting: List<QcReading>,
    ): Int {
        if (waiting.isEmpty()) return 0
        val controls = readings.controls(listOf(analyzer))
        val materials = setup.findMaterials(controls.map { it.materialId }.toSet())
        val known =
            QcSetup(
                controls = controls.associate { it.sampleId to materials.getValue(it.materialId) },
                codes = analyzers.codes(analyzer),
                targets = setup.currentTargets(analyzer),
            )
        val read = waiting.map { QcReader.read(it, known) }
        readings.wait(read.filterIsInstance<ReadResult.Waits>().associate { it.reading.id to it.waitingFor })
        val values = read.filterIsInstance<ReadResult.Value>()
        // Always in the same order, so two imports never wait for each other.
        values.map { it.testId }.distinct().sortedBy { it.value }.forEach { runs.lock(QcSubject(analyzer, it)) }
        values.groupBy { it.reading.messageId }.values.flatMap(QcReader::runs).forEach { run ->
            val first = run.first()
            val entered = run.map { RunValue(it.material, it.target, it.value) }
            val recorded = recorder.record(QcSubject(analyzer, first.testId), first.reading.receivedAt, entered, by = null)
            readings.recorded(run.map { it.reading.id }, recorded.run.id)
        }
        return values.size
    }

    private fun visibleAnalyzer(
        id: AnalyzerId,
        permission: String,
    ): AnalyzerSummary =
        analyzers.find(listOf(id))[id]?.takeIf { policy.allows(permission, it.siteId) } ?: throw ResourceNotFound("analyzer")

    private fun mayAt(
        id: AnalyzerId,
        permission: String,
    ): Boolean = analyzers.find(listOf(id))[id]?.let { policy.allows(permission, it.siteId) } == true

    private fun actor(): UserId = checkNotNull(ActorContext.current().userId) { "Staff set up QC and dismiss its values" }

    private companion object {
        const val READING = "quality.qc-reading"

        /** The most waiting values read again at once, the oldest first. */
        const val AT_ONCE = 1000
    }
}

/** Hears of each message with QC values, after it is stored. */
@Component
internal class QcReadingListener(
    private val import: ImportQcReadings,
) {
    @TenantEventListener
    fun on(event: QcResultReceived) = import.received(event)
}
