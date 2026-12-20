package com.labos.results.internal.app

import com.labos.platform.AuditEntry
import com.labos.platform.AuditLog
import com.labos.platform.Purpose
import com.labos.results.internal.db.DroppedTestResultRepository
import com.labos.specimen.AcceptedSampleWork
import com.labos.specimen.SpecimenId
import org.springframework.stereotype.Component

/**
 * Sets aside the unfinished test results of an accepted sample the bench is rejecting (ADR-102),
 * inside the rejection's transaction: each keeps its values, leaves the worklists and never
 * changes again, and the recollected sample gets new ones. Orders has already refused the
 * rejection if a test of the sample is validated, so none of them is. And says a sample with a
 * test still to validate is one to keep (REQ-SPEC-011).
 */
@Component
internal class RejectedSampleResults(
    private val dropped: DroppedTestResultRepository,
    private val auditLog: AuditLog,
) : AcceptedSampleWork {
    override fun unfinished(specimen: SpecimenId): Boolean = dropped.hasOpen(specimen)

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
