package com.labos.platform.internal.app

import com.labos.platform.BusinessDetails
import com.labos.testkit.Verifies
import io.kotest.matchers.shouldBe
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource

/** How a GSTIN is written (ADR-135). Invented numbers with true check characters. */
internal class SiteRulesTest {
    @ParameterizedTest(name = "{0}: {1}")
    @CsvSource(
        "06AAAAA0000A1Z6, true",
        "07AAAAA0000A1Z4, true",
        // Another state's code, a mistyped digit, and two characters the wrong way round.
        "07AAAAA0000A1Z6, false",
        "06AAAAA0001A1Z6, false",
        "06AAAAA0000AZ16, false",
        // Not in the form at all.
        "06aaaaa0000a1z6, false",
        "06AAAAA0000A1Z, false",
        "06AAAAA0000A1Z66, false",
    )
    @Verifies("REQ-PLAT-022")
    fun `a GSTIN is its form and its check character`(
        text: String,
        valid: Boolean,
    ) {
        BusinessDetails.isGstin(text) shouldBe valid
    }
}
