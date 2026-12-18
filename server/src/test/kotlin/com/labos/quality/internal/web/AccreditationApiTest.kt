package com.labos.quality.internal.web

import com.jayway.jsonpath.JsonPath
import com.labos.catalog.TestId
import com.labos.platform.StandardRole
import com.labos.quality.Accreditations
import com.labos.test.IntegrationTest
import com.labos.test.TestLabs
import com.labos.test.TestTenant
import com.labos.test.asAdmin
import com.labos.test.csrfToken
import com.labos.testkit.Verifies
import io.kotest.matchers.collections.shouldContainAll
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import org.hamcrest.Matchers.contains
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.HttpMethod
import org.springframework.http.MediaType
import org.springframework.mock.web.MockMultipartFile
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.ResultActionsDsl
import org.springframework.test.web.servlet.delete
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.multipart
import org.springframework.test.web.servlet.post
import org.springframework.test.web.servlet.put
import org.springframework.test.web.servlet.request.RequestPostProcessor
import org.springframework.transaction.support.TransactionTemplate
import tools.jackson.databind.json.JsonMapper
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.time.LocalDate
import java.util.UUID
import javax.imageio.ImageIO

/** NABL symbol control (ADR-084): a site's accreditation, its symbol, suspension and scope. An invented certificate. */
@IntegrationTest
internal class AccreditationApiTest
    @Autowired
    constructor(
        private val mvc: MockMvc,
        private val labs: TestLabs,
        private val accreditations: Accreditations,
        private val transactions: TransactionTemplate,
        private val json: JsonMapper,
    ) {
        @Test
        @Verifies("REQ-QUAL-007")
        fun `a site's accreditation has its certificate and dates, a PNG symbol, and can be suspended`() {
            val lab = setUp()
            add(lab.quality, lab.tenant, "not a number!", FROM, UNTIL).andExpect {
                status { isBadRequest() }
                jsonPath("$.errors[*].field") { value(contains("certificateNumber")) }
            }
            add(lab.quality, lab.tenant, "MC-0001", UNTIL, FROM).andExpect {
                jsonPath("$.errors[*].field") { value(contains("validUntil")) }
            }
            add(lab.signatory, lab.tenant, "MC-0001", FROM, UNTIL).andExpect { status { isForbidden() } }
            val id = added(lab)
            add(lab.quality, lab.tenant, "MC-0002", FROM, UNTIL).andExpect {
                status { isConflict() }
                jsonPath("$.code") { value("QUALITY_ACCREDITATION_EXISTS") }
            }
            // Until the symbol is uploaded, a report claims nothing.
            claimToday(lab.tenant).shouldBeNull()

            upload(lab.quality, id, 1, "not a png".toByteArray()).andExpect { jsonPath("$.errors[0].code") { value("Type") } }
            upload(lab.quality, id, 1, png(2400)).andExpect { jsonPath("$.errors[0].code") { value("Size") } }
            upload(lab.quality, id, 1, png(80)).andExpect {
                status { isOk() }
                jsonPath("$.symbol") { value(true) }
                jsonPath("$.status") { value("valid") }
            }
            claimToday(lab.tenant).shouldNotBeNull().certificateNumber shouldBe "MC-0001"

            suspend(lab.quality, id, version = 2, reason = "").andExpect { jsonPath("$.errors[0].field") { value("reason") } }
            suspend(lab.quality, id, version = 2, reason = "Suspended pending a surveillance assessment").andExpect {
                jsonPath("$.status") { value("suspended") }
            }
            claimToday(lab.tenant).shouldBeNull()
            lift(lab.quality, id, version = 3).andExpect { jsonPath("$.status") { value("valid") } }
            change(lab.quality, id, version = 4, from = FROM.minusYears(3), until = FROM.minusYears(1)).andExpect {
                jsonPath("$.status") { value("expired") }
            }
            claimToday(lab.tenant).shouldBeNull()
            mvc.get(ACCREDITATIONS) { with(lab.signatory) }.andExpect { jsonPath("$.items[0].certificateNumber") { value("MC-0001") } }
            labs.audited(lab.tenant, "quality") shouldContainAll
                listOf(
                    "quality.accreditation.added",
                    "quality.accreditation.symbol-uploaded",
                    "quality.accreditation.suspended",
                    "quality.accreditation.suspension-lifted",
                    "quality.accreditation.changed",
                )
        }

        @Test
        @Verifies("REQ-QUAL-008")
        fun `the scope is a list of the lab's tests, keeping when each was added and removed`() {
            val lab = setUp()
            val id = added(lab)
            upload(lab.quality, id, 1, png(80)).andExpect { status { isOk() } }
            setScope(lab.quality, id, 2, listOf(UUID.randomUUID())).andExpect { jsonPath("$.errors[0].code") { value("Unknown") } }
            setScope(lab.quality, id, 2, listOf(lab.cbc, lab.abo)).andExpect {
                status { isOk() }
                jsonPath("$.scope[*].test.code") { value(contains("ABO", "CBC")) }
            }
            setScope(lab.quality, id, 3, listOf(lab.cbc)).andExpect {
                jsonPath("$.scope[*].test.code") { value(contains("CBC")) }
                jsonPath("$.removed[*].test.code") { value(contains("ABO")) }
                jsonPath("$.removed[0].removedAt") { exists() }
            }
            setScope(lab.quality, id, 3, listOf(lab.abo)).andExpect { status { isPreconditionFailed() } }
            claimToday(lab.tenant).shouldNotBeNull().scope shouldBe setOf(TestId(lab.cbc))
            labs.audited(lab.tenant, "quality") shouldContainAll listOf("quality.accreditation.scope-changed")
        }

        private fun setUp(): AccreditationLab {
            val priced = labs.withPricedTests()
            return AccreditationLab(
                tenant = priced.tenant,
                quality = labs.staff(priced.tenant, StandardRole.QUALITY_MANAGER),
                signatory = labs.staff(priced.tenant, StandardRole.SIGNATORY),
                cbc = priced.cbc,
                abo = priced.abo,
            )
        }

        private fun added(lab: AccreditationLab): UUID {
            val body = add(lab.quality, lab.tenant, "MC-0001", FROM, UNTIL).andExpect { status { isCreated() } }.andReturn().response
            return UUID.fromString(JsonPath.read(body.contentAsString, "$.id"))
        }

        private fun claimToday(tenant: TestTenant) =
            tenant.asAdmin { transactions.execute { accreditations.forReport(tenant.siteId, LocalDate.now()) } }

        private fun add(
            staff: RequestPostProcessor,
            tenant: TestTenant,
            certificate: String,
            from: LocalDate,
            until: LocalDate,
        ): ResultActionsDsl =
            mvc.post(ACCREDITATIONS) {
                with(staff)
                with(csrfToken())
                header("Idempotency-Key", UUID.randomUUID().toString())
                contentType = MediaType.APPLICATION_JSON
                content =
                    json.writeValueAsString(
                        mapOf(
                            "siteId" to tenant.siteId.value,
                            "certificateNumber" to certificate,
                            "validFrom" to from,
                            "validUntil" to until,
                        ),
                    )
            }

        private fun change(
            staff: RequestPostProcessor,
            id: UUID,
            version: Int,
            from: LocalDate,
            until: LocalDate,
        ): ResultActionsDsl =
            mvc.put("$ACCREDITATIONS/$id") {
                with(staff)
                with(csrfToken())
                header("If-Match", "\"$version\"")
                contentType = MediaType.APPLICATION_JSON
                content = json.writeValueAsString(mapOf("certificateNumber" to "MC-0001", "validFrom" to from, "validUntil" to until))
            }

        private fun upload(
            staff: RequestPostProcessor,
            id: UUID,
            version: Int,
            content: ByteArray,
        ): ResultActionsDsl =
            mvc.multipart(HttpMethod.PUT, "$ACCREDITATIONS/$id/symbol") {
                file(MockMultipartFile("file", "symbol.png", "image/png", content))
                with(staff)
                with(csrfToken())
                header("If-Match", "\"$version\"")
            }

        private fun suspend(
            staff: RequestPostProcessor,
            id: UUID,
            version: Int,
            reason: String,
        ): ResultActionsDsl =
            mvc.put("$ACCREDITATIONS/$id/suspension") {
                with(staff)
                with(csrfToken())
                header("If-Match", "\"$version\"")
                contentType = MediaType.APPLICATION_JSON
                content = json.writeValueAsString(mapOf("reason" to reason))
            }

        private fun lift(
            staff: RequestPostProcessor,
            id: UUID,
            version: Int,
        ): ResultActionsDsl =
            mvc.delete("$ACCREDITATIONS/$id/suspension") {
                with(staff)
                with(csrfToken())
                header("If-Match", "\"$version\"")
            }

        private fun setScope(
            staff: RequestPostProcessor,
            id: UUID,
            version: Int,
            tests: List<UUID>,
        ): ResultActionsDsl =
            mvc.put("$ACCREDITATIONS/$id/scope") {
                with(staff)
                with(csrfToken())
                header("If-Match", "\"$version\"")
                contentType = MediaType.APPLICATION_JSON
                content = json.writeValueAsString(mapOf("testIds" to tests))
            }

        /** An invented square PNG [side] pixels a side, standing in for a symbol. */
        private fun png(side: Int): ByteArray =
            ByteArrayOutputStream().use { out ->
                ImageIO.write(BufferedImage(side, side, BufferedImage.TYPE_INT_RGB), "png", out)
                out.toByteArray()
            }

        private data class AccreditationLab(
            val tenant: TestTenant,
            val quality: RequestPostProcessor,
            val signatory: RequestPostProcessor,
            val cbc: UUID,
            val abo: UUID,
        )

        private companion object {
            const val ACCREDITATIONS = "/api/v1/quality/accreditations"
            val FROM: LocalDate = LocalDate.now().minusYears(1)
            val UNTIL: LocalDate = LocalDate.now().plusYears(1)
        }
    }
