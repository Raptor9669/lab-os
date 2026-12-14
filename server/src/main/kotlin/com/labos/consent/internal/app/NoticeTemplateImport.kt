package com.labos.consent.internal.app

import com.labos.consent.internal.db.NoticeTemplateRepository
import com.labos.consent.internal.files.NoticeTemplateFile
import com.labos.platform.atUtc
import com.labos.platform.nowMicros
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.SmartInitializingSingleton
import org.springframework.core.io.ResourceLoader
import org.springframework.core.io.support.ResourcePatternUtils
import org.springframework.stereotype.Component
import org.springframework.transaction.support.TransactionTemplate
import java.time.Clock

/**
 * Imports the notice templates into this cell's database at start-up, before the server takes
 * requests (REQ-CONS-001).
 *
 * The server stops if a template is invalid, if a published template version differs from the one
 * imported earlier, or if one imported earlier is missing.
 */
@Component
internal class NoticeTemplateImport(
    private val properties: ConsentProperties,
    private val resourceLoader: ResourceLoader,
    private val templates: NoticeTemplateRepository,
    private val transactions: TransactionTemplate,
    private val clock: Clock,
) : SmartInitializingSingleton {
    override fun afterSingletonsInstantiated() {
        val resources = ResourcePatternUtils.getResourcePatternResolver(resourceLoader).getResources(properties.noticeTemplates)
        val files = NoticeTemplateFile.readAll(resources.toList())
        transactions.executeWithoutResult {
            val now = clock.nowMicros().atUtc()
            val added = files.count { templates.insertIfAbsent(it, now) }

            val imported = templates.all().associateBy { "${it.id} v${it.version}" }
            val inFiles = files.associateBy { "${it.id} v${it.version}" }
            val mistakes =
                inFiles.filter { (key, template) -> imported[key] != template }.keys.map { "$it differs from the one published" } +
                    (imported.keys - inFiles.keys).sorted().map { "$it was published but its file is missing" }
            check(mistakes.isEmpty()) {
                "A published notice template never changes; add a version instead:\n" + mistakes.joinToString("\n")
            }
            if (added > 0) log.info("Imported {} new notice template version(s)", added)
        }
    }

    private companion object {
        val log = LoggerFactory.getLogger(NoticeTemplateImport::class.java)
    }
}
