package com.labos.quality.internal.web

import com.labos.instruments.AnalyzerId
import com.labos.platform.Purpose
import com.labos.platform.Requires
import com.labos.quality.internal.QualityPermissions
import com.labos.quality.internal.app.FindQc
import com.labos.quality.internal.app.ImportQcReadings
import com.labos.quality.internal.web.api.QcReadingsApi
import com.labos.quality.internal.web.api.model.QcAnalyzerReading
import com.labos.quality.internal.web.api.model.QcAnalyzerReadingList
import com.labos.quality.internal.web.api.model.QcControlIdChange
import com.labos.quality.internal.web.api.model.QcControlIdList
import com.labos.quality.internal.web.api.model.QcReadingDismissal
import com.labos.quality.internal.web.api.model.QcRereading
import com.labos.quality.internal.web.api.model.QcRereadingOutcome
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.RestController
import java.util.UUID

/** QC values read from analyzers: control IDs, and the values that couldn't be recorded (contract: quality.yaml, ADR-123). */
@RestController
internal class QcReadingsController(
    private val findQc: FindQc,
    private val import: ImportQcReadings,
) : QcReadingsApi {
    @Requires(QualityPermissions.VIEW, Purpose.QUALITY)
    override fun listQcControlIds(): ResponseEntity<QcControlIdList> = ResponseEntity.ok(controls())

    @Requires(QualityPermissions.CONFIGURE, Purpose.QUALITY)
    override fun setQcControlId(qcControlIdChange: QcControlIdChange): ResponseEntity<QcControlIdList> {
        import.setControl(AnalyzerId(qcControlIdChange.analyzerId), qcControlIdChange.sampleId, qcControlIdChange.materialId)
        return ResponseEntity.ok(controls())
    }

    @Requires(QualityPermissions.VIEW, Purpose.QUALITY)
    override fun listQcReadings(): ResponseEntity<QcAnalyzerReadingList> {
        val waiting = findQc.waiting()
        return ResponseEntity.ok(QcAnalyzerReadingList(waiting.items.items.map { it.toView(waiting.names) }, waiting.items.more))
    }

    @Requires(QualityPermissions.RECORD, Purpose.QUALITY)
    override fun rereadQcReadings(qcRereading: QcRereading): ResponseEntity<QcRereadingOutcome> {
        val outcome = import.readAgain(AnalyzerId(qcRereading.analyzerId))
        return ResponseEntity.ok(QcRereadingOutcome(outcome.recorded, outcome.waiting))
    }

    @Requires(QualityPermissions.RECORD, Purpose.QUALITY)
    override fun dismissQcReading(
        readingId: UUID,
        qcReadingDismissal: QcReadingDismissal,
    ): ResponseEntity<QcAnalyzerReading> {
        val dismissed = findQc.named(import.dismiss(readingId, qcReadingDismissal.reason))
        return ResponseEntity.ok(dismissed.items.toView(dismissed.names))
    }

    private fun controls(): QcControlIdList {
        val controls = findQc.controls()
        return QcControlIdList(controls.items.map { it.toView(controls.names) })
    }
}
