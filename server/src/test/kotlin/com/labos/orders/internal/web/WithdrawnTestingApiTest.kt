package com.labos.orders.internal.web

import com.jayway.jsonpath.JsonPath
import com.labos.consent.internal.web.ConsentScene
import com.labos.consent.internal.web.ConsentScenes
import com.labos.platform.StandardRole
import com.labos.test.IntegrationTest
import com.labos.test.PricedLab
import com.labos.test.TestLabs
import com.labos.testkit.Verifies
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.shouldBe
import org.awaitility.Awaitility.await
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import org.springframework.test.web.servlet.request.RequestPostProcessor
import java.time.Duration
import java.util.UUID

/** Visits whose patient withdrew their consent to testing before the tests were done (ADR-133). Invented visits. */
@IntegrationTest
@Verifies("REQ-ORDR-021")
internal class WithdrawnTestingApiTest
    @Autowired
    constructor(
        private val mvc: MockMvc,
        private val labs: TestLabs,
        private val scenes: ConsentScenes,
    ) {
        @Test
        fun `a withdrawal marks the visits with unfinished tests, until the desk cancels them`() {
            val (lab, scene) = consenting()
            val visit = labs.visit(scene.desk, scene.patient, lab.tenant.siteId, lab.cbc, lab.abo)
            val cancelled = labs.visit(scene.desk, scene.patient, lab.tenant.siteId, lab.cbc)
            cancel(scene.desk, cancelled)
            waiting(scene.desk) shouldContainExactly emptyList()

            withdraw(scene, TESTING)
            await().atMost(WAIT).untilAsserted { waiting(scene.desk) shouldContainExactly listOf(visit) }
            mvc.get("$VISITS/$visit") { with(scene.desk) }.andExpect { jsonPath("$.testingWithdrawnAt") { exists() } }
            mvc.get("$VISITS/$cancelled") { with(scene.desk) }.andExpect { jsonPath("$.testingWithdrawnAt") { doesNotExist() } }
            labs.audited(lab.tenant, "orders") shouldContain "orders.visit.testing-withdrawn"

            // Nothing stopped by itself: the tests are as they were until the desk cancels them.
            labs.itemStatuses(scene.desk, visit) shouldContainExactly listOf("ordered", "ordered")
            cancel(scene.desk, visit)
            waiting(scene.desk) shouldContainExactly emptyList()
            mvc.get("$VISITS/$visit") { with(scene.desk) }.andExpect { jsonPath("$.testingWithdrawnAt") { doesNotExist() } }
        }

        @Test
        fun `a consent given again clears it, and no other purpose brings it up`() {
            val (lab, scene) = consenting()
            val visit = labs.visit(scene.desk, scene.patient, lab.tenant.siteId, lab.cbc)

            withdraw(scene, "reminders")
            withdraw(scene, TESTING)
            await().atMost(WAIT).untilAsserted { waiting(scene.desk) shouldContainExactly listOf(visit) }
            labs.audited(lab.tenant, "orders").count { it == "orders.visit.testing-withdrawn" } shouldBe 1

            scenes.consent(scene, listOf(TESTING))
            await().atMost(WAIT).untilAsserted { waiting(scene.desk) shouldContainExactly emptyList() }
            labs.audited(lab.tenant, "orders") shouldContain "orders.visit.testing-consented"
        }

        @Test
        fun `only staff who cancel tests see the list, each for the sites they work at`() {
            val (lab, scene) = consenting()
            val visit = labs.visit(scene.desk, scene.patient, lab.tenant.siteId, lab.cbc)
            withdraw(scene, TESTING)
            await().atMost(WAIT).untilAsserted { waiting(scene.desk) shouldContainExactly listOf(visit) }

            mvc.get(WAITING) { with(labs.staff(lab.tenant, StandardRole.TECHNOLOGIST)) }.andExpect { status { isForbidden() } }
            waiting(labs.staff(labs.withPricedTests().tenant, StandardRole.FRONT_DESK)) shouldNotContain visit
        }

        /** A lab with tests and its notice published, and a patient of its who consents to testing and to reminders. */
        private fun consenting(): Pair<PricedLab, ConsentScene> {
            val lab = labs.withPricedTests()
            val admin = labs.staff(lab.tenant, StandardRole.LAB_ADMIN)
            val desk = labs.staff(lab.tenant, StandardRole.FRONT_DESK)
            scenes.publishNotice(admin, ifMatch = 0)
            val mobile = scenes.nextPerson().mobile
            val scene = ConsentScene(lab.tenant, admin, desk, scenes.register(desk, mobile), mobile)
            scenes.consent(scene, listOf(TESTING, "reminders"))
            return lab to scene
        }

        private fun withdraw(
            scene: ConsentScene,
            purpose: String,
        ) {
            mvc
                .post("${ConsentScenes.PATIENTS}/${scene.patient}/withdrawals") {
                    scenes.sendJson(this, scene.desk, mapOf("purposes" to listOf(purpose)))
                }.andExpect { status { isCreated() } }
        }

        private fun waiting(staff: RequestPostProcessor): List<UUID> =
            JsonPath
                .read<List<String>>(
                    mvc
                        .get(WAITING) { with(staff) }
                        .andExpect { status { isOk() } }
                        .andReturn()
                        .response.contentAsString,
                    "$.items[*].id",
                ).map(UUID::fromString)

        /** Cancels every test of [visit]. */
        private fun cancel(
            desk: RequestPostProcessor,
            visit: UUID,
        ) {
            val body = mvc.get("$VISITS/$visit") { with(desk) }.andReturn().response.contentAsString
            val items = JsonPath.read<List<String>>(body, "$.items[*].id")
            mvc
                .post("$VISITS/$visit/test-cancellations") {
                    scenes.sendJson(this, desk, mapOf("orderItemIds" to items, "reason" to "The patient withdrew their consent"))
                }.andExpect { status { isCreated() } }
        }

        private companion object {
            const val VISITS = "/api/v1/orders/visits"
            const val WAITING = "/api/v1/orders/withdrawn-testing"
            const val TESTING = "testing-and-reporting"
            val WAIT: Duration = Duration.ofSeconds(20)
        }
    }
