package com.labos.integration.internal.app

import com.labos.integration.MessageChannel
import com.labos.integration.MessageId
import com.labos.integration.Messaging
import com.labos.integration.OutboundMessage
import com.labos.integration.events.MessageFailed
import com.labos.integration.events.MessageSent
import com.labos.integration.internal.adapters.MessageSender
import com.labos.integration.internal.adapters.RenderedMessage
import com.labos.integration.internal.adapters.fake.FakeEmailSender
import com.labos.integration.internal.adapters.fake.FakeMessageSender
import com.labos.integration.internal.db.OutboundMessageRepository
import com.labos.integration.internal.domain.MessageStatus
import com.labos.test.IntegrationTest
import com.labos.test.TestTenant
import com.labos.test.TestTenants
import com.labos.test.asSystem
import com.labos.testkit.Verifies
import com.labos.testkit.synthetic.SyntheticPeople
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import org.jooq.DSLContext
import org.jooq.impl.DSL
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.context.ApplicationEventPublisher
import org.springframework.test.context.event.ApplicationEvents
import org.springframework.test.context.event.RecordApplicationEvents
import org.springframework.transaction.IllegalTransactionStateException
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.time.Clock

@IntegrationTest
@RecordApplicationEvents
@Verifies("REQ-INTG-001")
internal class MessagingTest
    @Autowired
    constructor(
        private val tenants: TestTenants,
        private val messaging: Messaging,
        private val deliver: DeliverMessage,
        private val messages: OutboundMessageRepository,
        private val templates: MessageTemplates,
        private val fake: FakeMessageSender,
        private val fakeEmail: FakeEmailSender,
        private val transactions: TransactionTemplate,
        private val transactionManager: PlatformTransactionManager,
        private val dsl: DSLContext,
        private val clock: Clock,
        private val publisher: ApplicationEventPublisher,
    ) {
        @Autowired
        private lateinit var events: ApplicationEvents

        private val people = SyntheticPeople().people().iterator()

        @Test
        @Verifies("REQ-INTG-001", "REQ-INTG-002")
        fun `a message is delivered after its transaction commits, once, and a code is erased once sent`() {
            val lab = tenants.create()
            val mobile = people.next().mobile
            val id = lab.asSystem { transactions.execute { messaging.send(code(mobile, "482913")) } }

            isScheduled(id) shouldBe true
            fake.sent(id) shouldHaveSize 0
            deliver.deliver(lab.tenantId, id)
            deliver.deliver(lab.tenantId, id)

            val sent = fake.sent(id)
            sent shouldHaveSize 1
            sent.single().text shouldBe
                "482913 is your code to confirm your privacy choices or request at Test Lab. It expires in 10 minutes. Do not share it."
            val stored = lab.stored(id)
            stored.status shouldBe MessageStatus.SENT
            stored.attempts shouldBe 1
            stored.parameters.shouldBeNull()
            events.stream(MessageSent::class.java).filter { it.messageId == id }.toList().map { it.channel } shouldBe
                listOf(MessageChannel.SMS)
        }

        @Test
        fun `nothing is sent when the transaction rolls back`() {
            val lab = tenants.create()
            val id =
                lab.asSystem {
                    transactions.execute { status ->
                        messaging.send(code(people.next().mobile, "100200")).also { status.setRollbackOnly() }
                    }
                }

            lab.asSystem { transactions.execute { messages.find(id) } }.shouldBeNull()
            isScheduled(id) shouldBe false
        }

        @Test
        fun `a message is queued only inside a transaction`() {
            val lab = tenants.create()

            shouldThrow<IllegalTransactionStateException> { lab.asSystem { messaging.send(code(people.next().mobile, "100200")) } }
        }

        @Test
        @Verifies("REQ-INTG-001", "REQ-INTG-002")
        fun `a failed attempt is counted and retried, until the message fails for good and its code is erased`() {
            val lab = tenants.create()
            val mobile = people.next().mobile
            val id = lab.asSystem { transactions.execute { messaging.send(code(mobile, "771100")) } }
            val unreachable = DeliverMessage(messages, templates, listOf(Unreachable()), publisher, clock, transactionManager)

            shouldThrow<MessageNotSent> { unreachable.deliver(lab.tenantId, id) }.message shouldBe
                "Message $id was not sent: ${ProviderDown::class.java.name}"
            shouldThrow<MessageNotSent> { unreachable.deliver(lab.tenantId, id) }
            lab.stored(id).let {
                it.status shouldBe MessageStatus.QUEUED
                it.attempts shouldBe 2
                it.parameters shouldBe mapOf("code" to "771100", "labName" to "Test Lab", "minutes" to "10")
            }

            deliver.giveUp(lab.tenantId, id)
            deliver.deliver(lab.tenantId, id)

            lab.stored(id).let {
                it.status shouldBe MessageStatus.FAILED
                it.parameters.shouldBeNull()
            }
            fake.sent(id) shouldHaveSize 0
            lastError(lab, id) shouldBe ProviderDown::class.java.name
            events.stream(MessageFailed::class.java).filter { it.messageId == id }.count() shouldBe 1
            events.stream(MessageSent::class.java).filter { it.messageId == id }.count() shouldBe 0
        }

        @Test
        @Verifies("REQ-INTG-004")
        fun `an email goes from the lab's name with its template's subject, and only from a template with one`() {
            val lab = tenants.create()
            val address = "invented.patient@example.com"
            val id =
                lab.asSystem {
                    transactions.execute {
                        messaging.send(
                            OutboundMessage(
                                channel = MessageChannel.EMAIL,
                                recipient = address,
                                template = "reporting.report-code",
                                language = "hi",
                                parameters = mapOf("code" to "246810", "labName" to "Test Lab", "minutes" to "10"),
                                sensitive = true,
                            ),
                        )
                    }
                }

            deliver.deliver(lab.tenantId, id)

            val email = fakeEmail.sentTo(address).single { it.id == id }
            email.subject shouldBe "Test Lab से आपकी रिपोर्ट खोलने का कोड"
            email.senderName shouldBe "Test Lab"
            email.text shouldContain "246810"
            fake.sent(id) shouldHaveSize 0
            lab.stored(id).let {
                it.status shouldBe MessageStatus.SENT
                it.parameters.shouldBeNull()
            }
            events.stream(MessageSent::class.java).filter { it.messageId == id }.toList().map { it.channel } shouldBe
                listOf(MessageChannel.EMAIL)

            lab.asSystem {
                transactions.execute { status ->
                    shouldThrow<IllegalArgumentException> {
                        messaging.send(code(people.next().mobile, "1").copy(channel = MessageChannel.EMAIL, recipient = address))
                    }.message shouldContain "has no email subject"
                    status.setRollbackOnly()
                }
            }
            shouldThrow<IllegalArgumentException> {
                code(people.next().mobile, "1").copy(channel = MessageChannel.EMAIL, recipient = "not an address")
            }
            shouldThrow<IllegalArgumentException> { code(address, "1") }
        }

        @Test
        fun `refuses a message its template doesn't fit`() {
            val lab = tenants.create()
            val mobile = people.next().mobile

            lab.asSystem {
                // A refusal rolls back the use case's transaction, as any exception does.
                transactions.execute { status ->
                    shouldThrow<IllegalArgumentException> {
                        messaging.send(code(mobile, "1").copy(template = "consent.unknown"))
                    }.message shouldContain "no message template consent.unknown"
                    shouldThrow<IllegalArgumentException> {
                        messaging.send(code(mobile, "1").copy(parameters = mapOf("code" to "1")))
                    }.message shouldContain "takes [code, labName, minutes]"
                    status.setRollbackOnly()
                }
            }
            shouldThrow<IllegalArgumentException> { code("12345", "1") }
        }

        private fun code(
            mobile: String,
            code: String,
        ) = OutboundMessage(
            channel = MessageChannel.SMS,
            recipient = mobile,
            template = "consent.mobile-check",
            language = "en",
            parameters = mapOf("code" to code, "labName" to "Test Lab", "minutes" to "10"),
            sensitive = true,
        )

        private fun FakeMessageSender.sent(id: MessageId) = sent().filter { it.id == id }

        private fun TestTenant.stored(id: MessageId) = checkNotNull(asSystem { transactions.execute { messages.find(id) } })

        private fun lastError(
            lab: TestTenant,
            id: MessageId,
        ): String? =
            lab.asSystem {
                transactions.execute {
                    dsl.fetchValue("select last_error from integration.outbound_message where id = ?", id.value) as String?
                }
            }

        private fun isScheduled(id: MessageId): Boolean =
            dsl.fetchExists(
                DSL.selectOne().from("framework.scheduled_tasks").where(
                    DSL.field("task_name").eq(DeliveryQueue.TASK_NAME),
                    DSL.field("task_instance").like("%:$id"),
                ),
            )

        private class ProviderDown : RuntimeException("The provider is down")

        private class Unreachable : MessageSender {
            override val channels = MessageChannel.entries.toSet()

            override fun send(message: RenderedMessage): String = throw ProviderDown()
        }
    }
