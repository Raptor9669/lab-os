package com.labos.catalog.internal.app

import com.labos.catalog.internal.db.BaseTestRepository
import com.labos.catalog.internal.files.CatalogueCsv
import com.labos.catalog.internal.files.CsvRead
import com.labos.platform.atUtc
import com.labos.platform.nowMicros
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.SmartInitializingSingleton
import org.springframework.stereotype.Component
import org.springframework.transaction.support.TransactionTemplate
import java.time.Clock

/**
 * Imports the India base catalogue into this cell's database at start-up, before the server takes
 * requests (REQ-CATL-001).
 *
 * The server stops if a row of the catalogue is invalid, if its copy of a published base test
 * differs from the one imported earlier, or if a base test imported earlier is missing from it.
 */
@Component
internal class BaseCatalogueImport(
    private val properties: CatalogProperties,
    private val baseTests: BaseTestRepository,
    private val transactions: TransactionTemplate,
    private val clock: Clock,
) : SmartInitializingSingleton {
    override fun afterSingletonsInstantiated() {
        val catalogue =
            when (val read = properties.baseCatalogue.inputStream.reader().use(CatalogueCsv::readBaseCatalogue)) {
                is CsvRead.Rows -> {
                    read.rows
                }

                is CsvRead.Invalid -> {
                    error(
                        "The base catalogue ${properties.baseCatalogue} is invalid: " +
                            read.errors.joinToString { "${it.field} ${it.code}" },
                    )
                }
            }
        transactions.executeWithoutResult {
            val before = baseTests.importedHashes()
            val now = clock.nowMicros().atUtc()
            catalogue.filter { it.code !in before }.forEach { baseTests.insertIfAbsent(it, now) }

            val imported = baseTests.importedHashes()
            val mistakes =
                catalogue.filter { imported[it.code] != it.contentHash() }.map { "${it.code} differs from the one published" } +
                    (
                        imported.keys -
                            catalogue.map {
                                it.code
                            }.toSet()
                    ).sorted().map { "$it was published but is missing from the catalogue" }
            check(mistakes.isEmpty()) {
                "A published base test never changes; add one with a new code instead:\n" + mistakes.joinToString("\n")
            }
            val added = catalogue.count { it.code !in before }
            if (added > 0) log.info("Imported {} new base test(s)", added)
        }
    }

    private companion object {
        val log = LoggerFactory.getLogger(BaseCatalogueImport::class.java)
    }
}
