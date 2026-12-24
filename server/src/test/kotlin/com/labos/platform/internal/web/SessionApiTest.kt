package com.labos.platform.internal.web

import com.labos.platform.StandardRole
import com.labos.platform.internal.db.jooq.Tables.AUDIT_EVENT
import com.labos.test.IntegrationTest
import com.labos.test.TestDatabase
import com.labos.test.TestSignIn
import com.labos.test.TestTenants
import com.labos.test.asSystem
import com.labos.test.csrfToken
import com.labos.testkit.Verifies
import io.kotest.matchers.shouldBe
import jakarta.servlet.http.Cookie
import org.hamcrest.Matchers.contains
import org.jooq.DSLContext
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import org.springframework.test.web.servlet.put
import org.springframework.transaction.support.TransactionTemplate
import java.util.UUID

@IntegrationTest
class SessionApiTest
    @Autowired
    constructor(
        private val mvc: MockMvc,
        private val tenants: TestTenants,
        private val signIn: TestSignIn,
        private val dsl: DSLContext,
        private val transactions: TransactionTemplate,
    ) {
        @Test
        fun `someone with one lab works for it from sign-in`() {
            val tenant = tenants.create("Solo Lab")

            mvc.get("/api/v1/platform/session") { with(signIn.asAdmin(tenant)) }.andExpect {
                status { isOk() }
                jsonPath("$.memberships.length()") { value(1) }
                jsonPath("$.current.tenantId") { value(tenant.tenantId.toString()) }
                jsonPath("$.current.tenantName") { value("Solo Lab") }
                jsonPath("$.current.userId") { value(tenant.adminUserId.toString()) }
                jsonPath("$.permissions") { value(contains(*ADMIN_PERMISSIONS)) }
            }
            tenant.asSystem {
                transactions.execute { dsl.fetchCount(AUDIT_EVENT, AUDIT_EVENT.ACTION.eq("platform.session.started")) }
            } shouldBe
                1
        }

        @Test
        @Verifies("REQ-SEC-005")
        fun `a front-desk user and a technologist hold different permissions`() {
            val tenant = tenants.create()
            val frontDesk = tenants.addStaff(tenant, StandardRole.FRONT_DESK)
            val technologist = tenants.addStaff(tenant, StandardRole.TECHNOLOGIST)

            mvc.get("/api/v1/platform/session") { with(signIn.asStaff(tenant, frontDesk)) }.andExpect {
                jsonPath("$.permissions") {
                    value(
                        contains(
                            "billing.bill.create",
                            "billing.bill.view",
                            "billing.discount.request",
                            "billing.payment.create",
                            "billing.refund.request",
                            "connect.printer.view",
                            "consent.breach.report",
                            "consent.notice.view",
                            "consent.record.capture",
                            "consent.record.view",
                            "consent.rights.open",
                            "identity.patient.correct",
                            "identity.patient.register",
                            "identity.patient.view",
                            "identity.practitioner.register",
                            "identity.practitioner.view",
                            "orders.prescription.attach",
                            "orders.visit.back-enter",
                            "orders.visit.cancel-tests",
                            "orders.visit.correct",
                            "orders.visit.create",
                            "orders.visit.view",
                            "platform.site.view",
                            "pricing.quote.view",
                            "pricing.rate.view",
                            "probe.record.create",
                            "probe.record.view",
                            "reporting.report.deliver",
                            "specimen.label.create",
                            "specimen.sample.back-enter",
                            "specimen.sample.collect",
                            "specimen.sample.send",
                            "specimen.sample.view",
                        ),
                    )
                }
            }
            mvc.get("/api/v1/platform/session") { with(signIn.asStaff(tenant, technologist)) }.andExpect {
                jsonPath("$.permissions") {
                    value(
                        contains(*TECHNOLOGIST_PERMISSIONS),
                    )
                }
            }
        }

        @Test
        @Verifies("REQ-SEC-002")
        fun `endpoints enforce the permission they declare`() {
            val tenant = tenants.create()
            val frontDesk = signIn.asStaff(tenant, tenants.addStaff(tenant, StandardRole.FRONT_DESK))
            val technologist = signIn.asStaff(tenant, tenants.addStaff(tenant, StandardRole.TECHNOLOGIST))
            val record = UUID.randomUUID()

            mvc.get("/api/v1/probe/records/$record") { with(frontDesk) }.andExpect { status { isOk() } }
            mvc
                .post("/api/v1/probe/records/$record/validation") {
                    with(frontDesk)
                    with(csrfToken())
                }.andExpect {
                    status { isForbidden() }
                    jsonPath("$.code") { value("PLATFORM_PERMISSION_DENIED") }
                }
            mvc
                .post("/api/v1/probe/records/$record/validation") {
                    with(technologist)
                    with(csrfToken())
                }.andExpect { status { isOk() } }
        }

        @Test
        @Verifies("REQ-SEC-002")
        fun `an endpoint that declares no permission is refused`() {
            mvc.get("/api/v1/probe/undeclared") { with(signIn.asAdmin(tenants.create())) }.andExpect {
                status { isForbidden() }
                jsonPath("$.code") { value("PLATFORM_PERMISSION_DENIED") }
            }
        }

        @Test
        fun `someone with two labs chooses one, and the choice lasts for the session`() {
            val labA = tenants.create("Lab A")
            val labB = tenants.create("Lab B")
            val pathologist = tenants.addStaff(labA, StandardRole.SIGNATORY)
            tenants.addStaff(labB, StandardRole.TECHNOLOGIST, subject = pathologist.subject)
            val signedIn = signIn.signedIn(signIn.identity(pathologist.subject, labA.slug, labB.slug))

            mvc.get("/api/v1/platform/session") { with(signedIn) }.andExpect {
                jsonPath("$.memberships.length()") { value(2) }
                jsonPath("$.current") { doesNotExist() }
                jsonPath("$.permissions") { isEmpty() }
            }
            mvc.get("/api/v1/probe/records/${UUID.randomUUID()}") { with(signedIn) }.andExpect {
                status { isForbidden() }
                jsonPath("$.code") { value("PLATFORM_TENANT_NOT_SELECTED") }
            }

            val chosen =
                mvc
                    .put("/api/v1/platform/session/tenant") {
                        with(signedIn)
                        with(csrfToken())
                        contentType = MediaType.APPLICATION_JSON
                        content = """{"tenantId": "${labB.tenantId}"}"""
                    }.andExpect {
                        status { isOk() }
                        jsonPath("$.current.tenantName") { value("Lab B") }
                        jsonPath("$.permissions") {
                            value(
                                contains(*TECHNOLOGIST_PERMISSIONS),
                            )
                        }
                    }.andReturn()
                    .response

            // The next request carries only the session cookie: the choice comes back from the database.
            val sessionCookie = checkNotNull(chosen.getCookie("LABOS_SESSION")) { "No session cookie was set" }
            mvc.get("/api/v1/platform/session") { cookie(Cookie(sessionCookie.name, sessionCookie.value)) }.andExpect {
                status { isOk() }
                jsonPath("$.current.tenantId") { value(labB.tenantId.toString()) }
            }
            TestDatabase.ownerConnection().use { connection ->
                connection.createStatement().use { statement ->
                    statement.executeQuery(
                        "select count(*) from framework.spring_session where principal_name = '${pathologist.subject}'",
                    ).use {
                        it.next()
                        it.getInt(1) shouldBe 1
                    }
                }
            }
        }

        @Test
        fun `a lab the person doesn't work for is not found`() {
            val tenant = tenants.create()
            val stranger = tenants.create()

            mvc
                .put("/api/v1/platform/session/tenant") {
                    with(signIn.asAdmin(tenant))
                    with(csrfToken())
                    contentType = MediaType.APPLICATION_JSON
                    content = """{"tenantId": "${stranger.tenantId}"}"""
                }.andExpect {
                    status { isNotFound() }
                    jsonPath("$.code") { value("PLATFORM_NOT_FOUND") }
                }
        }

        @Test
        fun `only active accounts in active labs count at sign-in`() {
            val active = tenants.create()
            val suspended = tenants.create()
            val leftLab = tenants.create()
            val person = tenants.addStaff(active, StandardRole.FRONT_DESK)
            tenants.addStaff(suspended, StandardRole.FRONT_DESK, subject = person.subject)
            val formerAccount = tenants.addStaff(leftLab, StandardRole.FRONT_DESK, subject = person.subject)
            TestDatabase.executeAsOwner("update platform.tenant set status = 'suspended' where id = '${suspended.tenantId}'")
            TestDatabase.executeAsOwner("update platform.app_user set status = 'deactivated' where id = '${formerAccount.userId}'")

            val identity = signIn.identity(person.subject, active.slug, suspended.slug, leftLab.slug, "no-such-lab")
            identity.memberships.map { it.tenantId } shouldBe listOf(active.tenantId)
            identity.current?.tenantId shouldBe active.tenantId
        }

        private companion object {
            /** What the lab admin who provisioned the lab holds. */
            val ADMIN_PERMISSIONS =
                arrayOf(
                    "analytics.mis.view",
                    "analytics.tat.view",
                    "billing.bill.create",
                    "billing.bill.view",
                    "billing.close.manage",
                    "billing.close.view",
                    "billing.discount.approve",
                    "billing.discount.request",
                    "billing.payer-receipt.manage",
                    "billing.payment.create",
                    "billing.prefix.manage",
                    "billing.refund.approve",
                    "billing.refund.request",
                    "billing.register.view",
                    "billing.wording.manage",
                    "catalog.mapping.import",
                    "catalog.mapping.propose",
                    "catalog.mapping.view",
                    "catalog.package.manage",
                    "catalog.panel.manage",
                    "catalog.test.edit",
                    "catalog.test.view",
                    "connect.device.enrol",
                    "connect.device.revoke",
                    "connect.device.view",
                    "connect.offline-alert.manage",
                    "connect.printer.manage",
                    "connect.printer.view",
                    "consent.breach.manage",
                    "consent.breach.report",
                    "consent.coverage.view",
                    "consent.notice.publish",
                    "consent.notice.view",
                    "consent.processing.manage",
                    "consent.record.capture",
                    "consent.record.view",
                    "consent.rights.manage",
                    "consent.rights.open",
                    "identity.patient.correct",
                    "identity.patient.import",
                    "identity.patient.merge",
                    "identity.patient.register",
                    "identity.patient.view",
                    "identity.practitioner.register",
                    "identity.practitioner.view",
                    "instruments.analyzer.manage",
                    "instruments.analyzer.view",
                    "instruments.message.view",
                    "integration.payment-gateway.manage",
                    "orders.back-entry.review",
                    "orders.prescription.attach",
                    "orders.reference-lab.manage",
                    "orders.send-out.manage",
                    "orders.visit.back-enter",
                    "orders.visit.cancel-resulted-tests",
                    "orders.visit.cancel-tests",
                    "orders.visit.correct",
                    "orders.visit.create",
                    "orders.visit.move",
                    "orders.visit.view",
                    "platform.device.manage",
                    "platform.emergency-access.open",
                    "platform.emergency-access.review",
                    "platform.retention.manage",
                    "platform.site.manage",
                    "platform.site.view",
                    "platform.staff.manage",
                    "platform.staff.view",
                    "pricing.quote.view",
                    "pricing.rate.manage",
                    "pricing.rate.view",
                    "probe.record.export",
                    "quality.accreditation.manage",
                    "quality.accreditation.view",
                    "quality.lis-verification.run",
                    "quality.lis-verification.view",
                    "quality.parallel-run.explain",
                    "quality.parallel-run.run",
                    "quality.qc.view",
                    "reporting.delivery.configure",
                    "reporting.report.configure",
                    "reporting.report.deliver",
                    "reporting.report.draw-evidence",
                    "reporting.report.view",
                    "results.critical-call.log",
                    "results.critical-policy.manage",
                    "results.history.import",
                    "results.result.view",
                    "saas.export.manage",
                    "saas.support-session.approve",
                    "specimen.downtime.manage",
                    "specimen.label.create",
                    "specimen.rack.manage",
                    "specimen.sample.accept",
                    "specimen.sample.aliquot",
                    "specimen.sample.back-enter",
                    "specimen.sample.collect",
                    "specimen.sample.dispose",
                    "specimen.sample.receive",
                    "specimen.sample.send",
                    "specimen.sample.store",
                    "specimen.sample.view",
                    "statutory.waste.correct",
                    "statutory.waste.record",
                    "statutory.waste.view",
                )

            /** What a technologist holds: they see much, validate, and receive, store and dispose of samples, but register no one. */
            val TECHNOLOGIST_PERMISSIONS =
                arrayOf(
                    "analytics.tat.view",
                    "catalog.mapping.view",
                    "catalog.test.view",
                    "connect.printer.view",
                    "consent.breach.report",
                    "consent.notice.view",
                    "consent.record.view",
                    "identity.patient.view",
                    "instruments.analyzer.view",
                    "instruments.message.view",
                    "instruments.result.resolve",
                    "orders.send-out.manage",
                    "orders.visit.view",
                    "platform.site.view",
                    "pricing.rate.view",
                    "probe.record.validate",
                    "probe.record.view",
                    "quality.qc.record",
                    "quality.qc.view",
                    "reporting.report.return-tests",
                    "reporting.report.view",
                    "reporting.report.view-sensitive",
                    "results.critical-call.log",
                    "results.result.record",
                    "results.result.validate",
                    "results.result.view",
                    "results.result.view-sensitive",
                    "specimen.sample.accept",
                    "specimen.sample.aliquot",
                    "specimen.sample.dispose",
                    "specimen.sample.receive",
                    "specimen.sample.store",
                    "specimen.sample.view",
                    "statutory.waste.record",
                    "statutory.waste.view",
                )
        }
    }
