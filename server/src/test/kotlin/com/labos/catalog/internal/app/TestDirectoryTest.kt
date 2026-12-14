package com.labos.catalog.internal.app

import com.labos.catalog.TestId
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
    }
