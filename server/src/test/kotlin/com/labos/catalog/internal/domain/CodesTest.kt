package com.labos.catalog.internal.domain

import com.labos.testkit.Verifies
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

@Verifies("REQ-CATL-001")
class CodesTest {
    @Test
    fun `a LOINC code's last digit checks the rest`() {
        listOf("718-7", "2345-7", "6690-2", "17861-6", "30341-2").forEach { Codes.isLoinc(it) shouldBe true }
        listOf("718-6", "2345-0", "718", "718-77", "A718-7", "12345678-1", "").forEach { Codes.isLoinc(it) shouldBe false }
    }

    @Test
    fun `a SNOMED CT concept ID ends in its Verhoeff check digit, in a concept partition`() {
        listOf("119297000", "119364003", "119361006", "122575003").forEach { Codes.isSnomedConcept(it) shouldBe true }
        // A wrong check digit, a description's partition (01), too short, and not digits.
        listOf("119297001", "119297010", "12345", "11929700X").forEach { Codes.isSnomedConcept(it) shouldBe false }
    }
}
