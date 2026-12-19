package com.labos.quality.internal

import com.labos.platform.ExportArchive
import com.labos.platform.FileStore
import com.labos.platform.StoredFile
import com.labos.platform.TenantExportPart
import com.labos.platform.storedFile
import com.labos.quality.internal.db.jooq.Tables.ACCREDITATION
import org.jooq.DSLContext
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration

/** Quality's share of the tenant export (ADR-091): its tables, and each accreditation symbol the lab uploaded. */
internal class QualityExportPart(
    private val dsl: DSLContext,
    private val files: FileStore,
) : TenantExportPart(module = "quality", schema = "quality") {
    override fun write(archive: ExportArchive) {
        dsl
            .select(ACCREDITATION.SYMBOL_FILE)
            .from(ACCREDITATION)
            .where(ACCREDITATION.SYMBOL_FILE.isNotNull)
            .orderBy(ACCREDITATION.SYMBOL_FILE)
            .fetch()
            .forEach { archive.storedFile(files, StoredFile(it.value1())) }
    }
}

@Configuration(proxyBeanMethods = false)
internal class QualityExportConfiguration {
    @Bean
    fun qualityExportPart(
        dsl: DSLContext,
        files: FileStore,
    ): TenantExportPart = QualityExportPart(dsl, files)
}
