package com.labos.reporting.internal.app

import com.jayway.jsonpath.JsonPath
import com.labos.platform.Actor
import com.labos.platform.ActorContext
import com.labos.platform.DeviceId
import com.labos.platform.StandardRole
import com.labos.platform.TenantContext
import com.labos.platform.UserId
import com.labos.reporting.ReportId
import com.labos.reporting.internal.domain.AwaitingCoSignature
import com.labos.reporting.internal.domain.CoSigningOutdated
import com.labos.reporting.internal.domain.InvalidSignBatch
import com.labos.reporting.internal.domain.SigningBlocked
import com.labos.reporting.internal.signing.LocalSigningPki
import com.labos.reporting.internal.signing.SigningPki
import com.labos.test.IntegrationTest
import com.labos.test.ResultsLab
import com.labos.test.TestChannel
import com.labos.test.TestDevices
import com.labos.test.TestInstruments
import com.labos.test.TestLabs
import com.labos.test.TestResults
import com.labos.test.TestStaffMember
import com.labos.test.csrfToken
import com.labos.test.golden.RenderedPdf
import com.labos.testkit.Verifies
import eu.europa.esig.dss.enumerations.Indication
import eu.europa.esig.dss.enumerations.SignatureLevel
import eu.europa.esig.dss.model.InMemoryDocument
import eu.europa.esig.dss.model.x509.CertificateToken
import eu.europa.esig.dss.spi.validation.CommonCertificateVerifier
import eu.europa.esig.dss.spi.x509.CommonTrustedCertificateSource
import eu.europa.esig.dss.validation.SignedDocumentValidator
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainAll
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import org.awaitility.Awaitility.await
import org.hamcrest.Matchers.containsString
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import org.springframework.test.web.servlet.put
import org.springframework.test.web.servlet.request.RequestPostProcessor
import tools.jackson.databind.json.JsonMapper
import java.security.KeyPair
import java.security.Signature
import java.security.cert.X509Certificate
import java.time.Duration
import java.time.Instant
import java.util.UUID

/**
 * Co-signing a report whose tests span two signatories' subjects (ADR-106): a blood count a
 * pathologist signs and a biochemistry test a biochemist signs, each through their own signing
 * helper, with the local PKI standing in for India's and a key in memory for their DSC tokens.
 * Invented patients and values, placeholder ranges: not a medical report.
 */
