package com.labos.orders.internal.domain

import com.labos.testkit.Verifies
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import java.time.LocalDate

internal class VisitNumbersTest {
    @Test
    @Verifies("REQ-ORDR-001")
    fun `a visit number is the site's code, the day and the visit of the day`() {
        VisitNumbers.of("GGN1", LocalDate.of(2027, 10, 15), 42) shouldBe "GGN1-271015-0042"
        VisitNumbers.of("MAIN", LocalDate.of(2028, 1, 2), 12_345) shouldBe "MAIN-280102-12345"
        shouldThrow<IllegalArgumentException> { VisitNumbers.of("MAIN", LocalDate.of(2028, 1, 2), 0) }
    }
}
