package com.labos.consent.internal.web

import com.labos.consent.internal.files.ProcessingDescriptionFile
import com.labos.test.IntegrationTest
import com.labos.testkit.Verifies
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import org.hamcrest.Matchers.contains
import org.hamcrest.Matchers.containsString
import org.hamcrest.Matchers.hasItem
import org.hamcrest.Matchers.hasItems
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.core.io.ByteArrayResource
import org.springframework.core.io.ClassPathResource
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post

/**
 * The lab's records of processing, generated from its notice, the retention schedule, the
 * rights-request periods and the processing description; and its reviews, each kept as it was (ADR-034).
 */
@IntegrationTest
@Verifies("REQ-CONS-010")
internal class ProcessingRecordApiTest
    @Autowired
    constructor(
        private val mvc: MockMvc,
        private val scenes: ConsentScenes,
    ) {
        @Test
        fun `the records come from the lab's notice and the deployment's configuration, unconfirmed until counsel confirms them`() {
            val scene = scenes.scene()

            mvc.get(RECORD) { with(scene.admin) }.andExpect {
                status { isOk() }
                jsonPath("$.confirmed") { value(false) }
                jsonPath("$.fiduciary.name") { value("Demo Diagnostics Private Limited") }
                jsonPath("$.notice.template") { value("patient") }
                jsonPath("$.notice.version") { value(1) }
                jsonPath("$.purposes[*].code") { value(hasItems("testing-and-reporting", "reminders")) }
                jsonPath("$.purposes[0].basis") { value(containsString("consent")) }
                jsonPath("$.processors[*].name") { value(hasItem("Amazon Web Services")) }
                jsonPath("$.retention[*].key") { value(hasItems("reports", "access-logs")) }
                jsonPath("$.rights[*].type") { value(contains("access", "correction", "erasure", "nomination", "grievance")) }
                jsonPath("$.rights[*].days") { value(contains(30, 30, 30, 30, 30)) }
            }
            mvc.get(RECORD) { with(scene.desk) }.andExpect { status { isForbidden() } }
        }

        @Test
        fun `each review keeps the records as they were, numbered in order, however the notice changes after`() {
            val scene = scenes.scene()

            mvc
                .post(REVIEWS) { scenes.sendJson(this, scene.admin, mapOf("note" to "Checked with the processors' list.")) }
                .andExpect {
                    status { isCreated() }
                    header { string("Location", "$REVIEWS/1") }
                    jsonPath("$.number") { value(1) }
                    jsonPath("$.note") { value("Checked with the processors' list.") }
                    jsonPath("$.record.notice.version") { value(1) }
                }
            scenes.publishNotice(scene.admin, ifMatch = 1)
            mvc.post(REVIEWS) { scenes.sendJson(this, scene.admin, mapOf<String, Any>()) }.andExpect {
                status { isCreated() }
                jsonPath("$.number") { value(2) }
                jsonPath("$.note") { doesNotExist() }
                jsonPath("$.record.notice.version") { value(2) }
            }

            mvc.get(REVIEWS) { with(scene.admin) }.andExpect {
                jsonPath("$.items[*].number") { value(contains(2, 1)) }
            }
            mvc.get("$REVIEWS/1") { with(scene.admin) }.andExpect {
                status { isOk() }
                jsonPath("$.record.notice.version") { value(1) }
            }
            mvc.get("$REVIEWS/3") { with(scene.admin) }.andExpect { status { isNotFound() } }
            mvc.get("$REVIEWS/1") { with(scenes.scene().admin) }.andExpect { status { isNotFound() } }
            scenes.audited(scene.lab).map { it.first }.filter { it == "consent.processing.reviewed" }.size shouldBe 2
        }

        @Test
        fun `the processing description that ships is valid, and one that leaves something out stops the server`() {
            val shipped = ProcessingDescriptionFile.read(ClassPathResource("consent/processing.yaml"))
            shipped.confirmed shouldBe false
            shipped.processors.map { it.name } shouldContain "Amazon Web Services"

            val broken =
                ClassPathResource("consent/processing.yaml")
                    .getContentAsString(Charsets.UTF_8)
                    .replace("  - name: Amazon Web Services", "  - name: \" \"")
                    .replace("confirmed: false", "confirmed: false\nowner: nobody")
            shouldThrow<IllegalStateException> {
                ProcessingDescriptionFile.read(ByteArrayResource(broken.toByteArray(), "a processing description"))
            }.message shouldContain "can't be read"
            shouldThrow<IllegalStateException> {
                ProcessingDescriptionFile.read(
                    ByteArrayResource(broken.replace("\nowner: nobody", "").toByteArray(), "a processing description"),
                )
            }.message shouldContain "processors[1].name is blank"
        }

        private companion object {
            const val RECORD = "/api/v1/consent/processing-record"
            const val REVIEWS = "/api/v1/consent/processing-reviews"
        }
    }
