package com.labos.platform.internal.app

import com.labos.platform.BusinessRuleViolation
import com.labos.platform.NewSite
import com.labos.platform.NewStaffMember
import com.labos.platform.ProvisionTenant
import com.labos.test.InMemoryStaffDirectory
import com.labos.test.IntegrationTest
import com.labos.test.TestSignIn
import com.labos.testkit.Verifies
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.dao.DataIntegrityViolationException
import java.util.UUID

@IntegrationTest
@Verifies("REQ-PLAT-014")
internal class TenantProvisioningTest
    @Autowired
    constructor(
        private val provisioning: TenantProvisioning,
        private val directory: InMemoryStaffDirectory,
        private val signIn: TestSignIn,
    ) {
        @Test
        fun `a new lab is an organization in Keycloak, with its admin a member who can sign in`() {
            val command = lab()

            val lab = provisioning.provision(command)

            directory.hasOrganization(command.slug) shouldBe true
            lab.adminSubject shouldBe directory.subjectOf(command.firstAdmin.email)
            directory.isMember(command.slug, lab.adminSubject) shouldBe true
            signIn.identity(lab.adminSubject, command.slug).memberships.single().userId shouldBe lab.adminUserId
        }

        @Test
        fun `a person who runs two labs has one Keycloak account, a member of both`() {
            val email = "owner-${UUID.randomUUID()}@labs.example"
            val first = lab(adminEmail = email)
            val second = lab(adminEmail = email)

            val firstLab = provisioning.provision(first)
            val secondLab = provisioning.provision(second)

            secondLab.adminSubject shouldBe firstLab.adminSubject
            directory.isMember(first.slug, firstLab.adminSubject) shouldBe true
            directory.isMember(second.slug, firstLab.adminSubject) shouldBe true
            signIn.identity(firstLab.adminSubject, first.slug, second.slug).memberships shouldHaveSize 2
        }

        @Test
        fun `provisioning again finishes a lab that failed part-way`() {
            val command = lab()
            val broken = command.copy(firstSite = command.firstSite.copy(stateCode = "Haryana"))

            shouldThrow<DataIntegrityViolationException> { provisioning.provision(broken) }
            directory.hasOrganization(command.slug) shouldBe true

            val lab = provisioning.provision(command)
            lab.adminSubject shouldBe directory.subjectOf(command.firstAdmin.email)
            signIn.identity(lab.adminSubject, command.slug).current shouldNotBe null
        }

        @Test
        fun `a slug that is taken is refused`() {
            val command = lab()
            provisioning.provision(command)

            val refused = shouldThrow<BusinessRuleViolation> { provisioning.provision(lab(slug = command.slug)) }

            refused.code shouldBe "PLATFORM_TENANT_SLUG_TAKEN"
        }

        private fun lab(
            slug: String = "lab-${UUID.randomUUID().toString().take(SLUG_SUFFIX)}",
            adminEmail: String = "admin-${UUID.randomUUID()}@labs.example",
        ) = ProvisionTenant(
            slug = slug,
            legalName = "Provisioned Lab Private Limited",
            displayName = "Provisioned Lab",
            firstSite = NewSite(code = "MAIN", name = "Provisioned Lab, Main", stateCode = "IN-KA", pincode = "560001"),
            firstAdmin = NewStaffMember(displayName = "Asha Admin", email = adminEmail),
        )

        private companion object {
            const val SLUG_SUFFIX = 12
        }
    }
