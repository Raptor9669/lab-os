package com.labos.saas.internal.web

import com.labos.platform.StandardRole
import com.labos.test.IntegrationTest
import com.labos.test.TestSignIn
import com.labos.test.TestTenants
import com.labos.testkit.Verifies
import org.hamcrest.Matchers.contains
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.get

@IntegrationTest
@Verifies("REQ-SAAS-004")
internal class EntitlementsApiTest
    @Autowired
    constructor(
        private val mvc: MockMvc,
        private val tenants: TestTenants,
        private val signIn: TestSignIn,
    ) {
        @Test
        fun `any staff member reads what their lab's plan includes and limits`() {
            val tenant = tenants.create(plan = "solo")
            val technologist = tenants.addStaff(tenant, StandardRole.TECHNOLOGIST)

            mvc.get(ENTITLEMENTS) { with(signIn.asStaff(tenant, technologist)) }.andExpect {
                status { isOk() }
                jsonPath("$.features") {
                    value(
                        contains(
                            "analytics.mis",
                            "analytics.tat",
                            "billing.bills",
                            "catalog.tests",
                            "connect.devices",
                            "identity.patients",
                            "instruments.analyzers",
                            "orders.visits",
                            "pricing.rates",
                            "quality.accreditation",
                            "quality.lis-verification",
                            "quality.qc",
                            "reporting.reports",
                            "results.results",
                            "specimen.samples",
                        ),
                    )
                }
                jsonPath("$.limits[*].key") {
                    value(contains("instruments.analyzer-interfaces", "orders.monthly-visits", "platform.users"))
                }
                jsonPath("$.limits[*].value") { value(contains(1, 3_000, 3)) }
            }
        }

        @Test
        fun `a limit the plan doesn't set has no value, and a feature it leaves out isn't listed`() {
            mvc.get(ENTITLEMENTS) { with(signIn.asAdmin(tenants.create(plan = "comply"))) }.andExpect {
                status { isOk() }
                jsonPath("$.features.length()") { value(0) }
                jsonPath("$.limits[2].key") { value("platform.users") }
                jsonPath("$.limits[2].value") { doesNotExist() }
            }
        }

        @Test
        fun `entitlements need a session and a chosen lab`() {
            mvc.get(ENTITLEMENTS).andExpect {
                status { isUnauthorized() }
                jsonPath("$.code") { value("PLATFORM_NOT_SIGNED_IN") }
            }

            val first = tenants.create()
            val second = tenants.create()
            val person = tenants.addStaff(first, StandardRole.FRONT_DESK)
            tenants.addStaff(second, StandardRole.FRONT_DESK, subject = person.subject)
            mvc.get(ENTITLEMENTS) { with(signIn.signedIn(signIn.identity(person.subject, first.slug, second.slug))) }.andExpect {
                status { isForbidden() }
                jsonPath("$.code") { value("PLATFORM_TENANT_NOT_SELECTED") }
            }
        }

        private companion object {
            const val ENTITLEMENTS = "/api/v1/saas/entitlements"
        }
    }
