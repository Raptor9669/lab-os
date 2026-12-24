package com.labos.results.internal.app

import com.labos.catalog.Tests
import com.labos.orders.Visits
import com.labos.platform.Policy
import com.labos.platform.RestrictedKind
import com.labos.platform.RestrictedRecord
import com.labos.platform.RestrictedRecords
import com.labos.results.TestResultId
import com.labos.results.internal.ResultsPermissions
import com.labos.results.internal.db.TestResultRepository
import org.springframework.stereotype.Component
import java.util.UUID

/** Results of a sensitive test, which can be opened in an emergency (ADR-116, ADR-079). */
@Component
internal class RestrictedTestResults(
    private val policy: Policy,
    private val results: TestResultRepository,
    private val tests: Tests,
    private val visits: Visits,
) : RestrictedRecords {
    override val kind = RestrictedKind.TEST_RESULT

    override fun find(id: UUID): RestrictedRecord? {
        val test = results.find(TestResultId(id))?.takeIf { policy.allows(ResultsPermissions.VIEW, it.siteId) } ?: return null
        if (!tests.versions(setOf(test.testVersionId)).getValue(test.testVersionId).sensitive) return null
        val visit = checkNotNull(visits.find(test.visitId)) { "A test result's visit is the lab's" }
        return RestrictedRecord(test.siteId, visit.number, policy.allows(ResultsPermissions.VIEW_SENSITIVE, test.siteId))
    }
}
