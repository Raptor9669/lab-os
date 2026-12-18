package com.labos.test

import com.jayway.jsonpath.JsonPath
import com.labos.connect.protocol.Channel
import com.labos.connect.protocol.EnrolmentRequest
import com.labos.connect.protocol.EnrolmentResponse
import com.labos.connect.protocol.PairingRequest
import com.labos.connect.protocol.PairingResult
import com.labos.connect.protocol.PairingStarted
import com.labos.connect.protocol.PairingStatus
import com.labos.connect.protocol.ProtocolCodec
import com.labos.platform.SiteId
import org.springframework.http.MediaType
import org.springframework.stereotype.Component
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.ResultActionsDsl
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import org.springframework.test.web.servlet.request.RequestPostProcessor
import tools.jackson.databind.json.JsonMapper
import java.net.URI
import java.security.KeyPair
import java.util.UUID

/**
 * Lab Connect devices and their printers, and signatories' signing helpers, for tests: enrolled,
 * paired and added through the API as staff do it.
 */
@Component
class TestDevices(
    private val mvc: MockMvc,
    private val json: JsonMapper,
) {
    private val codec = ProtocolCodec()

    /** A one-time code [admin] made for a device at [site], as the lab admin reads it out. */
    fun enrolmentCode(
        admin: RequestPostProcessor,
        site: SiteId,
        name: String = "Front desk PC",
    ): String =
        JsonPath.read(
            mvc
                .post(CODES) { sendJson(admin, mapOf("siteId" to site.value, "deviceName" to name)) }
                .andExpect { status { isCreated() } }
                .andReturn()
                .response.contentAsString,
            "$.code",
        )

    /** Enrols a device with [code] for [lab], as the agent does. */
    fun enrol(
        lab: String,
        code: String,
        keys: KeyPair = TestAgent.newKeys(),
    ): ResultActionsDsl =
        mvc.post(Channel.ENROLMENT_PATH) {
            contentType = MediaType.APPLICATION_JSON
            content = codec.write(EnrolmentRequest(lab, code, TestAgent.certificateRequest(keys)))
        }

    /** A device [admin] enrolled at [site] of [tenant], ready to connect. */
    fun agent(
        tenant: TestTenant,
        admin: RequestPostProcessor,
        site: SiteId = tenant.siteId,
        name: String = "Front desk PC",
    ): TestAgent {
        val keys = TestAgent.newKeys()
        val response =
            enrol(tenant.slug, enrolmentCode(admin, site, name), keys)
                .andExpect { status { isCreated() } }
                .andReturn()
                .response.contentAsString
        val enrolled = codec.read(response, EnrolmentResponse::class.java)
        return TestAgent(
            deviceId = enrolled.deviceId,
            keys = keys,
            chain = TestAgent.certificates(enrolled.certificate),
            trust = enrolled.channelTrust?.let { TestAgent.certificates(it).single() },
            channelUrl = URI(enrolled.channelUrl),
        )
    }

    /**
     * A signing helper paired for the signatory signed in as [signatory] at [tenant], as the helper
     * pairs: it asks for a code, the signatory enters it in the staff web, and it collects its
     * certificate (ADR-049).
     */
    fun signingHelper(
        tenant: TestTenant,
        signatory: RequestPostProcessor,
        name: String = "Pathology room PC",
        keys: KeyPair = TestAgent.newKeys(),
    ): TestAgent {
        val started = startPairing(tenant.slug, keys)
        mvc
            .post(SIGNING_HELPERS) { sendJson(signatory, mapOf("code" to started.code, "name" to name)) }
            .andExpect { status { isCreated() } }
        val result = pairingResult(tenant.slug, started.pairingId)
        check(result.status == PairingStatus.PAIRED) { "The helper wasn't paired: ${result.status}" }
        return TestAgent(
            deviceId = checkNotNull(result.deviceId),
            keys = keys,
            chain = TestAgent.certificates(checkNotNull(result.certificate)),
            trust = result.channelTrust?.let { TestAgent.certificates(it).single() },
            channelUrl = URI(checkNotNull(result.channelUrl)),
        )
    }

    /** Asks for a pairing code for [lab], as the signing helper does. */
    fun startPairing(
        lab: String,
        keys: KeyPair = TestAgent.newKeys(),
    ): PairingStarted =
        codec.read(
            mvc
                .post(Channel.PAIRING_PATH) {
                    contentType = MediaType.APPLICATION_JSON
                    content = codec.write(PairingRequest(lab, TestAgent.certificateRequest(keys)))
                }.andExpect { status { isCreated() } }
                .andReturn()
                .response.contentAsString,
            PairingStarted::class.java,
        )

    /** Where pairing [pairingId] for [lab] stands, as the helper polls it. */
    fun pairingResult(
        lab: String,
        pairingId: UUID,
    ): PairingResult =
        codec.read(
            mvc
                .get("${Channel.PAIRING_PATH}/$lab/$pairingId")
                .andExpect { status { isOk() } }
                .andReturn()
                .response.contentAsString,
            PairingResult::class.java,
        )

    /** A label printer [admin] added to [device], which it reaches at [host]:[port]. */
    fun printer(
        admin: RequestPostProcessor,
        device: UUID,
        name: String = "Desk label printer",
        language: String = "zpl",
        host: String = "192.168.1.50",
        port: Int = PRINTER_PORT,
    ): UUID =
        UUID.fromString(
            JsonPath.read(
                mvc
                    .post("/api/v1/connect/devices/$device/printers") {
                        sendJson(admin, mapOf("name" to name, "language" to language, "host" to host, "port" to port))
                    }.andExpect { status { isCreated() } }
                    .andReturn()
                    .response.contentAsString,
                "$.id",
            ),
        )

    /** A report printer: the print queue [queue] on [device]'s PC (ADR-082). */
    fun reportPrinter(
        admin: RequestPostProcessor,
        device: UUID,
        name: String = "Reception laser",
        queue: String = name,
        tray: String? = "Tray 2",
    ): UUID =
        UUID.fromString(
            JsonPath.read(
                mvc
                    .post("/api/v1/connect/devices/$device/printers") {
                        sendJson(admin, mapOf("name" to name, "kind" to "report", "queue" to queue, "tray" to tray))
                    }.andExpect { status { isCreated() } }
                    .andReturn()
                    .response.contentAsString,
                "$.id",
            ),
        )

    private fun org.springframework.test.web.servlet.MockHttpServletRequestDsl.sendJson(
        staff: RequestPostProcessor,
        body: Map<String, Any?>,
    ) {
        with(staff)
        with(csrfToken())
        header("Idempotency-Key", UUID.randomUUID())
        contentType = MediaType.APPLICATION_JSON
        content = json.writeValueAsString(body)
    }

    companion object {
        const val CODES = "/api/v1/connect/enrolment-codes"
        const val SIGNING_HELPERS = "/api/v1/connect/signing-helpers"
        const val PRINTER_PORT = 9100
    }
}
