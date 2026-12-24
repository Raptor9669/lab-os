package com.labos.platform.internal.files

import com.labos.platform.FileKind
import com.labos.platform.FileStore
import com.labos.platform.StoredFile
import com.labos.platform.StoredFileConflict
import com.labos.platform.TenantContext
import org.springframework.boot.context.properties.ConfigurationProperties
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant

/**
 * Files in a local folder, never overwritten, for development and tests (ADR-048). It can't hold a
 * file until a date as Object Lock does; production uses S3 under Object Lock in compliance mode,
 * added with the AWS infrastructure (guide §15.3), and this stands in for it as the audit anchors'
 * local store does.
 */
internal class LocalFileStore(
    private val directory: Path,
) : FileStore {
    override fun store(
        kind: FileKind,
        name: String,
        content: ByteArray,
        retainUntil: Instant,
    ): StoredFile {
        val file = StoredFile.of(TenantContext.current(), kind, name)
        val path = pathOf(file)
        Files.createDirectories(path.parent)
        // Written whole, then linked in under its name, which fails if the name is taken: a reader
        // never sees half a file, and a file is never replaced, as a rename would replace it.
        val written = Files.createTempFile(path.parent, ".$name", ".tmp")
        try {
            Files.write(written, content)
            written.toFile().setReadOnly()
            Files.createLink(path, written)
        } catch (_: FileAlreadyExistsException) {
            if (!Files.readAllBytes(path).contentEquals(content)) throw StoredFileConflict(file)
        } finally {
            Files.deleteIfExists(written)
        }
        return file
    }

    override fun read(file: StoredFile): ByteArray {
        check(file.tenantId == TenantContext.current()) { "A file is read only for its own tenant" }
        return Files.readAllBytes(pathOf(file))
    }

    override fun delete(file: StoredFile) {
        check(file.tenantId == TenantContext.current()) { "A file is deleted only for its own tenant" }
        Files.deleteIfExists(pathOf(file))
    }

    private fun pathOf(file: StoredFile): Path {
        val path = directory.resolve(file.key).normalize()
        require(path.startsWith(directory.normalize())) { "A file's key stays inside the store" }
        return path
    }
}

/** Where files are stored (ADR-048), under `labos.platform.files`. */
@ConfigurationProperties("labos.platform.files")
data class FileStoreProperties(
    /**
     * Deliberately without a default: production must name its write-once store, and starting
     * without one fails.
     */
    val store: Store,
) {
    data class Store(
        val type: StoreType,
        /** For [StoreType.FILESYSTEM]: the folder files are written to. */
        val directory: Path? = null,
    ) {
        init {
            require(type != StoreType.FILESYSTEM || directory != null) {
                "labos.platform.files.store.directory is required for the filesystem store"
            }
        }
    }

    enum class StoreType {
        /**
         * Local files that are never overwritten. For development and tests only: production uses
         * S3 under Object Lock (guide §15.3), added with the AWS infrastructure.
         */
        FILESYSTEM,
    }
}

@Configuration(proxyBeanMethods = false)
internal class FileStoreConfiguration {
    @Bean
    fun fileStore(properties: FileStoreProperties): FileStore =
        when (properties.store.type) {
            FileStoreProperties.StoreType.FILESYSTEM -> LocalFileStore(requireNotNull(properties.store.directory))
        }
}
