package com.labos.reporting.internal.web

import com.labos.reporting.internal.web.api.model.Flag
import com.labos.reporting.internal.web.api.model.SigningBlockReason
import com.labos.results.ValueFlag
import com.labos.testkit.Verifies
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import org.junit.jupiter.api.Test
import com.labos.reporting.internal.domain.SigningBlockReason as BlockReason

/** The contract knows every code a report may carry: one it didn't know made the report impossible to open. */
internal class ReportsViewsTest {
    @Test
    @Verifies("REQ-REPT-002")
    fun `a report shows every flag a result can have`() {
        Flag.entries.map { it.value } shouldContainExactlyInAnyOrder ValueFlag.entries.map { it.code }
    }

    @Test
    @Verifies("REQ-REPT-006")
    fun `a report shows every reason a signatory may not sign it`() {
        SigningBlockReason.entries.map { it.value } shouldContainExactlyInAnyOrder BlockReason.entries.map { it.code }
    }
}
