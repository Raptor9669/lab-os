package com.labos.integration.internal.web

import com.jayway.jsonpath.JsonPath
import com.labos.integration.PaymentGatewayNotConnected
import com.labos.integration.Payments
import com.labos.integration.UpiOrder
import com.labos.integration.internal.adapters.simulator.SimulatorGateway
import com.labos.integration.internal.db.jooq.Tables.PAYMENT_ACCOUNT
import com.labos.integration.internal.db.jooq.Tables.PAYMENT_REQUEST
import com.labos.integration.internal.db.jooq.Tables.WEBHOOK_INBOX
import com.labos.platform.Paise
import com.labos.platform.StandardRole
import com.labos.platform.TenantReference
import com.labos.test.IntegrationTest
import com.labos.test.TestLabs
import com.labos.test.TestPaymentConfirmations
import com.labos.test.TestTenant
import com.labos.test.asSystem
import com.labos.test.csrfToken
import com.labos.testkit.Verifies
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldStartWith
import org.hamcrest.Matchers.contains
import org.hamcrest.Matchers.containsString
import org.hamcrest.Matchers.not
import org.hamcrest.Matchers.startsWith
import org.jooq.DSLContext
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.MvcResult
import org.springframework.test.web.servlet.ResultActionsDsl
import org.springframework.test.web.servlet.delete
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import org.springframework.test.web.servlet.put
import org.springframework.test.web.servlet.request.RequestPostProcessor
import org.springframework.transaction.support.TransactionTemplate
import tools.jackson.databind.json.JsonMapper
import java.time.Instant
import java.util.UUID

