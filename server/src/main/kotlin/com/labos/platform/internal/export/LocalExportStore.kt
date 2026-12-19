package com.labos.platform.internal.export

import com.labos.platform.ExportStore
import com.labos.platform.TenantContext
import org.springframework.boot.context.properties.ConfigurationProperties
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import java.nio.file.StandardCopyOption

/**
 * Exports in a local folder, one folder per tenant, for development and tests (ADR-091). Production
 * uses an S3 bucket encrypted with the tenant's key, added with the AWS infrastructure (guide §15.3).
 */
internal class LocalExportStore(
    private val directory: Path,
) : ExportStore {
    override fun put(
        name: String,
        source: Path,
    ): Long {
        val path = pathOf(name)
        Files.createDirectories(path.parent)
        Files.move(source, path, StandardCopyOption.ATOMIC_MOVE)
        return Files.size(path)
    }

    override fun open(name: String): InputStream? =
        try {
            Files.newInputStream(pathOf(name))
        } catch (_: NoSuchFileException) {
            null
        }

    override fun delete(name: String) {
        Files.deleteIfExists(pathOf(name))
    }

    private fun pathOf(name: String): Path {
        require(NAME.matches(name)) { "Not an export's name: $name" }
        return directory.resolve(TenantContext.current().value.toString()).resolve(name)
    }

    private companion object {
        val NAME = Regex("^[A-Za-z0-9][A-Za-z0-9._-]{0,127}$")
    }
}

/** Where exports wait to be downloaded (ADR-091), under `labos.platform.exports`. */
@ConfigurationProperties("labos.platform.exports")
data class ExportStoreProperties(
    /** Deliberately without a default: production must name its exports store. */
    val store: Store,
) {
    data class Store(
        val type: StoreType,
        /** For [StoreType.FILESYSTEM]: the folder exports are kept in. */
        val directory: Path? = null,
    ) {
        init {
            require(type != StoreType.FILESYSTEM || directory != null) {
                "labos.platform.exports.store.directory is required for the filesystem store"
            }
        }
    }

    enum class StoreType {
        /** A local folder, for development and tests only. */
        FILESYSTEM,
    }
}

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(ExportStoreProperties::class)
internal class ExportStoreConfiguration {
    @Bean
    fun exportStore(properties: ExportStoreProperties): ExportStore =
        when (properties.store.type) {
            ExportStoreProperties.StoreType.FILESYSTEM -> LocalExportStore(requireNotNull(properties.store.directory))
        }
}
