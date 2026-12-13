package com.labos.platform

import com.labos.testkit.Verifies
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class ContextTest {
    private val tenantA = TenantId.new()
    private val tenantB = TenantId.new()

    @Test
    @Verifies("REQ-PLAT-002")
    fun `the tenant exists only inside runAs`() {
        TenantContext.currentOrNull().shouldBeNull()
        shouldThrow<NoTenantContext> { TenantContext.current() }

        TenantContext.runAs(tenantA) { TenantContext.current() } shouldBe tenantA
        TenantContext.currentOrNull().shouldBeNull()
    }

    @Test
    @Verifies("REQ-PLAT-002")
    fun `code running for one tenant cannot switch to another`() {
        shouldThrow<IllegalStateException> {
            TenantContext.runAs(tenantA) { TenantContext.runAs(tenantB) { } }
        }
        TenantContext.runAs(tenantA) { TenantContext.runAs(tenantA) { TenantContext.current() } } shouldBe tenantA
    }

    @Test
    fun `the tenant does not leak to other threads`() {
        var seenByOtherThread: TenantId? = tenantB
        TenantContext.runAs(tenantA) {
            Thread.ofVirtual().start { seenByOtherThread = TenantContext.currentOrNull() }.join()
        }

        seenByOtherThread.shouldBeNull()
    }

    @Test
    fun `an actor other than the system needs an ID`() {
        shouldThrow<IllegalArgumentException> { Actor(ActorType.USER, id = null) }
        Actor.SYSTEM.userId.shouldBeNull()
        Actor.user(UserId(Ids.new())).type shouldBe ActorType.USER
    }

    @Test
    fun `audit entries reject clinical-looking detail and malformed names`() {
        shouldThrow<IllegalArgumentException> {
            AuditEntry("identity.patient.registered", "identity.patient", null, Purpose.CARE, mapOf("result" to listOf(1, 2)))
        }
        shouldThrow<IllegalArgumentException> { AuditEntry("registered", "identity.patient", null, Purpose.CARE) }
        shouldThrow<IllegalArgumentException> { AuditEntry("identity.patient.registered", "patient", null, Purpose.CARE) }

        AuditEntry(
            "identity.patient.registered",
            "identity.patient",
            Ids.new(),
            Purpose.CARE,
            mapOf("patientId" to Ids.new(), "count" to 2, "matched" to true, "role" to StandardRole.FRONT_DESK, "none" to null),
        ).action shouldBe "identity.patient.registered"
    }

    @Test
    fun `problem codes are stable upper snake case with a module prefix`() {
        shouldThrow<IllegalArgumentException> { BusinessRuleViolation("cash-limit", "Too much cash") }
        BusinessRuleViolation("BILLING_CASH_LIMIT", "Too much cash").i18nKey shouldBe "errors.BILLING_CASH_LIMIT"
        ResourceNotFound("patient").httpStatus shouldBe 404
    }
}
