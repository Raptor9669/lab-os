package com.labos.test

import com.jayway.jsonpath.JsonPath
import com.labos.platform.StandardRole
import org.awaitility.Awaitility.await
import org.springframework.http.MediaType
import org.springframework.stereotype.Component
import org.springframework.test.web.servlet.MockHttpServletRequestDsl
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.post
import org.springframework.test.web.servlet.put
import org.springframework.test.web.servlet.request.RequestPostProcessor
import tools.jackson.databind.json.JsonMapper
import java.time.Duration
import java.util.UUID

/** A sample the lab accepted: its ID, and the sample ID on its label. */
data class AcceptedTube(
    val specimenId: UUID,
    val sampleId: String,
)

/**
 * Analyzers, their mappings and accepted samples for tests, made through the API as the lab's
 * staff make them (ADR-043). Invented data only.
 */
@Component
class TestInstruments(
    private val mvc: MockMvc,
    private val labs: TestLabs,
    private val json: JsonMapper,
) {
    /** The settings of an analyzer [device] reaches, as the lab admin enters them. */
    fun settings(
        device: UUID,
        name: String = "Haematology 1",
        mode: String = "connect",
        host: String = "192.168.1.60",
        port: Int = ANALYZER_PORT,
    ): Map<String, Any> =
        mapOf(
            "name" to name,
            "make" to "Make",
            "model" to "Model",
            "deviceId" to device,
            "link" to mapOf("mode" to mode, "host" to host, "port" to port),
            "dialect" to "lis02-a2",
        )

    /** An analyzer [admin] added on [device], in validation. */
    fun analyzer(
        admin: RequestPostProcessor,
        device: UUID,
        name: String = "Haematology 1",
    ): UUID = id(mvc.post(ANALYZERS) { sendJson(admin, settings(device, name)) }.andExpect { status { isCreated() } }.andReturn())

    /** [admin]'s mapping of [analyzer]'s [code] to [test]'s [parameter], approved by [signatory]. */
    fun approvedMapping(
        admin: RequestPostProcessor,
        signatory: RequestPostProcessor,
        analyzer: UUID,
        code: String,
        test: UUID,
        parameter: String = "HB",
    ): UUID {
        val mapping =
            id(
                mvc
                    .post("$ANALYZERS/$analyzer/test-mappings") {
                        sendJson(admin, mapOf("code" to code, "testId" to test, "parameterCode" to parameter))
                    }.andExpect { status { isCreated() } }
                    .andReturn(),
            )
        mvc
            .put("/api/v1/instruments/test-mappings/$mapping/approval") {
                with(signatory)
                with(csrfToken())
                header("If-Match", "\"1\"")
            }.andExpect { status { isOk() } }
        return mapping
    }

    /** Approves [analyzer]'s interface validation as [signatory], from its [version]: it goes live. */
    fun approveInterface(
        signatory: RequestPostProcessor,
        analyzer: UUID,
        version: Int = 1,
    ) {
        mvc
            .put("$ANALYZERS/$analyzer/interface-validation") {
                with(signatory)
                with(csrfToken())
                header("If-Match", "\"$version\"")
                contentType = MediaType.APPLICATION_JSON
                content = json.writeValueAsString(mapOf("evidence" to "Ten samples run on the analyzer matched the values received."))
            }.andExpect { status { isOk() } }
    }

    /** A sample of a visit for [tests] at the lab's main site, for [patient] or a new one, labelled, collected, received and accepted. */
    fun acceptedSample(
        tenant: TestTenant,
        vararg tests: UUID,
        patient: UUID? = null,
        priority: String = "routine",
    ): AcceptedTube {
        val tube = receivedSample(tenant, *tests, patient = patient, priority = priority)
        step(labs.staff(tenant, StandardRole.TECHNOLOGIST), tube.specimenId, "acceptance")
        return tube
    }

    /** A sample of a visit for [tests] at the lab's main site, for [patient] or a new one, labelled, collected and received. */
    fun receivedSample(
        tenant: TestTenant,
        vararg tests: UUID,
        patient: UUID? = null,
        priority: String = "routine",
    ): AcceptedTube {
        val desk = labs.staff(tenant, StandardRole.FRONT_DESK)
        val visit = labs.visit(desk, patient ?: labs.patient(desk), tenant.siteId, *tests, priority = priority)
        val labels =
            mvc
                .post(SPECIMENS) { sendJson(desk, mapOf("visitId" to visit)) }
                .andExpect { status { isCreated() } }
                .andReturn()
                .response.contentAsString
        val specimen = UUID.fromString(JsonPath.read(labels, "$.items[0].id"))
        step(labs.staff(tenant, StandardRole.PHLEBOTOMIST), specimen, "collection")
        step(labs.staff(tenant, StandardRole.TECHNOLOGIST), specimen, "receipt")
        return AcceptedTube(specimen, JsonPath.read(labels, "$.items[0].sampleId"))
    }

    /** Waits until instruments has heard of [tube]'s acceptance, so results for it match. */
    fun awaitAccepted(tube: AcceptedTube) {
        await().atMost(WAIT).until {
            TestDatabase.ownerConnection().use { connection ->
                connection.prepareStatement("select 1 from instruments.accepted_sample where specimen_id = ?").use { statement ->
                    statement.setObject(1, tube.specimenId)
                    statement.executeQuery().use { it.next() }
                }
            }
        }
    }

    private fun step(
        staff: RequestPostProcessor,
        specimen: UUID,
        step: String,
    ) {
        mvc
            .put("$SPECIMENS/$specimen/$step") {
                with(staff)
                with(csrfToken())
            }.andExpect { status { isOk() } }
    }

    private fun MockHttpServletRequestDsl.sendJson(
        staff: RequestPostProcessor,
        body: Map<String, Any?>,
    ) {
        with(staff)
        with(csrfToken())
        header("Idempotency-Key", UUID.randomUUID())
        contentType = MediaType.APPLICATION_JSON
        content = json.writeValueAsString(body)
    }

    private fun id(result: org.springframework.test.web.servlet.MvcResult): UUID =
        UUID.fromString(JsonPath.read(result.response.contentAsString, "$.id"))

    companion object {
        const val ANALYZERS = "/api/v1/instruments/analyzers"
        const val SPECIMENS = "/api/v1/specimen/specimens"
        const val ANALYZER_PORT = 5000
        private val WAIT: Duration = Duration.ofSeconds(10)
    }
}
