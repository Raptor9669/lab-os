package com.labos.labconnect.agent.analyzers

import com.labos.testkit.Verifies
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.EnabledOnOs
import org.junit.jupiter.api.condition.OS
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import java.security.GeneralSecurityException
import java.time.Clock
import java.util.UUID
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.name

@Verifies("REQ-INST-013")
internal class OfflineBufferTest {
    @TempDir
    lateinit var directory: Path

    private val files by lazy { BufferFiles(directory) }

    private fun <T> buffer(
        protection: KeyProtection = OwnerOnlyProtection,
        use: (OfflineBuffer) -> T,
    ): T = OfflineBuffer.open(files, protection, Clock.systemUTC()).use(use)

    @Test
    fun `messages survive a restart in the order they came, and nothing of them can be read on the disk`() {
        val ids = List(3) { UUID.randomUUID() }
        buffer { ids.forEach { id -> it.add(id, "$SECRET for $id".toByteArray()) } }

        directory.listDirectoryEntries().forEach { Files.readAllBytes(it).decodeToString().contains(SECRET) shouldBe false }
        buffer {
            val pending = it.pending().map { kept -> kept.id to kept.content.decodeToString() }
            pending shouldContainExactly ids.map { id -> id to "$SECRET for $id" }
            it.remove(ids[0])
            it.refuse(ids[1], "Not this device's")
        }
        buffer {
            it.pending().map(Buffered::id) shouldContainExactly listOf(ids[2])
            it.refused() shouldContainExactly listOf(Refused(ids[1], "Not this device's", null))
            it.refused().single().content?.decodeToString() shouldBe "$SECRET for ${ids[1]}"
        }
    }

    @Test
    fun `three days of a busy lab's results are kept and come back`() {
        // 72 hours is the plan's least (plan §6.6); 5 analyzers with 500 samples a day each is a busy lab.
        val message = ByteArray(2_000) { (it % 97).toByte() }
        val count = 5 * 500 * 3
        buffer { kept -> repeat(count) { kept.add(UUID.randomUUID(), message) } }
        buffer { it.pending().size shouldBe count }
    }

    @Test
    fun `a buffer this PC can't open is moved aside whole, and a new one starts`() {
        val id = UUID.randomUUID()
        buffer { it.add(id, SECRET.toByteArray()) }

        buffer(OtherPc) { it.pending().shouldBeEmpty() }
        shouldThrow<GeneralSecurityException> { OfflineBuffer.existing(files, OwnerOnlyProtection) }
        val aside = aside().single()
        aside.listDirectoryEntries().map { it.name }.toSet() shouldBe setOf("buffer.db", "buffer.key")
        OfflineBuffer.open(BufferFiles(aside), OwnerOnlyProtection, Clock.systemUTC()).use { it.pending().single().id shouldBe id }
    }

    @Test
    fun `so is one whose key is gone, and one that is damaged`() {
        buffer { it.add(UUID.randomUUID(), SECRET.toByteArray()) }
        Files.delete(files.key)
        buffer { it.pending().shouldBeEmpty() }
        aside().size shouldBe 1

        Files.write(files.database, ByteArray(8_192) { 7 })
        Thread.sleep(2)
        buffer { it.pending().shouldBeEmpty() }
        aside().size shouldBe 2
    }

    @Test
    fun `a value is replaced and taken away`() {
        buffer {
            it.keep("order-cache", "one".toByteArray())
            it.keep("order-cache", "two".toByteArray())
        }
        buffer {
            it.value("order-cache")?.decodeToString() shouldBe "two"
            it.keep("order-cache", null)
            it.value("order-cache") shouldBe null
        }
    }

    @Test
    @EnabledOnOs(OS.WINDOWS)
    fun `on Windows the key is kept by DPAPI, not as it is`() {
        val key = "a key".toByteArray()
        val kept = WindowsDataProtection.protect(key)
        kept.toList() shouldNotBe key.toList()
        WindowsDataProtection.unprotect(kept).toList() shouldBe key.toList()
    }

    private fun aside() = directory.listDirectoryEntries("buffer-unreadable-*")

    /** As another PC's DPAPI refuses this one's key. */
    private object OtherPc : KeyProtection {
        override fun protect(key: ByteArray): ByteArray = key.reversedArray()

        override fun unprotect(kept: ByteArray): ByteArray =
            if (kept.first() == 0x08.toByte()) throw GeneralSecurityException("Not this PC's key") else kept.reversedArray()
    }

    private companion object {
        const val SECRET = "INVENTED-SAMPLE-2612150001"
    }
}
