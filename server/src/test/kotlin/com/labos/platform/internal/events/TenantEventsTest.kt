package com.labos.platform.internal.events

import com.labos.platform.Actor
import com.labos.platform.Ids
import com.labos.test.IntegrationTest
import com.labos.test.TestTenants
import com.labos.test.asAdmin
import com.labos.test.probe.ProbeEventListener
import com.labos.test.probe.ProbeRecorded
import com.labos.testkit.Verifies
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import org.awaitility.Awaitility.await
import org.jooq.DSLContext
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.context.ApplicationEventPublisher
import org.springframework.modulith.events.AbandonedEventPublications
import org.springframework.modulith.events.FailedEventPublications
import org.springframework.modulith.events.core.EventPublicationRegistry
import org.springframework.modulith.events.core.EventSerializer
import org.springframework.transaction.support.TransactionTemplate
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.UUID

@IntegrationTest
@Verifies("REQ-PLAT-012")
internal class TenantEventsTest
    @Autowired
    constructor(
        private val tenants: TestTenants,
        private val events: ApplicationEventPublisher,
        private val transactions: TransactionTemplate,
        private val listener: ProbeEventListener,
        private val serializer: EventSerializer,
        private val registry: EventPublicationRegistry,
        private val failed: FailedEventPublications,
        private val abandoned: AbandonedEventPublications,
        private val dsl: DSLContext,
    ) {
        private val tenant by lazy { tenants.create() }

        @Test
        fun `a listener gets the event after commit, on another thread, inside the event's tenant, as the system`() {
            val event = probeEvent()

            tenant.asAdmin { transactions.executeWithoutResult { events.publishEvent(event) } }

            val delivery = await().atMost(DELIVERY).until({ listener.deliveriesOf(event.eventId) }, { it.isNotEmpty() }).single()
            delivery.tenant shouldBe tenant.tenantId
            delivery.actor shouldBe Actor.SYSTEM
            delivery.thread shouldNotBe Thread.currentThread()
            await().atMost(DELIVERY).until { completed(event.eventId) }
        }

        @Test
        fun `an event from a transaction that rolls back is never delivered`() {
            val event = probeEvent()

            shouldThrow<IllegalStateException> {
                tenant.asAdmin {
                    transactions.executeWithoutResult {
                        events.publishEvent(event)
                        error("The use case failed after publishing")
                    }
                }
            }

            await().during(QUIET).atMost(DELIVERY).until { listener.deliveriesOf(event.eventId).isEmpty() }
            listener.deliveriesOf(event.eventId).shouldBeEmpty()
            publications(event.eventId) shouldBe 0
        }

        @Test
        fun `an event its listener failed is delivered again by the retry job, without a restart`() {
            val event = probeEvent()
            listener.failNext(event.eventId)
            tenant.asAdmin { transactions.executeWithoutResult { events.publishEvent(event) } }
            await().atMost(DELIVERY).until { failed(event.eventId) }
            listener.deliveriesOf(event.eventId).shouldBeEmpty()

            // A failed delivery is left alone until its event is old enough, and then tried again.
            retries(retryAfter = Duration.ofHours(1)).retry()
            await().during(QUIET).atMost(DELIVERY).until { listener.deliveriesOf(event.eventId).isEmpty() }
            retries(retryAfter = Duration.ZERO).retry()

            await().atMost(DELIVERY).until { listener.deliveriesOf(event.eventId).size == 1 }
            await().atMost(DELIVERY).until { completed(event.eventId) }
        }

        @Test
        fun `events survive the trip through the publication table`() {
            val event = probeEvent()

            serializer.deserialize(serializer.serialize(event), ProbeRecorded::class.java) shouldBe event
        }

        private fun probeEvent() = ProbeRecorded(Ids.new(), tenant.tenantId, Instant.now().truncatedTo(ChronoUnit.MICROS), Ids.new())

        private fun publications(eventId: UUID): Int =
            dsl.fetchCount(dsl.selectOne().from("framework.event_publication").where("serialized_event like ?", "%$eventId%"))

        private fun retries(retryAfter: Duration) =
            EventRetries(registry, failed, abandoned, EventRetryProperties(retryAfter = retryAfter), Clock.systemUTC())

        private fun failed(eventId: UUID): Boolean =
            dsl.fetchExists(
                dsl
                    .selectOne()
                    .from("framework.event_publication")
                    .where("serialized_event like ?", "%$eventId%")
                    .and("status = 'FAILED'"),
            )

        private fun completed(eventId: UUID): Boolean =
            dsl.fetchExists(
                dsl
                    .selectOne()
                    .from("framework.event_publication")
                    .where("serialized_event like ?", "%$eventId%")
                    .and("completion_date is not null"),
            )

        private companion object {
            val DELIVERY: Duration = Duration.ofSeconds(10)
            val QUIET: Duration = Duration.ofMillis(500)
        }
    }
