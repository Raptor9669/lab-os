package com.labos.platform.internal.audit

import com.labos.testkit.Verifies
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.kotest.matchers.string.shouldContain
import org.junit.jupiter.api.Test
import tools.jackson.databind.json.JsonMapper
import java.security.MessageDigest
import java.time.Instant
import java.util.UUID

@Verifies("REQ-PLAT-005")
class AuditHashingTest {
    private val hashing = AuditHashing(JsonMapper())

    private val event =
        SealedEventContent(
            id = UUID.fromString("019b1a00-0000-7000-8000-000000000001"),
            tenantId = UUID.fromString("019b1a00-0000-7000-8000-0000000000aa"),
            seq = 7,
            occurredAt = Instant.parse("2026-12-14T04:30:00.123456Z"),
            actorType = "user",
            actorId = UUID.fromString("019b1a00-0000-7000-8000-0000000000bb"),
            purpose = "care",
            action = "identity.patient.registered",
            entityType = "identity.patient",
            entityId = UUID.fromString("019b1a00-0000-7000-8000-0000000000cc"),
            siteId = null,
            deviceId = null,
            detailJson = """{"zeta": 2, "alpha": "sha256:ab", "flag": true}""",
        )

    @Test
    fun `canonical JSON sorts keys, keeps nulls and fixes timestamp precision`() {
        val expected =
            """{"action":"identity.patient.registered","actorId":"019b1a00-0000-7000-8000-0000000000bb",""" +
                """"actorType":"user","detail":{"alpha":"sha256:ab","flag":true,"zeta":2},"deviceId":null,""" +
                """"entityId":"019b1a00-0000-7000-8000-0000000000cc","entityType":"identity.patient",""" +
                """"id":"019b1a00-0000-7000-8000-000000000001","occurredAt":"2026-12-14T04:30:00.123456Z",""" +
                """"purpose":"care","seq":7,"siteId":null,"tenantId":"019b1a00-0000-7000-8000-0000000000aa"}"""

        String(hashing.canonicalJson(event), Charsets.UTF_8) shouldBe expected
    }

    @Test
    fun `whole seconds still get six fractional digits`() {
        val canonical = String(hashing.canonicalJson(event.copy(occurredAt = Instant.parse("2026-12-14T04:30:00Z"))), Charsets.UTF_8)

        canonical shouldContain """"occurredAt":"2026-12-14T04:30:00.000000Z""""
    }

    @Test
    fun `the hash covers the previous hash and the canonical content`() {
        val previous = ByteArray(32) { it.toByte() }
        val expected =
            MessageDigest.getInstance("SHA-256").run {
                update(previous)
                update(hashing.canonicalJson(event))
                digest()
            }

        hashing.chainHash(previous, event).contentEquals(expected) shouldBe true
    }

    @Test
    fun `the first event of a chain has no previous hash`() {
        val expected = MessageDigest.getInstance("SHA-256").digest(hashing.canonicalJson(event))

        hashing.chainHash(null, event).contentEquals(expected) shouldBe true
    }

    @Test
    fun `any change to the content, the sequence or the link changes the hash`() {
        val original = hashing.chainHash(null, event)

        hashing.chainHash(null, event.copy(detailJson = """{"alpha":"sha256:ac","flag":true,"zeta":2}""")).toList() shouldNotBe
            original.toList()
        hashing.chainHash(null, event.copy(seq = 8)).toList() shouldNotBe original.toList()
        hashing.chainHash(ByteArray(32), event).toList() shouldNotBe original.toList()
    }

    @Test
    fun `key order and whitespace in the stored detail don't change the hash`() {
        val reordered = event.copy(detailJson = """{ "flag" : true , "alpha":"sha256:ab","zeta":2 }""")

        hashing.chainHash(null, reordered).toList() shouldBe hashing.chainHash(null, event).toList()
    }
}
