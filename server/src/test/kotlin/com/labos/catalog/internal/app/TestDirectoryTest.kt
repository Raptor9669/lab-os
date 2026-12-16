package com.labos.catalog.internal.app

import com.labos.catalog.RangeSex
import com.labos.catalog.TestId
import com.labos.catalog.TestVersionDetails
import com.labos.catalog.TestVersionId
import com.labos.catalog.Tests
import com.labos.test.IntegrationTest
import com.labos.test.TestCatalog
import com.labos.test.TestTenants
import com.labos.test.asSystem
import com.labos.testkit.Verifies
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.maps.shouldBeEmpty
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import java.math.BigDecimal
import java.util.UUID

/** The tests other modules can price and order: those with an active version (catalog's public API). */
@IntegrationTest
internal class TestDirectoryTest
    @Autowired
    constructor(
        private val tenants: TestTenants,
        private val catalog: TestCatalog,
        private val tests: Tests,
    ) {
        @Test
        @Verifies("REQ-CATL-004")
        fun `a test can be ordered once a version is approved, and at its newest approved version`() {
            val lab = tenants.create()
            val cbc = catalog.orderable(lab, "CBC", "Blood count")
            val abo = catalog.orderable(lab, "ABO")
            val esr = catalog.draft(lab, "ESR")
            catalog.approveNewVersion(lab, cbc, testVersion = 2, name = "Complete blood count")

            val orderable = lab.asSystem { tests.orderable() }

            orderable.map { it.code } shouldContainExactly listOf("ABO", "CBC")
            orderable[1].name shouldBe "Complete blood count"
            orderable[1].versionNumber shouldBe 2
            lab.asSystem { tests.orderable(listOf(TestId(cbc), TestId(esr), TestId(UUID.randomUUID()))) }.keys shouldContainExactly
                setOf(TestId(cbc))
            lab.asSystem { tests.orderable(emptyList()) }.shouldBeEmpty()
            tenants.create().asSystem { tests.orderable(listOf(TestId(abo))) }.shouldBeEmpty()
        }

        @Test
        @Verifies("REQ-CATL-004")
        fun `any version of a test says what it measures, for the modules that import and record its results`() {
            val lab = tenants.create()
            val cbc = catalog.orderable(lab, "CBC", "Blood count")
            val first = lab.asSystem { tests.orderable() }.single().versionId
            catalog.approveNewVersion(lab, cbc, testVersion = 2, name = "Complete blood count")
            val second = lab.asSystem { tests.orderable() }.single().versionId
            val unknown = TestVersionId(UUID.randomUUID())

            val versions = lab.asSystem { tests.versions(listOf(first, second, unknown)) }

            versions.keys shouldContainExactly setOf(first, second)
            versions.getValue(first).let { version ->
                version.testId shouldBe TestId(cbc)
                version.testCode shouldBe "CBC"
                version.name shouldBe "Blood count"
                version.method shouldBe null
                version.parameters shouldContainExactly
                    listOf(
                        TestVersionDetails.Parameter(
                            code = "HB",
                            name = "Haemoglobin",
                            unit = "g/dL",
                            decimals = 1,
                            ranges =
                                listOf(
                                    TestVersionDetails.Range(RangeSex.ANY, 0, null, BigDecimal("12"), BigDecimal("17"), "Placeholder"),
                                ),
                        ),
                    )
            }
            versions.getValue(second).name shouldBe "Complete blood count"
            lab.asSystem { tests.versions(emptyList()) }.shouldBeEmpty()
            tenants.create().asSystem { tests.versions(listOf(first)) }.shouldBeEmpty()
        }
    }