/** The lab's own payment gateway, and its webhooks, verified and taken once (ADR-062). */
@IntegrationTest
@Verifies("REQ-INTG-003")
internal class PaymentGatewayApiTest
    @Autowired
    constructor(
        private val mvc: MockMvc,
        private val labs: TestLabs,
        private val json: JsonMapper,
        private val dsl: DSLContext,
        private val transactions: TransactionTemplate,
        private val payments: Payments,
        private val confirmations: TestPaymentConfirmations,
    ) {
        @Test
        fun `only the lab admin connects the gateway, and only as the provider needs it`() {
            val lab = labs.withPricedTests()
            val admin = labs.staff(lab.tenant, StandardRole.LAB_ADMIN)
            val desk = labs.staff(lab.tenant, StandardRole.FRONT_DESK)

            mvc.get(GATEWAY) { with(desk) }.andExpect { status { isForbidden() } }
            mvc.get(GATEWAY) { with(admin) }.andExpect {
                status { isOk() }
                jsonPath("$.connected") { doesNotExist() }
                jsonPath("$.providers[0]") { value("simulator") }
            }
            connect(
                admin,
                mapOf(
                    "provider" to "simulator",
                    "payeeVpa" to "not a vpa",
                    "payeeName" to " ",
                    "secrets" to emptyMap<String, String>(),
                ),
            )
                .andExpect {
                    status { isBadRequest() }
                    jsonPath("$.code") { value("INTEGRATION_PAYMENT_GATEWAY_INVALID") }
                    jsonPath("$.errors[*].field") { value(contains("payeeVpa", "payeeName", "webhookSecret")) }
                    jsonPath("$.errors[*].code") { value(contains("Format", "Required", "Required")) }
                }
            connect(admin, connection(secret = "too-short")).andExpect {
                jsonPath("$.errors[0].field") { value("webhookSecret") }
                jsonPath("$.errors[0].code") { value("Size") }
            }
            labs.audited(lab.tenant, "integration") shouldBe emptyList()
        }

        @Test
        fun `a connected gateway's secret is sealed and never shown, and connecting again replaces it`() {
            val lab = labs.withPricedTests()
            val admin = labs.staff(lab.tenant, StandardRole.LAB_ADMIN)
            connect(admin, connection()).andExpect {
                status { isOk() }
                jsonPath("$.connected.provider") { value("simulator") }
                jsonPath("$.connected.payeeVpa") { value("citylab@okaxis") }
                jsonPath("$.connected.payeeName") { value("City Lab") }
                jsonPath("$.connected.webhookPath") { value(startsWith("/webhooks/payments/")) }
                jsonPath("$.connected.secrets") { doesNotExist() }
                content { string(not(containsString(SECRET))) }
            }
            val sealed =
                lab.tenant.asSystem {
                    transactions.execute { dsl.select(PAYMENT_ACCOUNT.SEALED_SECRETS).from(PAYMENT_ACCOUNT).fetchSingle().value1() }
                }
            String(checkNotNull(sealed), Charsets.ISO_8859_1).contains(SECRET) shouldBe false

            connect(admin, connection(vpa = "citylab@oksbi")).andExpect { jsonPath("$.connected.payeeVpa") { value("citylab@oksbi") } }
            lab.tenant.asSystem {
                transactions.execute {
                    dsl.selectCount().from(PAYMENT_ACCOUNT).where(PAYMENT_ACCOUNT.DISCONNECTED_AT.isNull).fetchSingle().value1()
                }
            } shouldBe 1
            mvc.delete(GATEWAY) {
                with(admin)
                with(csrfToken())
            }.andExpect { status { isNoContent() } }
            mvc.delete(GATEWAY) {
                with(admin)
                with(csrfToken())
            }.andExpect { status { isNotFound() } }
            labs.audited(lab.tenant, "integration") shouldContainExactly
                listOf(
                    "integration.payment-account.connected",
                    "integration.payment-account.connected",
                    "integration.payment-account.disconnected",
                )
        }

        @Test
        fun `a signed webhook confirms its payment once, and anything unsigned, repeated or wrong confirms nothing`() {
            val lab = labs.withPricedTests()
            val admin = labs.staff(lab.tenant, StandardRole.LAB_ADMIN)
            lab.tenant.asSystem {
                shouldThrow<PaymentGatewayNotConnected> { transactions.execute { payments.requestUpi(order("first")) } }
            }
            val webhook = connect(admin, connection()).andReturn().path("$.connected.webhookPath")
            val request = lab.tenant.asSystem { checkNotNull(transactions.execute { payments.requestUpi(order("first")) }) }
            request.upiUri shouldStartWith "upi://pay?pa=citylab%40okaxis&pn=City%20Lab&tr=sim_"
            request.upiUri.endsWith("&tn=Bill%20GGN1%2F2627%2F000123&am=450.00&cu=INR") shouldBe true
            lab.tenant.asSystem { checkNotNull(transactions.execute { payments.requestUpi(order("first")) }) }.id shouldBe request.id
            val orderId = request.upiUri.substringAfter("&tr=").substringBefore("&")

            val paid = event("evt-1", orderId, 45_000)
            receive(webhook, paid, signature = "sha256=" + "0".repeat(64)).andExpect { status { isUnauthorized() } }
            receive(webhook, paid, signature = null).andExpect { status { isUnauthorized() } }
            receive("/webhooks/payments/not-a-reference-at-all-not-a-reference-at", paid).andExpect { status { isNotFound() } }
            receive(webhook, """{"eventId":"evt-0"}""").andExpect { status { isNoContent() } }
            receive(webhook, event("evt-2", orderId, 40_000)).andExpect { status { isNoContent() } }
            receive(webhook, event("evt-3", "sim_unknown", 45_000)).andExpect { status { isNoContent() } }
            receive(webhook, paid).andExpect { status { isNoContent() } }
            receive(webhook, paid).andExpect { status { isNoContent() } }
            receive(webhook, event("evt-4", orderId, 45_000)).andExpect { status { isNoContent() } }

            confirmations.of(lab.tenant).map { it.paymentRequestId to it.upiReference } shouldContainExactly
                listOf(request.id to "UTR123456789")
            outcomes(lab.tenant) shouldContainExactly
                listOf(
                    "evt-0" to "ignored",
                    "evt-1" to "confirmed",
                    "evt-2" to "mismatched",
                    "evt-3" to "unknown-order",
                    "evt-4" to "ignored",
                )
            val stored =
                lab.tenant.asSystem {
                    checkNotNull(
                        transactions.execute {
                            dsl.select(PAYMENT_REQUEST.STATUS, PAYMENT_REQUEST.UTR).from(PAYMENT_REQUEST).fetchSingle()
                        },
                    )
                }
            (stored.value1() to stored.value2()) shouldBe ("paid" to "UTR123456789")
            labs.audited(lab.tenant, "integration.payment") shouldContainExactly
                listOf("integration.payment.mismatched", "integration.payment.confirmed")

            // Another lab can't use this lab's account, even signed with its secret.
            val other = labs.withPricedTests()
            val elsewhere = webhook.replaceAfterLast('/', TenantReference.of(other.tenant.tenantId, UUID.randomUUID()))
            receive(elsewhere, event("evt-5", orderId, 45_000)).andExpect { status { isNotFound() } }
        }

        @Test
        fun `a replaced gateway still verifies the webhooks of what was asked of it`() {
            val lab = labs.withPricedTests()
            val admin = labs.staff(lab.tenant, StandardRole.LAB_ADMIN)
            val webhook = connect(admin, connection()).andReturn().path("$.connected.webhookPath")
            val request = lab.tenant.asSystem { checkNotNull(transactions.execute { payments.requestUpi(order("before")) }) }
            connect(admin, connection(secret = "another-secret-for-tests")).andExpect { status { isOk() } }
            lab.tenant.asSystem { transactions.execute { payments.cancel(request.id) } }

            receive(webhook, event("evt-1", request.upiUri.substringAfter("&tr=").substringBefore("&"), 45_000))
                .andExpect { status { isNoContent() } }
            confirmations.of(lab.tenant).map { it.paymentRequestId } shouldContainExactly listOf(request.id)
        }

        private fun outcomes(tenant: TestTenant): List<Pair<String, String>> =
            tenant.asSystem {
                checkNotNull(
                    transactions.execute {
                        dsl
                            .select(WEBHOOK_INBOX.EVENT_ID, WEBHOOK_INBOX.OUTCOME)
                            .from(WEBHOOK_INBOX)
                            .orderBy(WEBHOOK_INBOX.EVENT_ID)
                            .fetch { it.value1() to it.value2() }
                    },
                )
            }

        private fun order(reference: String) = UpiOrder("test.order/$reference", Paise(45_000), "Bill GGN1/2627/000123")

        private fun event(
            eventId: String,
            orderId: String,
            amountPaise: Long,
        ): String =
            json.writeValueAsString(
                mapOf(
                    "eventId" to eventId,
                    "orderId" to orderId,
                    "status" to "paid",
                    "amountPaise" to amountPaise,
                    "utr" to "utr123456789",
                    "paidAt" to Instant.parse("2026-12-18T05:30:00Z").toString(),
                ),
            )

        private fun receive(
            path: String,
            body: String,
            signature: String? = "sha256=" + SimulatorGateway.signature(SECRET, body.toByteArray()),
        ): ResultActionsDsl =
            mvc.post(path) {
                contentType = MediaType.APPLICATION_JSON
                content = body
                signature?.let { header(SimulatorGateway.SIGNATURE_HEADER, it) }
            }

        private fun connection(
            vpa: String = "citylab@okaxis",
            secret: String = SECRET,
        ) = mapOf("provider" to "simulator", "payeeVpa" to vpa, "payeeName" to " City Lab ", "secrets" to mapOf("webhookSecret" to secret))

        private fun connect(
            admin: RequestPostProcessor,
            body: Map<String, Any>,
        ): ResultActionsDsl =
            mvc.put(GATEWAY) {
                with(admin)
                with(csrfToken())
                contentType = MediaType.APPLICATION_JSON
                content = json.writeValueAsString(body)
            }

        private fun MvcResult.path(path: String): String =
            JsonPath.read(response.contentAsString, path)

        private companion object {
            const val GATEWAY = "/api/v1/integration/payment-gateway"
            const val SECRET = "webhook-secret-for-tests-only"
        }
    }
