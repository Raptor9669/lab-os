package com.labos.platform.internal.events

import com.labos.platform.Ids
import com.labos.platform.StandardRole
import com.labos.platform.TenantId
import com.labos.test.IntegrationTest
import com.labos.test.TestDatabase
import com.labos.test.TestLabs
import com.labos.test.TestSignIn
import com.labos.test.asAdmin
import com.labos.test.csrfToken
import com.labos.test.probe.ProbeEventListener
import com.labos.test.probe.ProbeRecorded
import com.labos.testkit.Verifies
import io.kotest.matchers.collections.shouldContain
import org.awaitility.Awaitility.await
import org.hamcrest.Matchers.contains
import org.hamcrest.Matchers.empty
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.context.ApplicationEventPublisher
import org.springframework.modulith.events.FailedEventPublications
import org.springframework.modulith.events.ResubmissionOptions
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.ResultActionsDsl
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import org.springframework.test.web.servlet.request.RequestPostProcessor
import org.springframework.transaction.support.TransactionTemplate
import java.time.Duration
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.UUID

/** Our team finds the events given up on, and has one delivered again once its cause is fixed (ADR-150). */
@IntegrationTest
@Verifies("REQ-PLAT-033")
internal class UndeliveredEventsTest
    @Autowired
    constructor(
        private val mvc: MockMvc,
        private val signIn: TestSignIn,
        private val labs: TestLabs,
        private val events: ApplicationEventPublisher,
        private val listener: ProbeEventListener,
        private val failed: FailedEventPublications,
        private val undelivered: UndeliveredEventRepository,
        private val transactions: TransactionTemplate,
    ) {
        @Test
        fun `an operator has an abandoned event delivered again, which its lab's audit trail shows`() {
            val lab = labs.tenants.create()
            val event = ProbeRecorded(Ids.new(), lab.tenantId, Instant.now().truncatedTo(ChronoUnit.MICROS), Ids.new())
            listener.failNext(event.eventId)
            lab.asAdmin { transactions.executeWithoutResult { events.publishEvent(event) } }
            val id = await().atMost(WAIT).until({ abandoned(event.eventId, lab.tenantId) }, { it != null })?.id
            val listed = "$.items[?(@.labId == '${lab.tenantId.value}')]"

            mvc.get(EVENTS) { with(signIn.asOperator()) }.andExpect {
                status { isOk() }
                jsonPath("$listed.event") { value(contains("ProbeRecorded")) }
                jsonPath("$listed.listener") { value(contains("ProbeEventListener.on")) }
                jsonPath("$listed.labName") { exists() }
            }
            retry("$EVENTS/$id/retry", signIn.asOperator()).andExpect { status { isNoContent() } }

            mvc.get(EVENTS) { with(signIn.asOperator()) }.andExpect { jsonPath(listed) { value(empty<Any>()) } }
            retry("$EVENTS/$id/retry", signIn.asOperator()).andExpect { status { isNotFound() } }
            failed.resubmit(ResubmissionOptions.defaults().withMinAge(Duration.ZERO))
            await().atMost(WAIT).until { listener.deliveriesOf(event.eventId).size == 1 }
            labs.audited(lab, "platform.undelivered-event") shouldContain "platform.undelivered-event.retried"
        }

        @Test
        fun `nobody at a lab sees them`() {
            val admin = labs.staff(labs.tenants.create(), StandardRole.LAB_ADMIN)

            mvc.get(EVENTS) { with(admin) }.andExpect { status { is4xxClientError() } }
            retry("$EVENTS/${UUID.randomUUID()}/retry", admin).andExpect { status { is4xxClientError() } }
        }

        private fun retry(
            path: String,
            by: RequestPostProcessor,
        ): ResultActionsDsl =
            mvc.post(path) {
                with(by)
                with(csrfToken())
            }

        /** Gives up on the failed delivery of [event], as the retry job does a day after it was published. */
        private fun abandoned(
            event: UUID,
            lab: TenantId,
        ): UndeliveredEvent? {
            TestDatabase.executeAsOwner(
                "update framework.event_publication set status = 'ABANDONED' " +
                    "where status = 'FAILED' and serialized_event like '%$event%'",
            )
            return undelivered.first(Int.MAX_VALUE).find { it.lab == lab }
        }

        private companion object {
            const val EVENTS = "/ops/v1/platform/undelivered-events"
            val WAIT: Duration = Duration.ofSeconds(10)
        }
    }
