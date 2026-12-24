package com.labos.results.internal.app

import com.labos.orders.VisitId
import com.labos.platform.AuditEntry
import com.labos.platform.AuditLog
import com.labos.platform.Purpose
import com.labos.results.internal.db.DroppedTestResultRepository
import com.labos.specimen.AcceptedSampleWork
import com.labos.specimen.KeepReason
import com.labos.specimen.SampleNeeds
import com.labos.specimen.SpecimenId
import org.springframework.stereotype.Component

/**
 * Sets aside the unfinished test results of an accepted sample the bench is rejecting (ADR-102),
 * inside the rejection's transaction: each keeps its values, leaves the worklists and never
 * changes again, and the recollected sample gets new ones. Orders has already refused the
 * rejection if a test of the sample is validated, so none of them is. And says which samples are to
 * be kept: those with a test still to validate, or a critical value nobody was told of (REQ-SPEC-011).
 */
@Component
internal class RejectedSampleResults(
    private val dropped: DroppedTestResultRepository,
    private val auditLog: AuditLog,
) : AcceptedSampleWork,
    SampleNeeds {
    override fun of(samples: Map<SpecimenId, VisitId>): Map<SpecimenId, KeepReason> =
        dropped.withOpenAlert(samples.keys).associateWith { KeepReason.CRITICAL_ALERT_OPEN } +
            dropped.withOpenTest(samples.keys).associateWith { KeepReason.TEST_UNFINISHED }

    override fun setAside(specimen: SpecimenId) {
        dropped.setAside(specimen).forEach { test ->
            auditLog.record(
                AuditEntry(
                    "results.test-result.sample-rejected",
                    TestResultIntake.ENTITY,
                    test.value,
                    Purpose.CARE,
                    detail = mapOf("specimen" to specimen.value),
                ),
            )
        }
    }
}
