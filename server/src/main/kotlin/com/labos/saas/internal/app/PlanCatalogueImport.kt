package com.labos.saas.internal.app

import com.labos.platform.atUtc
import com.labos.platform.nowMicros
import com.labos.saas.internal.db.PlanRepository
import com.labos.saas.internal.domain.PlanCatalogue
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.SmartInitializingSingleton
import org.springframework.stereotype.Component
import org.springframework.transaction.support.TransactionTemplate
import java.time.Clock

/**
 * Imports the plan catalogue into this cell's database at start-up, before the server takes
 * requests, so every subscription refers to a stored version.
 *
 * A published version never changes. The server stops if the catalogue's copy of a version
 * differs from the one imported earlier, or if a version imported earlier is missing from it.
 */
@Component
internal class PlanCatalogueImport(
    private val catalogue: PlanCatalogue,
    private val plans: PlanRepository,
    private val transactions: TransactionTemplate,
    private val clock: Clock,
) : SmartInitializingSingleton {
    override fun afterSingletonsInstantiated() {
        transactions.executeWithoutResult {
            val before = plans.importedHashes()
            val now = clock.nowMicros().atUtc()
            catalogue.versions.filter { (it.plan to it.version) !in before }.forEach { plans.insertIfAbsent(it, now) }

            val imported = plans.importedHashes()
            val mistakes =
                catalogue.versions.mapNotNull { version ->
                    val hash = imported[version.plan to version.version]
                    if (hash == version.contentHash()) null else "${version.plan} version ${version.version} differs from the one published"
                } +
                    (imported.keys - catalogue.versions.map { it.plan to it.version }.toSet()).map { (plan, version) ->
                        "$plan version $version was published but is missing from the catalogue"
                    }
            check(mistakes.isEmpty()) {
                "A published plan version never changes; add a new version instead:\n" + mistakes.joinToString("\n")
            }
            val added = catalogue.versions.count { (it.plan to it.version) !in before }
            if (added > 0) log.info("Imported {} new plan version(s)", added)
        }
    }

    private companion object {
        val log = LoggerFactory.getLogger(PlanCatalogueImport::class.java)
    }
}
