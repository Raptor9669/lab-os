package com.labos.platform.internal.policy

import com.labos.platform.Actor
import com.labos.platform.ActorContext
import com.labos.platform.ActorType
import com.labos.platform.DeviceId
import com.labos.platform.PermissionDefinition
import com.labos.platform.PermissionDenied
import com.labos.platform.Purpose
import com.labos.platform.SiteId
import com.labos.platform.StandardRole
import com.labos.platform.SupportGrant
import com.labos.platform.SupportScope
import com.labos.platform.TenantContext
import com.labos.test.IntegrationTest
import com.labos.test.TestDatabase
import com.labos.test.TestStaffMember
import com.labos.test.TestTenant
import com.labos.test.TestTenants
import com.labos.test.asAdmin
import com.labos.test.asSystem
import com.labos.testkit.Verifies
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.inspectors.forAll
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import java.time.Instant
import java.util.UUID

@IntegrationTest
@Verifies("REQ-SEC-005")
internal class PolicyTest
    @Autowired
    constructor(
        private val policy: PolicyService,
        private val tenants: TestTenants,
    ) {
        @Test
        fun `a grant for one site covers that site only, and a grant for every site covers any`() {
            val tenant = tenants.create()
            val elsewhere = SiteId.new()
            val atMainSite = tenants.addStaff(tenant, StandardRole.TECHNOLOGIST, site = tenant.siteId)
            val everywhere = tenants.addStaff(tenant, StandardRole.TECHNOLOGIST)

            tenant.asUser(atMainSite) {
                policy.allows("probe.record.validate", tenant.siteId) shouldBe true
                policy.allows("probe.record.validate", elsewhere) shouldBe false
                policy.allows("probe.record.validate") shouldBe true
            }
            tenant.asUser(everywhere) { policy.allows("probe.record.validate", elsewhere) shouldBe true }
        }

        @Test
        fun `a permission is used only for the purposes it allows`() {
            val tenant = tenants.create()

            tenant.asAdmin {
                policy.require("probe.record.export", Purpose.STATUTORY)
                shouldThrow<PermissionDenied> { policy.require("probe.record.export", Purpose.CARE) }
            }
        }

        @Test
        @Verifies("REQ-SAAS-009")
        fun `the system may act, support only views by its session at any site, and device actors may not yet`() {
            val tenant = tenants.create()

            tenant.asSystem { policy.require("probe.record.validate", Purpose.CARE) }
            val grant =
                SupportGrant(UUID.randomUUID(), UUID.randomUUID(), "Omkar Operator", SupportScope.READ_ONLY, Instant.now().plusSeconds(60))
            TenantContext.runAs(tenant.tenantId) {
                ActorContext.runAs(Actor.support(grant)) {
                    policy.require("probe.record.view", Purpose.CARE)
                    policy.allows("probe.record.view", SiteId(UUID.randomUUID())) shouldBe true
                    policy.allows("probe.record.validate") shouldBe false
                    policy.allows("probe.record.answer") shouldBe false
                }
                ActorContext.runAs(Actor.device(DeviceId(UUID.randomUUID()))) {
                    policy.allows("probe.record.view") shouldBe false
                }
            }
            shouldThrow<IllegalArgumentException> { Actor(ActorType.SUPPORT, UUID.randomUUID()) }
            shouldThrow<IllegalArgumentException> {
                PermissionDefinition("probe.record.create", setOf(Purpose.CARE), setOf(StandardRole.FRONT_DESK), support = true)
            }
        }

        @Test
        fun `a patient holds only the permissions marked for patients, which no member of staff holds`() {
            val tenant = tenants.create()

            TenantContext.runAs(tenant.tenantId) {
                ActorContext.runAs(Actor.patient(UUID.randomUUID())) {
                    policy.require("probe.record.answer", Purpose.STATUTORY)
                    policy.allows("probe.record.view") shouldBe false
                    shouldThrow<PermissionDenied> { policy.require("probe.record.export", Purpose.STATUTORY) }
                }
            }
            tenant.asAdmin { policy.allows("probe.record.answer") shouldBe false }
            shouldThrow<IllegalArgumentException> {
                PermissionDefinition("probe.record.mixed", setOf(Purpose.CARE), setOf(StandardRole.FRONT_DESK), patients = true)
            }
        }

        @Test
        @Verifies("REQ-PLAT-016")
        fun `an operator holds only the permissions marked for operators, in no lab, which no member of staff holds`() {
            val tenant = tenants.create()

            ActorContext.runAs(Actor.operator(UUID.randomUUID())) {
                policy.require("saas.lab.set-up", Purpose.SUPPORT)
                shouldThrow<PermissionDenied> { policy.require("saas.lab.set-up", Purpose.CARE) }
                TenantContext.runAs(tenant.tenantId) {
                    policy.allows("probe.record.view") shouldBe false
                    shouldThrow<PermissionDenied> { policy.require("probe.record.answer", Purpose.STATUTORY) }
                }
                val held = policy.permissionsOfCurrentActor()
                held shouldContain "saas.lab.view"
                held.forAll { checkNotNull(policy.definition(it)).operators shouldBe true }
            }
            tenant.asAdmin { policy.allows("saas.lab.set-up") shouldBe false }
            shouldThrow<IllegalArgumentException> {
                PermissionDefinition("probe.record.mixed", setOf(Purpose.SUPPORT), setOf(StandardRole.LAB_ADMIN), operators = true)
            }
        }

        @Test
        fun `deactivating a user or revoking a grant takes effect at once`() {
            val tenant = tenants.create()
            val deactivated = tenants.addStaff(tenant, StandardRole.FRONT_DESK)
            val revoked = tenants.addStaff(tenant, StandardRole.FRONT_DESK)
            tenant.asUser(deactivated) { policy.allows("probe.record.create") shouldBe true }

            TestDatabase.executeAsOwner("update platform.app_user set status = 'deactivated' where id = '${deactivated.userId}'")
            TestDatabase.executeAsOwner(
                "update platform.role_grant set revoked_at = now(), revoked_by = '${tenant.adminUserId}' " +
                    "where user_id = '${revoked.userId}'",
            )

            tenant.asUser(deactivated) { policy.permissionsOfCurrentActor().shouldBeEmpty() }
            tenant.asUser(revoked) { policy.allows("probe.record.create") shouldBe false }
        }

        @Test
        fun `naming a permission no module defines is a programming error`() {
            tenants.create().asAdmin {
                shouldThrow<IllegalArgumentException> { policy.allows("probe.record.unknown") }
            }
        }

        private fun <T> TestTenant.asUser(
            staff: TestStaffMember,
            block: () -> T,
        ): T = TenantContext.runAs(tenantId) { ActorContext.runAs(Actor.user(staff.userId), block) }
    }
