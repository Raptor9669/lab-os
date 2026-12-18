package com.labos.test

import com.jayway.jsonpath.JsonPath
import com.labos.platform.Actor
import com.labos.platform.ActorContext
import com.labos.platform.DeviceId
import com.labos.platform.StandardRole
import com.labos.platform.TenantContext
import com.labos.reporting.ReportId
import com.labos.reporting.internal.app.CompleteSignBatch
import com.labos.reporting.internal.app.PrepareSignBatch
import com.labos.reporting.internal.app.RegisterSigningCertificate
import com.labos.reporting.internal.app.ReportSignature
import com.labos.reporting.internal.signing.LocalSigningPki
import com.labos.reporting.internal.signing.SigningPki
import org.awaitility.Awaitility.await
import org.springframework.http.MediaType
import org.springframework.stereotype.Component
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.put
import tools.jackson.databind.json.JsonMapper
import java.security.KeyPair
import java.security.Signature
import java.security.cert.X509Certificate
import java.time.Duration
import java.time.Instant
import java.util.UUID

/** A report as the queue lists it: its ID, and its visit's. */
data class ReadyReport(
    val id: UUID,
    val visitId: UUID,
)

/**
 * Reports signed for tests that start from one, such as delivery's: a CBC validated for a visit,
 * then signed by a registered signatory through their signing helper, with the local PKI standing in
 * for India's and a key in memory for the DSC token, at a site whose Lab Connect PC is online.
 * Invented patients and values, placeholder ranges: not a medical report.
 */
@Component
internal class TestReports(
    private val mvc: MockMvc,
    private val labs: TestLabs,
    private val instruments: TestInstruments,
    private val results: TestResults,
    private val devices: TestDevices,
    private val json: JsonMapper,
    private val registerCertificate: RegisterSigningCertificate,
    private val prepare: PrepareSignBatch,
    private val complete: CompleteSignBatch,
    signingPki: SigningPki,
) {
    private val pki = signingPki as LocalSigningPki
    private val keys: KeyPair = LocalSigningPki.newRsaKeyPair()

    /** A lab whose site has given the details its reports print; its CBC [sensitive], if asked, as a stand-in for an HIV test. */
    fun lab(sensitive: Boolean = false): ResultsLab = results.lab(sensitiveCbc = sensitive).also(::giveSiteDetails)

    /**
     * A visit of [patient]'s at [lab] with a test validated, once its report is ready: the CBC with
     * normal values unless [test], of [code], with [values] by parameter, is given.
     */
    fun ready(
        lab: ResultsLab,
        patient: UUID,
        test: UUID = lab.cbc,
        code: String = "CBC",
        values: List<Pair<String, String>> = listOf("HB" to "13.1", "TLC" to "7.50"),
    ): ReadyReport {
        val tube = instruments.acceptedSample(lab.tenant, test, patient = patient)
        val result = results.await(lab.bench, tube.sampleId, count = 1).getValue(code)
        values.forEachIndexed { index, (parameter, value) ->
            results.enter(lab.bench, result, parameter, version = index + 1, value = value).andExpect { status { isOk() } }
        }
        results.validate(lab.bench, result, version = values.size + 1).andExpect { status { isOk() } }
        val viewer = labs.staff(lab.tenant, StandardRole.SIGNATORY)
        var body = ""
        await().atMost(WAIT).until {
            body = mvc.get("$REPORTS?status=ready") { with(viewer) }.andReturn().response.contentAsString
            JsonPath.read<List<String>>(body, "$.items[*].visitId").isNotEmpty()
        }
        return ReadyReport(
            UUID.fromString(JsonPath.read(body, "$.items[0].id")),
            UUID.fromString(JsonPath.read(body, "$.items[0].visitId")),
        )
    }

    /** Signs [report] at [lab]: the signed version's ID. */
    fun sign(
        lab: ResultsLab,
        report: UUID,
    ): UUID {
        val signatory = labs.registeredSignatoryMember(lab.tenant)
        lab.tenant.actAs(signatory, deviceId = null) { registerCertificate.register(listOf(certificate)) }
        devices.agent(lab.tenant, labs.staff(lab.tenant, StandardRole.LAB_ADMIN)).connect().use { sitePc ->
            sitePc.hello()
            val helper = devices.signingHelper(lab.tenant, labs.signIn.asStaff(lab.tenant, signatory))
            helper.connect().use { channel ->
                channel.hello()
                val device = DeviceId(helper.deviceId)
                val batch = lab.tenant.actAs(signatory, device) { prepare.prepare(listOf(ReportId(report))) }
                val done =
                    lab.tenant.actAs(signatory, device) {
                        complete.complete(batch.id, certificate, batch.items.map { ReportSignature(it.reportId, sign(it.toBeSigned)) })
                    }
                return done.authorised.single().versionId.value
            }
        }
    }

    private val certificate: X509Certificate by lazy {
        pki.issueSignatory("FIXTURE SIGNATORY", keys.public, notBefore = Instant.now().minusSeconds(HOUR))
    }

    private fun sign(data: ByteArray): ByteArray =
        Signature.getInstance("SHA256withRSA").run {
            initSign(keys.private)
            update(data)
            sign()
        }

    private fun giveSiteDetails(lab: ResultsLab) {
        mvc
            .put("/api/v1/platform/sites/${lab.tenant.siteId.value}/details") {
                with(labs.staff(lab.tenant, StandardRole.LAB_ADMIN))
                with(csrfToken())
                header("If-Match", "\"1\"")
                contentType = MediaType.APPLICATION_JSON
                content =
                    json.writeValueAsString(mapOf("address" to "12 Fixture Road\nGurugram 122001", "registrationNumber" to "HR/GGN/0001"))
            }.andExpect { status { isOk() } }
    }

    private fun <T> TestTenant.actAs(
        member: TestStaffMember,
        deviceId: DeviceId?,
        block: () -> T,
    ): T = TenantContext.runAs(tenantId) { ActorContext.runAs(Actor.user(member.userId, deviceId = deviceId), block) }

    private companion object {
        const val REPORTS = "/api/v1/reporting/reports"
        const val HOUR = 3600L
        val WAIT: Duration = Duration.ofSeconds(10)
    }
}
