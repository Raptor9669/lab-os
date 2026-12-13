package com.labos.saas.internal.catalogue

import com.labos.testkit.Verifies
import io.kotest.assertions.throwables.shouldThrowAny
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import org.junit.jupiter.api.Test
import org.springframework.core.io.ByteArrayResource
import org.springframework.core.io.ClassPathResource
import java.time.LocalDate

@Verifies("REQ-SAAS-001")
class PlanCatalogueFileTest {
    @Test
    fun `a plan's versions carry its tier, features and limits, with unlimited as none`() {
        val versions =
            read(
                """
                plans:
                  - code: basic
                    tier: 1
                    versions:
                      - version: 1
                        published: 2026-12-14
                        features: [alpha.reports]
                        limits:
                          beta.seats: 3
                          beta.rooms: unlimited
                """,
            )

        val version = versions.single()
        version.plan shouldBe "basic"
        version.tier shouldBe 1
        version.publishedOn shouldBe LocalDate.parse("2026-12-14")
        version.features shouldBe setOf("alpha.reports")
        version.limits shouldBe mapOf("beta.seats" to 3L, "beta.rooms" to null)
    }

    @Test
    fun `a limit is a whole number or unlimited, and nothing else`() {
        listOf("3.5", "lots", "-1").forEach { value ->
            shouldThrowAny { read(catalogueWithSeats(value)) }
        }
    }

    @Test
    fun `an unknown or missing key stops the server instead of being ignored`() {
        shouldThrowAny { read(catalogueWithSeats("3").replace("tier: 1", "tier: 1\n    price: 999")) }.message shouldContain "price"
        shouldThrowAny { read(catalogueWithSeats("3").replace("    tier: 1\n", "")) }
    }

    @Test
    fun `the shipped catalogue has the five plans, in tier order`() {
        PlanCatalogueFile
            .read(ClassPathResource("saas/plans.yaml"))
            .sortedBy { it.tier }
            .map { it.plan }
            .distinct() shouldContainExactly listOf("comply", "solo", "lab", "chain", "enterprise")
    }

    private fun read(yaml: String) = PlanCatalogueFile.read(ByteArrayResource(yaml.trimIndent().toByteArray()))

    private fun catalogueWithSeats(value: String) =
        """
        plans:
          - code: basic
            tier: 1
            versions:
              - version: 1
                published: 2026-12-14
                features: []
                limits:
                  beta.seats: $value
        """.trimIndent()
}
