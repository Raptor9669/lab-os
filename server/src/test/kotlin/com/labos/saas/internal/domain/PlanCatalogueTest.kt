package com.labos.saas.internal.domain

import com.labos.platform.EntitlementSet
import com.labos.platform.FeatureDefinition
import com.labos.platform.LimitDefinition
import com.labos.testkit.Verifies
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.kotest.matchers.string.shouldContain
import org.junit.jupiter.api.Test
import java.time.LocalDate

@Verifies("REQ-SAAS-001")
class PlanCatalogueTest {
    private val declared =
        DeclaredEntitlements(
            listOf(
                EntitlementSet("alpha", features = listOf(FeatureDefinition("alpha.reports", "Reports"))),
                EntitlementSet("beta", limits = listOf(LimitDefinition("beta.seats", "Seats"))),
            ),
        )

    @Test
    fun `a valid catalogue gives each plan's latest version`() {
        val catalogue =
            PlanCatalogue(listOf(version("basic", 1, tier = 1), version("basic", 2, tier = 1), version("plus", 1, tier = 2)), declared)

        catalogue.latest("basic").version shouldBe 2
        catalogue.version("basic", 1).version shouldBe 1
        catalogue.plans shouldBe setOf("basic", "plus")
        shouldThrow<UnknownPlan> { catalogue.latest("gold") }
    }

    @Test
    fun `a plan may name only declared features and limits`() {
        val refused =
            shouldThrow<IllegalStateException> {
                PlanCatalogue(
                    listOf(
                        version(
                            "basic",
                            1,
                            features = setOf("alpha.reports", "alpha.typo"),
                            limits =
                                seats(3) + ("beta.typo" to 1L),
                        ),
                    ),
                    declared,
                )
            }
        refused.message shouldContain "basic version 1 names the undeclared feature alpha.typo"
        refused.message shouldContain "basic version 1 names the undeclared limit beta.typo"
    }

    @Test
    fun `the latest version of every plan sets every declared limit, though older ones need not`() {
        PlanCatalogue(listOf(version("basic", 1, limits = emptyMap()), version("basic", 2)), declared)

        val refused = shouldThrow<IllegalStateException> { PlanCatalogue(listOf(version("basic", 1, limits = emptyMap())), declared) }
        refused.message shouldContain "basic version 1, the latest, doesn't set the limit beta.seats"
    }

    @Test
    fun `each plan has one tier of its own, and each version appears once`() {
        val sharedTier =
            shouldThrow<IllegalStateException> {
                PlanCatalogue(listOf(version("basic", 1, tier = 1), version("plus", 1, tier = 1)), declared)
            }
        sharedTier.message shouldContain "[basic, plus] share tier 1"

        val changedTier =
            shouldThrow<IllegalStateException> {
                PlanCatalogue(listOf(version("basic", 1, tier = 1), version("basic", 2, tier = 2)), declared)
            }
        changedTier.message shouldContain "basic's versions have different tiers"

        val repeated = shouldThrow<IllegalStateException> { PlanCatalogue(listOf(version("basic", 1), version("basic", 1)), declared) }
        repeated.message shouldContain "basic version 1 appears more than once"
    }

    @Test
    fun `a limit the version leaves out is zero, and unlimited is no limit at all`() {
        version("basic", 1, limits = emptyMap()).limitOf("beta.seats") shouldBe 0L
        version("basic", 1, limits = mapOf("beta.seats" to null)).limitOf("beta.seats") shouldBe null
        version("basic", 1, limits = seats(3)).limitOf("beta.seats") shouldBe 3L
    }

    @Test
    fun `the content hash changes with any content, but not with the order things are listed in`() {
        val original = version("basic", 1, features = setOf("alpha.reports", "alpha.other"))
        original.contentHash() shouldBe version("basic", 1, features = setOf("alpha.other", "alpha.reports")).contentHash()
        original.contentHash() shouldNotBe original.copy(limits = seats(4)).contentHash()
        original.contentHash() shouldNotBe original.copy(features = setOf("alpha.reports")).contentHash()
        original.contentHash() shouldNotBe original.copy(tier = 2).contentHash()
        original.contentHash() shouldNotBe original.copy(publishedOn = original.publishedOn.plusDays(1)).contentHash()
    }

    @Test
    fun `a feature or limit no module declares is a programming error`() {
        shouldThrow<IllegalArgumentException> { declared.requireFeature("alpha.unknown") }
        shouldThrow<IllegalArgumentException> { declared.requireLimit("beta.unknown") }
        shouldThrow<IllegalStateException> {
            DeclaredEntitlements(
                listOf(
                    EntitlementSet("alpha", features = listOf(FeatureDefinition("alpha.reports", "Reports"))),
                    EntitlementSet("alpha", features = listOf(FeatureDefinition("alpha.reports", "Again"))),
                ),
            )
        }
    }

    private fun seats(value: Long?): Map<String, Long?> = mapOf("beta.seats" to value)

    private fun version(
        plan: String,
        version: Int,
        tier: Int = 1,
        features: Set<String> = setOf("alpha.reports"),
        limits: Map<String, Long?> = seats(3),
    ) = PlanVersion(plan, version, tier, LocalDate.parse("2026-12-14"), features, limits)
}
