package com.labos.platform.internal.rulepacks

import com.labos.platform.atUtc
import com.labos.platform.internal.db.RulePackRepository
import com.labos.platform.nowMicros
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.SmartInitializingSingleton
import org.springframework.stereotype.Component
import org.springframework.transaction.support.TransactionTemplate
import java.time.Clock

/**
 * Imports the rule-packs into this cell's database at start-up, before the server takes requests
 * (implementation guide §5.7, ADR-045), so every deployment records the versions it brought.
 *
 * A published version never changes. The server stops if a file's copy of a version differs from
 * the one imported earlier, or if a version imported earlier is missing from the files.
 */
@Component
internal class RulePackImport(
    private val catalogue: RulePackCatalogue,
    private val packs: RulePackRepository,
    private val transactions: TransactionTemplate,
    private val clock: Clock,
) : SmartInitializingSingleton {
    override fun afterSingletonsInstantiated() {
        transactions.executeWithoutResult {
            val before = packs.importedHashes()
            val now = clock.nowMicros().atUtc()
            val added = catalogue.versions.filter { it.key !in before }
            added.forEach { packs.insertIfAbsent(it, now) }

            val imported = packs.importedHashes()
            val mistakes =
                catalogue.versions.filter { imported[it.key] != it.contentHash() }.map { "${it.key} differs from the one published" } +
                    (
                        imported.keys -
                            catalogue.versions.map {
                                it.key
                            }.toSet()
                    ).sorted().map { "$it was published but is missing from the files" }
            check(mistakes.isEmpty()) {
                "A published rule-pack version never changes; add a new version instead:\n" + mistakes.joinToString("\n")
            }
            if (added.isNotEmpty()) log.info("Imported {} new rule-pack version(s)", added.size)
        }
    }

    private companion object {
        val log = LoggerFactory.getLogger(RulePackImport::class.java)
    }
}
