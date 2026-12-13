package com.labos.saas

import com.labos.saas.internal.catalogue.PlanCatalogueFile
import com.labos.testkit.Verifies
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldNotBeEmpty
import org.junit.jupiter.api.Test
import org.springframework.core.io.ClassPathResource
import java.io.File

/**
 * No product code checks a plan's name (ADR-008): a quoted plan code in the server's own code is
 * almost always such a check. The staff web has the same rule in its lint configuration.
 */
@Verifies("REQ-SAAS-002")
class PlanNamesTest {
    @Test
    fun `the server's code never names a plan`() {
        val plans = PlanCatalogueFile.read(ClassPathResource("saas/plans.yaml")).map { it.plan }.toSet()
        plans.shouldNotBeEmpty()
        val quotedPlan = Regex("\"(${plans.joinToString("|") { Regex.escape(it) }})\"")

        val offenders =
            File(MAIN_SOURCES)
                .walk()
                .filter { it.isFile && it.extension == "kt" }
                .flatMap { file ->
                    file.readLines().mapIndexedNotNull {
                        index,
                        line,
                        ->
                        "${file.path}:${index + 1}".takeIf { quotedPlan.containsMatchIn(line) }
                    }
                }.toList()

        offenders.shouldBeEmpty()
    }

    private companion object {
        /** Gradle runs the tests in the server's project directory. */
        const val MAIN_SOURCES = "src/main/kotlin"
    }
}
