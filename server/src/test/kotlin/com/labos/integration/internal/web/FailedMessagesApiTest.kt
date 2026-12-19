package com.labos.integration.internal.web

import com.labos.integration.MessageChannel
import com.labos.integration.Messaging
import com.labos.integration.OutboundMessage
import com.labos.integration.internal.app.DeliverMessage
import com.labos.platform.StandardRole
import com.labos.test.IntegrationTest
import com.labos.test.TestLabs
import com.labos.test.TestSignIn
import com.labos.test.asSystem
import com.labos.testkit.Verifies
import com.labos.testkit.synthetic.SyntheticPeople
import io.kotest.matchers.string.shouldNotContain
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.get
import org.springframework.transaction.support.TransactionTemplate
import java.util.UUID

/** Our team sees each lab's messages that failed for good, without recipients or values (guide §12.1). */
@IntegrationTest
@Verifies("REQ-INTG-005")
internal class FailedMessagesApiTest
    @Autowired
    constructor(
        private val mvc: MockMvc,
        private val signIn: TestSignIn,
        private val labs: TestLabs,
        private val messaging: Messaging,
        private val deliver: DeliverMessage,
        private val transactions: TransactionTemplate,
    ) {
        private val people = SyntheticPeople().people().iterator()

        @Test
        fun `an operator sees a lab's failed messages, the latest first, without recipient or values`() {
            val lab = labs.tenants.create()
            val other = labs.tenants.create()
            val mobile = people.next().mobile
            val delivered = lab.asSystem { transactions.execute { messaging.send(code(mobile)) } }
            val failed = lab.asSystem { transactions.execute { messaging.send(code(mobile)) } }
            deliver.giveUp(lab.tenantId, failed)
            val elsewhere = other.asSystem { transactions.execute { messaging.send(code(people.next().mobile)) } }
            deliver.giveUp(other.tenantId, elsewhere)

            val response =
                mvc
                    .get(path(lab.tenantId.value)) { with(signIn.asOperator()) }
                    .andExpect {
                        status { isOk() }
                        jsonPath("$.items.length()") { value(1) }
                        jsonPath("$.items[0].id") { value(failed.value.toString()) }
                        jsonPath("$.items[0].channel") { value("sms") }
                        jsonPath("$.items[0].template") { value("consent.mobile-check") }
                        jsonPath("$.items[0].attempts") { value(0) }
                        jsonPath("$.items[0].failedAt") { exists() }
                        jsonPath("$.items[0].recipient") { doesNotExist() }
                    }.andReturn()
                    .response.contentAsString
            response shouldNotContain mobile
            response shouldNotContain delivered.value.toString()
            response shouldNotContain elsewhere.value.toString()
        }

        @Test
        fun `only our team sees them, and only for a lab that exists`() {
            val lab = labs.tenants.create()

            mvc.get(path(UUID.randomUUID())) { with(signIn.asOperator()) }.andExpect { status { isNotFound() } }
            mvc.get(path(lab.tenantId.value)) { with(labs.staff(lab, StandardRole.LAB_ADMIN)) }.andExpect {
                status { is4xxClientError() }
            }
        }

        private fun path(lab: UUID) = "/ops/v1/integration/labs/$lab/failed-messages"

        private fun code(mobile: String) =
            OutboundMessage(
                channel = MessageChannel.SMS,
                recipient = mobile,
                template = "consent.mobile-check",
                language = "en",
                parameters = mapOf("code" to "771100", "labName" to "Test Lab", "minutes" to "10"),
                sensitive = true,
            )
    }
