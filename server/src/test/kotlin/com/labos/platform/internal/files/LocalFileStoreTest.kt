package com.labos.platform.internal.files

import com.labos.platform.FileKind
import com.labos.platform.StoredFile
import com.labos.platform.StoredFileConflict
import com.labos.platform.TenantContext
import com.labos.platform.TenantId
import com.labos.testkit.Verifies
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant
import java.util.UUID

/** The local write-once store that stands in for S3 Object Lock in development and tests (ADR-048). */
@Verifies("REQ-PLAT-025")
internal class LocalFileStoreTest {
    @TempDir
    lateinit var directory: Path

    private val store by lazy { LocalFileStore(directory) }
    private val tenant = TenantId(UUID.randomUUID())
    private val reports = FileKind("reports")
    private val until = Instant.parse("2036-12-16T00:00:00Z")

    @Test
    fun `a stored file is the current lab's, is never changed, and is read back only for that lab`() {
        val file = TenantContext.runAs(tenant) { store.store(reports, "a.pdf", byteArrayOf(1, 2, 3), until) }

        file.key shouldBe "${tenant.value}/reports/a.pdf"
        TenantContext.runAs(tenant) { store.read(file) } shouldBe byteArrayOf(1, 2, 3)
        TenantContext.runAs(tenant) { store.store(reports, "a.pdf", byteArrayOf(1, 2, 3), until) } shouldBe file
        shouldThrow<StoredFileConflict> { TenantContext.runAs(tenant) { store.store(reports, "a.pdf", byteArrayOf(9), until) } }
        TenantContext.runAs(tenant) { store.read(file) } shouldBe byteArrayOf(1, 2, 3)
        Files.isWritable(directory.resolve(file.key)) shouldBe false

        shouldThrow<IllegalStateException> { TenantContext.runAs(TenantId(UUID.randomUUID())) { store.read(file) } }
        Files.list(directory.resolve("${tenant.value}/reports")).use { it.count() } shouldBe 1
    }

    @Test
    fun `a key never leads outside the store`() {
        shouldThrow<IllegalArgumentException> { StoredFile("${tenant.value}/reports/../../x") }
        shouldThrow<IllegalArgumentException> { TenantContext.runAs(tenant) { store.store(reports, "../x.pdf", byteArrayOf(1), until) } }
        shouldThrow<IllegalArgumentException> { FileKind("Reports") }
    }
}
