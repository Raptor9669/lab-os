package com.labos.platform.internal.security

import com.labos.platform.TenantId
import com.labos.platform.UserId
import com.labos.platform.internal.app.StaffIdentity
import com.labos.platform.internal.app.TenantMembership
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.springframework.security.oauth2.core.oidc.OidcIdToken
import org.springframework.security.oauth2.core.oidc.user.DefaultOidcUser
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.ObjectInputStream
import java.io.ObjectOutputStream
import java.time.Instant

class StaffPrincipalTest {
    private val membership = TenantMembership(TenantId.new(), "Demo Diagnostics", UserId.new(), "Staff One")

    @Test
    fun `the principal survives the session store's serialization`() {
        val staff = StaffIdentity("kc-1", listOf(membership), current = membership, signedInAt = Instant.parse("2026-12-14T03:00:00Z"))
        val principal = StaffOidcUser(oidcUser(mapOf("organization" to listOf("demo"))), staff)

        val restored = deserialize(serialize(principal)) as StaffOidcUser

        restored.staff shouldBe staff
        restored.subject shouldBe "kc-1"
        restored.idToken.tokenValue shouldBe "token"
    }

    @Test
    fun `organizations come as a list of aliases or as a map keyed by alias`() {
        StaffOidcUserService.organizationsOf(oidcUser(mapOf("organization" to listOf("lab-a", "lab-b")))) shouldBe setOf("lab-a", "lab-b")
        StaffOidcUserService.organizationsOf(oidcUser(mapOf("organization" to mapOf("lab-a" to mapOf("id" to "1"))))) shouldBe
            setOf("lab-a")
        StaffOidcUserService.organizationsOf(oidcUser(mapOf("organization" to "lab-a"))) shouldBe setOf("lab-a")
        StaffOidcUserService.organizationsOf(oidcUser(emptyMap())).shouldBeEmpty()
    }

    private fun oidcUser(claims: Map<String, Any>): DefaultOidcUser {
        val issuedAt = Instant.parse("2026-12-14T03:00:00Z")
        return DefaultOidcUser(emptyList(), OidcIdToken("token", issuedAt, issuedAt.plusSeconds(60), claims + ("sub" to "kc-1")))
    }

    private fun serialize(value: Any): ByteArray =
        ByteArrayOutputStream().also {
            ObjectOutputStream(it).use { out -> out.writeObject(value) }
        }.toByteArray()

    private fun deserialize(bytes: ByteArray): Any = ObjectInputStream(ByteArrayInputStream(bytes)).use { it.readObject() }
}