@IntegrationTest
internal class CoSignReportsTest
    @Autowired
    constructor(
        private val mvc: MockMvc,
        private val labs: TestLabs,
        private val instruments: TestInstruments,
        private val results: TestResults,
        private val json: JsonMapper,
        private val registerCertificate: RegisterSigningCertificate,
        private val prepare: PrepareSignBatch,
        private val complete: CompleteSignBatch,
        private val devices: TestDevices,
        pki: SigningPki,
    ) {
        private val pki = pki as LocalSigningPki
        private val keys: KeyPair = LocalSigningPki.newRsaKeyPair()
        private val certificate: X509Certificate by lazy {
            this.pki.issueSignatory("FIXTURE SIGNATORY", keys.public, notBefore = Instant.now().minusSeconds(HOUR))
        }

        @Test
        @Verifies("REQ-REPT-032")
        fun `a report across two subjects is signed by one signatory and authorised by the other's co-signature`() {
            val lab = mixedLab()
            val report = awaitReady(lab)
            val pathologist = signatory(lab, "pathology")
            val biochemist = signatory(lab, "biochemistry")
            val asPathologist = labs.signIn.asStaff(lab.tenant, pathologist.member)
            val asBiochemist = labs.signIn.asStaff(lab.tenant, biochemist.member)
            checkNeedsCoSignatory(lab, report, asPathologist, biochemist)

            sitePcOnline(lab).use {
                connected(lab, pathologist, biochemist) {
                    // Neither signs it alone, and no one co-signs their own report.
                    shouldThrow<SigningBlocked> { pathologist.act { prepare.prepare(listOf(ReportId(report))) } }
                    shouldThrow<InvalidSignBatch> {
                        pathologist.act { prepare.prepare(listOf(ReportId(report)), coSignatories = listOf(pathologist.member.userId)) }
                    }

                    val first = pathologist.sign(report, coSignatories = listOf(biochemist.member.userId))
                    first.authorised.shouldBeEmpty()
                    first.changed.shouldBeEmpty()
                    first.awaitingCoSignature shouldContainExactly listOf(ReportId(report))
                    checkWaitsForCoSignature(report, asPathologist, asBiochemist)
                    // The pathologist has signed: the report waits for the biochemist, and for no one else.
                    shouldThrow<AwaitingCoSignature> { pathologist.act { prepare.prepare(listOf(ReportId(report))) } }

                    val second = biochemist.sign(report)
                    second.awaitingCoSignature.shouldBeEmpty()
                    second.authorised.map { it.reportId } shouldContainExactly listOf(ReportId(report))
                }
            }

            checkCoSigned(report, asBiochemist)
            mvc.get("$REPORTS?forMyCoSignature=true") { with(asBiochemist) }.andExpect { jsonPath("$.items.length()") { value(0) } }
            labs.audited(lab.tenant, "reporting") shouldContainAll
                listOf("reporting.co-signing.started", "reporting.report.authorised", "reporting.sign-batch.completed")
        }

        /** [report] tells the pathologist which department a colleague must co-sign, and who their colleagues are. */
        private fun checkNeedsCoSignatory(
            lab: ResultsLab,
            report: UUID,
            asPathologist: RequestPostProcessor,
            biochemist: TestSignatory,
        ) {
            mvc.get("$REPORTS/$report") { with(asPathologist) }.andExpect {
                jsonPath("$.signing.eligible") { value(false) }
                jsonPath("$.signing.coSignatureFor[0]") { value("biochemistry") }
                jsonPath("$.coSigning") { doesNotExist() }
            }
            mvc.get(CO_SIGNATORIES) { with(asPathologist) }.andExpect {
                status { isOk() }
                jsonPath("$.items.length()") { value(1) }
                jsonPath("$.items[0].id") { value(biochemist.member.userId.value.toString()) }
                jsonPath("$.items[0].qualifications") { value("MD (Biochemistry)") }
            }
            mvc.get(CO_SIGNATORIES) { with(labs.staff(lab.tenant, StandardRole.TECHNOLOGIST)) }.andExpect { status { isForbidden() } }
        }

        /** [report], signed by the pathologist, is still ready, and is in the biochemist's queue for their co-signature. */
        private fun checkWaitsForCoSignature(
            report: UUID,
            asPathologist: RequestPostProcessor,
            asBiochemist: RequestPostProcessor,
        ) {
            mvc.get("$REPORTS/$report") { with(asPathologist) }.andExpect {
                jsonPath("$.status") { value("ready") }
                jsonPath("$.versions.length()") { value(0) }
                jsonPath("$.coSigning.mine") { value(false) }
                jsonPath("$.coSigning.signatures.length()") { value(2) }
                jsonPath("$.coSigning.signatures[0].departments[0]") { value("haematology") }
                jsonPath("$.coSigning.signatures[0].signedAt") { exists() }
                jsonPath("$.coSigning.signatures[1].departments[0]") { value("biochemistry") }
                jsonPath("$.coSigning.signatures[1].signedAt") { doesNotExist() }
            }
            mvc.get("$REPORTS?forMyCoSignature=true") { with(asPathologist) }.andExpect { jsonPath("$.items.length()") { value(0) } }
            mvc.get("$REPORTS?forMyCoSignature=true") { with(asBiochemist) }.andExpect {
                jsonPath("$.items.length()") { value(1) }
                jsonPath("$.items[0].id") { value(report.toString()) }
                jsonPath("$.items[0].coSigning.mine") { value(true) }
            }
        }

        /** [report] is authorised: one version, with both signatories' blocks and both signatures, named on its verification page. */
        private fun checkCoSigned(
            report: UUID,
            staff: RequestPostProcessor,
        ) {
            val details = mvc.get("$REPORTS/$report") { with(staff) }.andReturn().response.contentAsString
            JsonPath.read<String>(details, "$.status") shouldBe "authorised"
            JsonPath.read<String>(details, "$.versions[0].signedBy") shouldBe "Dr Fixture Signatory, Dr Fixture Signatory"
            JsonPath.read<Map<String, Any>>(details, "$").containsKey("coSigning") shouldBe false
            val versionId = JsonPath.read<String>(details, "$.versions[0].id")
            val pdf = mvc.get("$REPORTS/$report/versions/$versionId/pdf") { with(staff) }.andReturn().response.contentAsByteArray
            checkTwiceSigned(pdf)
            RenderedPdf.of(pdf).text.let {
                it shouldContain "Authorised by\nDr Fixture Signatory\nMD (Pathology)"
                it shouldContain "For Haematology"
                it shouldContain "Co-signed by\nDr Fixture Signatory\nMD (Biochemistry)"
                it shouldContain "For Biochemistry"
            }
            val page = "/r/" + JsonPath.read<String>(details, "$.versions[0].verificationUrl").substringAfterLast("/r/")
            mvc.get(page).andExpect { content { string(containsString("Dr Fixture Signatory, Dr Fixture Signatory")) } }
        }

        @Test
        @Verifies("REQ-REPT-032")
        fun `a co-signing a signatory cancels, or whose report has changed, is signed afresh`() {
            val lab = mixedLab()
            val report = awaitReady(lab)
            val pathologist = signatory(lab, "pathology")
            val biochemist = signatory(lab, "biochemistry")
            val asBiochemist = labs.signIn.asStaff(lab.tenant, biochemist.member)

            sitePcOnline(lab).use {
                connected(lab, pathologist, biochemist) {
                    cancel(asBiochemist, report, "Not waiting").andExpect { jsonPath("$.code") { value("REPORTING_NO_CO_SIGNING") } }
                    pathologist.sign(report, listOf(biochemist.member.userId)).awaitingCoSignature shouldContainExactly
                        listOf(ReportId(report))
                    // A batch made to co-sign it stops when the co-signing is cancelled meanwhile.
                    val stale = biochemist.act { prepare.prepare(listOf(ReportId(report))) }
                    cancel(asBiochemist, report, " ").andExpect {
                        jsonPath("$.code") { value("REPORTING_CO_SIGNING_CANCELLATION_INVALID") }
                    }
                    cancel(labs.staff(lab.tenant, StandardRole.TECHNOLOGIST), report, "Away").andExpect { status { isForbidden() } }
                    cancel(asBiochemist, report, "The biochemist is away this week").andExpect {
                        status { isOk() }
                        jsonPath("$.status") { value("ready") }
                        jsonPath("$.coSigning") { doesNotExist() }
                    }
                    biochemist.complete(stale).let {
                        it.authorised.shouldBeEmpty()
                        it.changed shouldContainExactly listOf(ReportId(report))
                    }

                    // Signed afresh, then the site's address is corrected: the report no longer prints what was signed.
                    pathologist.sign(report, listOf(biochemist.member.userId)).awaitingCoSignature shouldContainExactly
                        listOf(ReportId(report))
                    giveSiteDetails(lab, address = "14 Fixture Road\nGurugram 122001", version = 2)
                    shouldThrow<CoSigningOutdated> { biochemist.act { prepare.prepare(listOf(ReportId(report))) } }
                    cancel(asBiochemist, report, "The address changed").andExpect { status { isOk() } }

                    // The biochemist may start it as well: the pathologist then co-signs the blood count.
                    biochemist.sign(report, listOf(pathologist.member.userId)).awaitingCoSignature shouldContainExactly
                        listOf(ReportId(report))
                    pathologist.sign(report).authorised.map { it.reportId } shouldContainExactly listOf(ReportId(report))
                }
            }
            labs.audited(lab.tenant, "reporting") shouldContainAll
                listOf("reporting.co-signing.started", "reporting.co-signing.cancelled", "reporting.report.authorised")
        }

        /** A signatory with their certificate registered and, inside [connected], their helper. */
        private inner class TestSignatory(
            val lab: ResultsLab,
            val member: TestStaffMember,
        ) {
            var helper: DeviceId? = null

            fun <T> act(block: () -> T): T =
                TenantContext.runAs(lab.tenant.tenantId) {
                    ActorContext.runAs(Actor.user(member.userId, deviceId = checkNotNull(helper) { "Connect the helper first" }), block)
                }

            /** Signs [report] on their token, naming [coSignatories]. */
            fun sign(
                report: UUID,
                coSignatories: List<UserId> = emptyList(),
            ): CompletedSignBatch = complete(act { prepare.prepare(listOf(ReportId(report)), coSignatories = coSignatories) })

            fun complete(batch: PreparedSignBatch): CompletedSignBatch =
                act { complete.complete(batch.id, certificate, batch.items.map { ReportSignature(it.reportId, sign(it.toBeSigned)) }) }
        }

        private fun signatory(
            lab: ResultsLab,
            subject: String,
        ): TestSignatory {
            val member = labs.registeredSignatoryMember(lab.tenant, subject = subject)
            TenantContext.runAs(lab.tenant.tenantId) {
                ActorContext.runAs(Actor.user(member.userId)) { registerCertificate.register(listOf(certificate)) }
            }
            return TestSignatory(lab, member)
        }

        /** Runs [block] with each of [signatories]' signing helpers connected. */
        private fun connected(
            lab: ResultsLab,
            vararg signatories: TestSignatory,
            block: () -> Unit,
        ) {
            val channels =
                signatories.map { signatory ->
                    val helper = devices.signingHelper(lab.tenant, labs.signIn.asStaff(lab.tenant, signatory.member))
                    signatory.helper = DeviceId(helper.deviceId)
                    helper.connect().also { it.hello() }
                }
            try {
                block()
            } finally {
                channels.forEach(TestChannel::close)
            }
        }

        private fun cancel(
            staff: RequestPostProcessor,
            report: UUID,
            reason: String,
        ) = mvc.post("$REPORTS/$report/co-signing/cancellation") {
            with(staff)
            with(csrfToken())
            header("Idempotency-Key", UUID.randomUUID())
            contentType = MediaType.APPLICATION_JSON
            content = json.writeValueAsString(mapOf("reason" to reason))
        }

        /** Both signatures validate as long-term signatures for a relying party trusting only the local root. */
        private fun checkTwiceSigned(pdf: ByteArray) {
            val validator =
                SignedDocumentValidator.fromDocument(InMemoryDocument(pdf)).apply {
                    setCertificateVerifier(
                        CommonCertificateVerifier().apply {
                            setTrustedCertSources(
                                CommonTrustedCertificateSource().apply {
                                    pki.trustAnchors.forEach { addCertificate(CertificateToken(it)) }
                                },
                            )
                            setCrlSource(pki.crlSource)
                        },
                    )
                }
            val report = validator.validateDocument().simpleReport
            report.signatureIdList.size shouldBe 2
            report.signatureIdList.forEach { id ->
                report.getSignatureFormat(id) shouldBe SignatureLevel.PAdES_BASELINE_LTA
                report.getIndication(id) shouldBe Indication.TOTAL_PASSED
            }
        }

        /** A lab whose site has given its details, with a visit's blood count and biochemistry test validated. */
        private fun mixedLab(): ResultsLab {
            val lab = results.lab()
            val glucose = labs.pricedTest(lab.tenant, "GLU", GLUCOSE_PAISE, department = "biochemistry")
            giveSiteDetails(lab, address = "12 Fixture Road\nGurugram 122001", version = 1)
            val tube = instruments.acceptedSample(lab.tenant, lab.cbc, glucose)
            val tests = results.await(lab.bench, tube.sampleId, count = 2)
            val cbc = tests.getValue("CBC")
            results.enter(lab.bench, cbc, "HB", version = 1, value = "13.4").andExpect { status { isOk() } }
            results.enter(lab.bench, cbc, "TLC", version = 2, value = "7.50").andExpect { status { isOk() } }
            results.validate(lab.bench, cbc, version = 3).andExpect { status { isOk() } }
            val glu = tests.getValue("GLU")
            results.enter(lab.bench, glu, "HB", version = 1, value = "13.4").andExpect { status { isOk() } }
            results.validate(lab.bench, glu, version = 2).andExpect { status { isOk() } }
            return lab
        }

        private fun awaitReady(lab: ResultsLab): UUID {
            val viewer = labs.staff(lab.tenant, StandardRole.SIGNATORY)
            var body = ""
            await().atMost(WAIT).until {
                body = mvc.get("$REPORTS?status=ready") { with(viewer) }.andReturn().response.contentAsString
                JsonPath.read<Int>(body, "$.items.length()") == 1
            }
            return UUID.fromString(JsonPath.read(body, "$.items[0].id"))
        }

        private fun giveSiteDetails(
            lab: ResultsLab,
            address: String,
            version: Int,
        ) {
            mvc
                .put("/api/v1/platform/sites/${lab.tenant.siteId.value}/details") {
                    with(labs.staff(lab.tenant, StandardRole.LAB_ADMIN))
                    with(csrfToken())
                    header("If-Match", "\"$version\"")
                    contentType = MediaType.APPLICATION_JSON
                    content = json.writeValueAsString(mapOf("address" to address, "registrationNumber" to "HR/GGN/0001"))
                }.andExpect { status { isOk() } }
        }

        /** One of [lab]'s site's Lab Connect PCs, online, as evidence a helper on its network is at the site. */
        private fun sitePcOnline(lab: ResultsLab): TestChannel =
            devices.agent(lab.tenant, labs.staff(lab.tenant, StandardRole.LAB_ADMIN)).connect().also { it.hello() }

        private fun sign(data: ByteArray): ByteArray =
            Signature.getInstance("SHA256withRSA").run {
                initSign(keys.private)
                update(data)
                sign()
            }

        private companion object {
            const val REPORTS = "/api/v1/reporting/reports"
            const val CO_SIGNATORIES = "/api/v1/reporting/co-signatories"
            const val GLUCOSE_PAISE = 8_000L
            const val HOUR = 3600L
            val WAIT: Duration = Duration.ofSeconds(10)
        }
    }
