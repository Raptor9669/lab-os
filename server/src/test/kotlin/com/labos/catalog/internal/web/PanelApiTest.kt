package com.labos.catalog.internal.web

import com.jayway.jsonpath.JsonPath
import com.labos.platform.StandardRole
import com.labos.test.IntegrationTest
import com.labos.test.TestLabs
import com.labos.test.csrfToken
import com.labos.testkit.Verifies
import io.kotest.matchers.collections.shouldContainExactly
import org.hamcrest.Matchers.contains
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.ResultActionsDsl
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import org.springframework.test.web.servlet.put
import org.springframework.test.web.servlet.request.RequestPostProcessor
import tools.jackson.databind.json.JsonMapper
import java.util.UUID

/** The lab's panels of tests (ADR-113). */
@IntegrationTest
internal class PanelApiTest
    @Autowired
    constructor(
        private val mvc: MockMvc,
        private val labs: TestLabs,
        private val json: JsonMapper,
    ) {
        @Test
        @Verifies("REQ-CATL-015")
        fun `the admin makes a panel of the lab's tests, and staff who see the tests see it`() {
            val lab = labs.tenants.create()
            val cbc = labs.catalog.orderable(lab, "CBC", "Complete blood count")
            val abo = labs.catalog.orderable(lab, "ABO", "Blood group")
            val admin = labs.staff(lab, StandardRole.LAB_ADMIN)
            val key = UUID.randomUUID()

            repeat(2) {
                create(admin, "lft", "Liver function tests", listOf(cbc, abo), key).andExpect {
                    status { isCreated() }
                    header { string("ETag", "\"0\"") }
                    header { exists("Location") }
                    jsonPath("$.code") { value("LFT") }
                    jsonPath("$.name") { value("Liver function tests") }
                    jsonPath("$.status") { value("active") }
                    jsonPath("$.orderable") { value(true) }
                    jsonPath("$.tests[*].code") { value(contains("CBC", "ABO")) }
                    jsonPath("$.tests[1].name") { value("Blood group") }
                }
            }
            mvc.get(PANELS) { with(labs.staff(lab, StandardRole.TECHNOLOGIST)) }.andExpect {
                status { isOk() }
                jsonPath("$.items[*].code") { value(contains("LFT")) }
            }
            mvc.get(PANELS) { with(labs.staff(lab, StandardRole.FRONT_DESK)) }.andExpect { status { isForbidden() } }
            mvc.get(PANELS) { with(labs.staff(labs.tenants.create(), StandardRole.LAB_ADMIN)) }.andExpect {
                jsonPath("$.items.length()") { value(0) }
            }
            labs.audited(lab, "catalog.panel") shouldContainExactly listOf("catalog.panel.created")
        }

        @Test
        @Verifies("REQ-CATL-015")
        fun `a panel names each thing it can't accept, and only the admin keeps panels`() {
            val lab = labs.tenants.create()
            val cbc = labs.catalog.orderable(lab, "CBC")
            val draftOnly = labs.catalog.draft(lab, "ESR")
            val admin = labs.staff(lab, StandardRole.LAB_ADMIN)
            create(admin, "HC", "Health check", listOf(cbc, labs.catalog.orderable(lab, "ABO")))

            create(admin, "hc", "Again", listOf(cbc, labs.catalog.orderable(lab, "TSH"))).andExpect {
                status { isBadRequest() }
                jsonPath("$.code") { value("CATALOG_PANEL_INVALID") }
                jsonPath("$.errors[0].field") { value("code") }
                jsonPath("$.errors[0].code") { value("Taken") }
            }
            create(admin, "P1", "  ", listOf(cbc, draftOnly, cbc)).andExpect {
                status { isBadRequest() }
                jsonPath("$.errors[*].field") { value(contains("name", "testIds[1]", "testIds[2]")) }
                jsonPath("$.errors[*].code") { value(contains("Required", "NotOrderable", "Duplicate")) }
            }
            create(admin, "P2", "One test", listOf(cbc)).andExpect { jsonPath("$.errors[0].code") { value("Size") } }
            create(admin, "bad code", "Name", listOf(cbc, draftOnly)).andExpect { jsonPath("$.errors[0].field") { value("code") } }
            create(labs.staff(lab, StandardRole.SIGNATORY), "P3", "Name", listOf(cbc, draftOnly)).andExpect { status { isForbidden() } }
            labs.audited(lab, "catalog.panel") shouldContainExactly listOf("catalog.panel.created")
        }

        @Test
        @Verifies("REQ-CATL-015")
        fun `the admin changes and retires a panel at its version, and a retired one is no longer in use`() {
            val lab = labs.tenants.create()
            val cbc = labs.catalog.orderable(lab, "CBC")
            val abo = labs.catalog.orderable(lab, "ABO")
            val tsh = labs.catalog.orderable(lab, "TSH")
            val admin = labs.staff(lab, StandardRole.LAB_ADMIN)
            val made = id(create(admin, "HC", "Health check", listOf(cbc, abo)))

            change(admin, made, "\"0\"", "Health check plus", listOf(tsh, cbc, abo)).andExpect {
                status { isOk() }
                header { string("ETag", "\"1\"") }
                jsonPath("$.name") { value("Health check plus") }
                jsonPath("$.tests[*].code") { value(contains("TSH", "CBC", "ABO")) }
            }
            change(admin, made, "\"0\"", "Stale", listOf(cbc, abo)).andExpect { status { isPreconditionFailed() } }

            change(admin, made, "\"1\"", "Health check plus", listOf(tsh, cbc, abo), status = "retired").andExpect {
                jsonPath("$.status") { value("retired") }
                jsonPath("$.orderable") { value(false) }
            }
            mvc.get("$PANELS/${UUID.randomUUID()}") { with(admin) }.andExpect { status { isNotFound() } }
            labs.audited(lab, "catalog.panel") shouldContainExactly
                listOf("catalog.panel.created", "catalog.panel.changed", "catalog.panel.retired")
        }

        private fun create(
            staff: RequestPostProcessor,
            code: String,
            name: String,
            tests: List<UUID>,
            key: UUID = UUID.randomUUID(),
        ): ResultActionsDsl =
            mvc.post(PANELS) {
                with(staff)
                with(csrfToken())
                header("Idempotency-Key", key)
                contentType = MediaType.APPLICATION_JSON
                content = json.writeValueAsString(mapOf("code" to code, "name" to name, "testIds" to tests))
            }

        private fun change(
            staff: RequestPostProcessor,
            id: UUID,
            ifMatch: String,
            name: String,
            tests: List<UUID>,
            status: String = "active",
        ): ResultActionsDsl =
            mvc.put("$PANELS/$id") {
                with(staff)
                with(csrfToken())
                header("If-Match", ifMatch)
                contentType = MediaType.APPLICATION_JSON
                content = json.writeValueAsString(mapOf("name" to name, "testIds" to tests, "status" to status))
            }

        private fun id(result: ResultActionsDsl): UUID = UUID.fromString(JsonPath.read(result.andReturn().response.contentAsString, "$.id"))

        private companion object {
            const val PANELS = "/api/v1/catalog/panels"
        }
    }
