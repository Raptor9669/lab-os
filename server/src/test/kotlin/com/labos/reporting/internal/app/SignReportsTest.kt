package com.labos.reporting.internal.app

import com.jayway.jsonpath.JsonPath
import com.labos.connect.protocol.Ack
import com.labos.connect.protocol.DeclineReason
import com.labos.connect.protocol.Outcome
import com.labos.connect.protocol.SignDeclined
import com.labos.connect.protocol.SignRequest
import com.labos.connect.protocol.SignResponse
import com.labos.connect.protocol.SigningCertificate
import com.labos.platform.Actor
import com.labos.platform.ActorContext
import com.labos.platform.DeviceId
import com.labos.platform.PresenceRule
import com.labos.platform.ResourceNotFound
import com.labos.platform.StandardRole
import com.labos.platform.TenantContext
import com.labos.platform.TenantReference
import com.labos.reporting.ReportId
import com.labos.reporting.internal.db.ReportVersionRepository
import com.labos.reporting.internal.domain.CertificateRefused
import com.labos.reporting.internal.domain.FlaggedReportInBatch
import com.labos.reporting.internal.domain.NoSigningCertificate
import com.labos.reporting.internal.domain.ReportNotReady
import com.labos.reporting.internal.domain.SignBatchClosed
import com.labos.reporting.internal.domain.SignatoryNotRegistered
import com.labos.reporting.internal.domain.SignatureInvalid
import com.labos.reporting.internal.domain.SigningBlocked
import com.labos.reporting.internal.signing.LocalSigningPki
import com.labos.reporting.internal.signing.SigningPki
import com.labos.test.IntegrationTest
import com.labos.test.ResultsLab
import com.labos.test.TestAgent
import com.labos.test.TestChannel
import com.labos.test.TestDevices
import com.labos.test.TestInstruments
import com.labos.test.TestLabs
import com.labos.test.TestResults
import com.labos.test.TestStaffMember
import com.labos.test.TestTenant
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
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldContainAll
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import org.awaitility.Awaitility.await
import org.hamcrest.Matchers.containsString
import org.hamcrest.Matchers.not
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.MockHttpServletRequestDsl
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import org.springframework.test.web.servlet.put
import org.springframework.test.web.servlet.request.RequestPostProcessor
import org.springframework.transaction.support.TransactionTemplate
import tools.jackson.databind.json.JsonMapper
import java.security.KeyPair
import java.security.MessageDigest
import java.security.Signature
import java.security.cert.X509Certificate
import java.time.Duration
import java.time.Instant
import java.util.HexFormat
import java.util.UUID

/**
 * Signing reports in batches with a signatory's certificate through their signing helper (ADR-048,
 * ADR-049): a helper paired and connected over the channel as the real one is, with the local PKI
 * standing in for India's and a key in memory for the DSC token. The test lab's site is in Haryana,
 * whose rule-pack has reports signed at the site. Invented patients and values, placeholder ranges:
 * not a medical report.
 */
@IntegrationTest
internal class SignReportsTest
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
        private val versions: ReportVersionRepository,
        private val transactions: TransactionTemplate,
        pki: SigningPki,
    ) {
        private val pki = pki as LocalSigningPki
        private val keys: KeyPair = LocalSigningPki.newRsaKeyPair()

        @Test
        @Verifies("REQ-REPT-007")
        fun `a signatory registers the certificate on their token only if it passes every check against their registered name`() {
            val lab = readyLab()
            val signatory = labs.registeredSignatoryMember(lab.tenant)

            val refused =
                shouldThrow<CertificateRefused> {
                    lab.tenant.actAs(signatory) { registerCertificate.register(listOf(certificate("SOMEONE ELSE"))) }
                }
            refused.reason shouldBe "name_mismatch"
            val registered = lab.tenant.actAs(signatory) { registerCertificate.register(listOf(certificate)) }
            lab.tenant.actAs(signatory) { registerCertificate.register(registered.chain) }.id shouldBe registered.id
            val unregistered = labs.tenants.addStaff(lab.tenant, StandardRole.SIGNATORY)
            shouldThrow<SignatoryNotRegistered> { lab.tenant.actAs(unregistered) { registerCertificate.register(listOf(certificate)) } }

            labs.audited(lab.tenant, "reporting") shouldContainAll
                listOf("reporting.signing-certificate.refused", "reporting.signing-certificate.registered")
        }

        @Test
        @Verifies("REQ-PLAT-032")
        fun `a certificate that ends within 30 days waits for its signatory and for the lab admin, and one that ends later for neither`() {
            val lab = readyLab()
            val admin = labs.staff(lab.tenant, StandardRole.LAB_ADMIN)
            val signatory = labs.registeredSignatoryMember(lab.tenant)
            val certificates = listOf("own-certificate-ending", "certificate-ending", "set-up-signing")
            waiting(admin) shouldContain "set-up-signing"

            lab.tenant.actAs(signatory) { registerCertificate.register(listOf(certificate)) }
            waiting(admin).intersect(certificates).shouldBeEmpty()
            waiting(labs.signIn.asStaff(lab.tenant, signatory)).intersect(certificates).shouldBeEmpty()

            val ending = pki.issueSignatory("FIXTURE SIGNATORY", keys.public, notAfter = Instant.now() + Duration.ofDays(29))
            lab.tenant.actAs(signatory) { registerCertificate.register(listOf(ending)) }
            waiting(admin).intersect(certificates) shouldBe setOf("certificate-ending")
            waiting(labs.signIn.asStaff(lab.tenant, signatory)).intersect(certificates) shouldBe setOf("own-certificate-ending")
        }

        /** The kinds of thing that wait for [staff]. */
        private fun waiting(staff: RequestPostProcessor): List<String> =
            JsonPath.read(
                mvc.get("/api/v1/platform/attention") { with(staff) }.andReturn().response.contentAsString,
                "$.items[*].kind",
            )

        /** The report says [staff] may sign it now: their certificate registered, and their helper at the site. */
        private fun checkReadyToSign(
            staff: RequestPostProcessor,
            report: UUID,
        ) {
            mvc.get("/api/v1/reporting/signing-certificate") { with(staff) }.andExpect {
                status { isOk() }
                jsonPath("$.subject") { value(containsString("FIXTURE SIGNATORY")) }
            }
            mvc.get("$REPORTS/$report") { with(staff) }.andExpect {
                jsonPath("$.signing.certificateRegistered") { value(true) }
                jsonPath("$.signing.helper.name") { value("Pathology room PC") }
                jsonPath("$.signing.helper.presenceRequired") { value(true) }
                jsonPath("$.signing.helper.presenceVia") { value("Front desk PC") }
            }
        }

        /** [staff]'s batch [batchId] completed, authorising [report] with nothing changed. */
        private fun checkCompleted(
            staff: RequestPostProcessor,
            batchId: UUID,
            report: UUID,
        ) {
            mvc.get("$SIGN_BATCHES/$batchId") { with(staff) }.andExpect {
                status { isOk() }
                jsonPath("$.status") { value("completed") }
                jsonPath("$.authorised[0].reportId") { value(report.toString()) }
                jsonPath("$.changed.length()") { value(0) }
            }
        }

        @Test
        @Verifies("REQ-REPT-007", "REQ-REPT-008", "REQ-REPT-009", "REQ-REPT-010", "REQ-REPT-011")
        fun `a batch authorised in the staff web and signed on the helper's token becomes a long-term signed version anyone can verify`() {
            val lab = readyLab()
            val signatory = labs.registeredSignatoryMember(lab.tenant)
            val report = awaitReady(lab)
            val staff = labs.signIn.asStaff(lab.tenant, signatory)
            sitePcOnline(lab).use {
                devices.signingHelper(lab.tenant, staff).connect().use { helper ->
                    helper.hello()
                    helper.send(SigningCertificate(TestAgent.pem(certificate)))
                    helper.next<Ack>().second.outcome shouldBe Outcome.DONE
                    checkReadyToSign(staff, report)

                    val batch = authorise(staff, listOf(report))
                    JsonPath.read<String>(batch, "$.status") shouldBe "open"
                    val batchId = UUID.fromString(JsonPath.read(batch, "$.id"))
                    val (message, request) = helper.next<SignRequest>()
                    helper.send(Ack.done(message.id))
                    request.batchId shouldBe batchId
                    request.signatory shouldBe "Dr Fixture Signatory"
                    request.checksum() shouldBe JsonPath.read(batch, "$.checksum")
                    request.items.map { it.reportId } shouldContainExactly listOf(report)

                    val response = signed(request)
                    helper.send(response)
                    helper.awaitAck() shouldBe Outcome.DONE
                    // A repeat, as after a reconnect, signs nothing twice.
                    helper.send(response)
                    helper.awaitAck() shouldBe Outcome.DONE
                    checkCompleted(staff, batchId, report)
                }
            }

            val details = mvc.get("$REPORTS/$report") { with(staff) }.andReturn().response.contentAsString
            JsonPath.read<String>(details, "$.status") shouldBe "authorised"
            JsonPath.read<String>(details, "$.authorisedAt") shouldNotBe null
            JsonPath.read<List<Any>>(details, "$.versions").size shouldBe 1
            JsonPath.read<String>(details, "$.versions[0].signedBy") shouldBe "Dr Fixture Signatory"
            JsonPath.read<String>(details, "$.versions[0].status") shouldBe "authorised"
            val versionId = JsonPath.read<String>(details, "$.versions[0].id")
            val verificationUrl = JsonPath.read<String>(details, "$.versions[0].verificationUrl")
            val evidence =
                TenantContext.runAs(lab.tenant.tenantId) {
                    checkNotNull(transactions.execute { versions.ofReport(ReportId(report)) }).single().evidence
                }
            checkNotNull(evidence)
            evidence.presenceRule shouldBe PresenceRule.ON_SITE
            evidence.presence shouldNotBe null

            val sha256 = JsonPath.read<String>(details, "$.versions[0].sha256")
            checkSignedPdf(staff, report, versionId, sha256, verificationUrl)
            mvc.get("$REPORTS/$report/versions/$versionId/pdf") { with(labs.staff(lab.tenant, StandardRole.FRONT_DESK)) }.andExpect {
                status { isForbidden() }
            }
            mvc.get("$REPORTS/$report/versions/${UUID.randomUUID()}/pdf") { with(staff) }.andExpect { status { isNotFound() } }
            checkVerificationPage(verificationUrl, versionId, sha256)

            shouldThrow<ReportNotReady> { lab.tenant.actAs(signatory) { prepare.prepare(listOf(ReportId(report))) } }
            labs.audited(lab.tenant, "reporting") shouldContainAll
                listOf("reporting.sign-batch.prepared", "reporting.report.authorised", "reporting.sign-batch.completed")
        }

        @Test
        @Verifies("REQ-REPT-008")
        fun `nothing is signed for a wrong signature, a lapsed batch, a changed report, or flagged results in a batch`() {
            val lab = readyLab()
            val signatory = labs.registeredSignatoryMember(lab.tenant)
            val report = ReportId(awaitReady(lab))
            shouldThrow<NoSigningCertificate> { lab.tenant.actAs(signatory) { prepare.prepare(listOf(report)) } }
            lab.tenant.actAs(signatory) { registerCertificate.register(listOf(certificate)) }
            sitePcOnline(lab).use {
                val helper = devices.signingHelper(lab.tenant, labs.signIn.asStaff(lab.tenant, signatory))
                helper.connect().use { channel ->
                    channel.hello()
                    val viaHelper = signatory to DeviceId(helper.deviceId)

                    val first = lab.tenant.actAs(viaHelper) { prepare.prepare(listOf(report)) }
                    shouldThrow<SignatureInvalid> {
                        lab.tenant.actAs(viaHelper) {
                            complete.complete(first.id, certificate, listOf(ReportSignature(report, sign(byteArrayOf(1)))))
                        }
                    }
                    // Only the helper the batch went to may sign it.
                    shouldThrow<ResourceNotFound> {
                        lab.tenant.actAs(signatory) {
                            complete.complete(first.id, certificate, first.items.map { ReportSignature(it.reportId, sign(it.toBeSigned)) })
                        }
                    }
                    lab.tenant.actAs(viaHelper) { complete.lapse(first.id) }
                    shouldThrow<SignBatchClosed> {
                        lab.tenant.actAs(viaHelper) {
                            complete.complete(first.id, certificate, first.items.map { ReportSignature(it.reportId, sign(it.toBeSigned)) })
                        }
                    }

                    val second = lab.tenant.actAs(viaHelper) { prepare.prepare(listOf(report)) }
                    giveSiteDetails(lab, address = "14 Fixture Road\nGurugram 122001", version = 2)
                    val done =
                        lab.tenant.actAs(viaHelper) {
                            complete.complete(
                                second.id,
                                certificate,
                                second.items.map { ReportSignature(it.reportId, sign(it.toBeSigned)) },
                            )
                        }
                    done.authorised.shouldBeEmpty()
                    done.changed shouldContainExactly listOf(report)

                    validatedVisit(lab)
                    val both = awaitAllReady(lab, count = 2).map(::ReportId)
                    shouldThrow<FlaggedReportInBatch> { lab.tenant.actAs(signatory) { prepare.prepare(both) } }
                }
            }

            val biochemist = labs.registeredSignatoryMember(lab.tenant, subject = "biochemistry")
            lab.tenant.actAs(biochemist) { registerCertificate.register(listOf(certificate)) }
            shouldThrow<SigningBlocked> { lab.tenant.actAs(biochemist) { prepare.prepare(listOf(report)) } }
            labs.audited(lab.tenant, "reporting") shouldContainAll listOf("reporting.sign-batch.lapsed")
        }

        @Test
        @Verifies("REQ-REPT-010", "REQ-REPT-011")
        fun `a signatory signs only through a connected helper, at the site where its rules say so, and a declined batch closes`() {
            val lab = readyLab()
            val signatory = labs.registeredSignatoryMember(lab.tenant)
            val report = awaitReady(lab)
            val staff = labs.signIn.asStaff(lab.tenant, signatory)
            lab.tenant.actAs(signatory) { registerCertificate.register(listOf(certificate)) }
            authoriseRefused(staff, report, "REPORTING_SIGNING_HELPER_NOT_CONNECTED")

            devices.signingHelper(lab.tenant, staff).connect().use { helper ->
                helper.hello()
                // The site's rule-pack has its reports signed at the site, and no PC of the site is online.
                JsonPath.read<Boolean>(
                    mvc.get("$REPORTS/$report") { with(staff) }.andReturn().response.contentAsString,
                    "$.signing.helper.presenceShown",
                ) shouldBe false
                authoriseRefused(staff, report, "REPORTING_PRESENCE_NOT_SHOWN")

                sitePcOnline(lab).use {
                    val declined = UUID.fromString(JsonPath.read(authorise(staff, listOf(report)), "$.id"))
                    val (message, request) = helper.next<SignRequest>()
                    helper.send(Ack.done(message.id))
                    helper.send(SignDeclined(request.batchId, DeclineReason.PIN_REFUSED, "The token is locked"))
                    helper.awaitAck() shouldBe Outcome.DONE
                    mvc.get("$SIGN_BATCHES/$declined") { with(staff) }.andExpect {
                        jsonPath("$.status") { value("declined") }
                        jsonPath("$.reason") { value("pin_refused") }
                    }

                    val failed = UUID.fromString(JsonPath.read(authorise(staff, listOf(report)), "$.id"))
                    val (next, again) = helper.next<SignRequest>()
                    helper.send(Ack.done(next.id))
                    val forged = listOf(SignResponse.Signed.of(report, byteArrayOf(1)))
                    helper.send(SignResponse(again.batchId, TestAgent.pem(certificate), forged))
                    helper.awaitAck() shouldBe Outcome.FAILED
                    mvc.get("$SIGN_BATCHES/$failed") { with(staff) }.andExpect {
                        jsonPath("$.status") { value("failed") }
                        jsonPath("$.reason") { value("REPORTING_SIGNATURE_INVALID") }
                    }
                    // Another signatory's batches are none of theirs to follow.
                    val other = labs.signIn.asStaff(lab.tenant, labs.registeredSignatoryMember(lab.tenant))
                    mvc.get("$SIGN_BATCHES/$failed") { with(other) }.andExpect { status { isNotFound() } }
                }
            }
            labs.audited(lab.tenant, "reporting") shouldContainAll listOf("reporting.sign-batch.declined", "reporting.sign-batch.failed")
        }

        private val certificate: X509Certificate by lazy { certificate() }

        /** The signed version's PDF, as staff open it: unchanged, validly signed, with the signatory's block. */
        private fun checkSignedPdf(
            staff: RequestPostProcessor,
            report: UUID,
            versionId: String,
            sha256: String,
            verificationUrl: String,
        ) {
            val pdf =
                mvc
                    .get("$REPORTS/$report/versions/$versionId/pdf") { with(staff) }
                    .andExpect {
                        status { isOk() }
                        content { contentType(MediaType.APPLICATION_PDF) }
                        header { string("Cache-Control", "no-store, private") }
                    }.andReturn()
                    .response.contentAsByteArray
            HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(pdf)) shouldBe sha256
            validate(pdf)
            val block = listOf("Authorised by", "Dr Fixture Signatory", "MD (Pathology)", "Fixture Medical Council, Reg. No. FMC/0001")
            RenderedPdf.of(pdf).text.let {
                it shouldContain block.joinToString("\n")
                it shouldContain "Digitally signed."
                it shouldContain "To verify this report, scan the code or open $verificationUrl"
                it shouldNotContain "Preview"
            }
        }

        /** The public page the QR code opens: the summary only, for the lab its reference names. */
        private fun checkVerificationPage(
            verificationUrl: String,
            versionId: String,
            sha256: String,
        ) {
            val page = "/r/" + verificationUrl.substringAfterLast("/r/")
            mvc.get(page).andExpect {
                status { isOk() }
                header { string("Content-Security-Policy", containsString("connect-src 'none'")) }
                header { doesNotExist("Set-Cookie") }
                listOf("Valid", "T. P.", "Test CBC", "Dr Fixture Signatory", sha256).forEach { content { string(containsString(it)) } }
                content { string(not(containsString("Test Patient"))) }
            }
            mvc.get("$page?lang=hi").andExpect { content { string(containsString("मान्य")) } }
            mvc.get("/r/verify.js").andExpect {
                status { isOk() }
                content { contentType("text/javascript") }
            }
            // Another lab's reference to the same version finds nothing: the page reads as the lab its reference names.
            val elsewhere = TenantReference.of(labs.tenants.create().tenantId, UUID.fromString(versionId))
            mvc.get("/r/$elsewhere").andExpect { status { isNotFound() } }
            mvc.get("/r/${"A".repeat(TenantReference.LENGTH)}").andExpect { status { isNotFound() } }
            // One mistyped or cut short is told so on the same page.
            listOf("A", "A".repeat(TenantReference.LENGTH + 1), "not a reference").forEach { mistyped ->
                mvc.get("/r/{reference}", mistyped).andExpect {
                    status { isNotFound() }
                    content { string(containsString("No report matches this code")) }
                }
            }
        }

        /** A Class 3 certificate the local PKI issues in [name] for the test's key. */
        private fun certificate(name: String = "FIXTURE SIGNATORY"): X509Certificate =
            pki.issueSignatory(name, keys.public, notBefore = Instant.now().minusSeconds(HOUR))

        private fun sign(data: ByteArray): ByteArray =
            Signature.getInstance("SHA256withRSA").run {
                initSign(keys.private)
                update(data)
                sign()
            }

        /** Validates [pdf] as a relying party trusting only the local root would. */
        private fun validate(pdf: ByteArray) {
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
            val id = report.firstSignatureId
            report.getSignatureFormat(id) shouldBe SignatureLevel.PAdES_BASELINE_LTA
            report.getIndication(id) shouldBe Indication.TOTAL_PASSED
            report.getSignedBy(id) shouldBe "FIXTURE SIGNATORY"
        }

        /** A lab whose site has given its details, with a CBC validated for a visit. */
        private fun readyLab(): ResultsLab {
            val lab = results.lab()
            giveSiteDetails(lab, address = "12 Fixture Road\nGurugram 122001", version = 1)
            validatedVisit(lab)
            return lab
        }

        /** A visit at [lab] with a CBC validated, its haemoglobin low and so flagged. */
        private fun validatedVisit(lab: ResultsLab) {
            val tube = instruments.acceptedSample(lab.tenant, lab.cbc)
            val test = results.await(lab.bench, tube.sampleId, count = 1).getValue("CBC")
            results.enter(lab.bench, test, "HB", version = 1, value = "9.8").andExpect { status { isOk() } }
            results.enter(lab.bench, test, "TLC", version = 2, value = "7.50").andExpect { status { isOk() } }
            results.validate(lab.bench, test, version = 3).andExpect { status { isOk() } }
        }

        /** The first of [lab]'s ready reports, once there are [count]. */
        private fun awaitReady(
            lab: ResultsLab,
            count: Int = 1,
        ): UUID = awaitAllReady(lab, count).first()

        private fun awaitAllReady(
            lab: ResultsLab,
            count: Int,
        ): List<UUID> {
            val viewer = labs.staff(lab.tenant, StandardRole.SIGNATORY)
            var body = ""
            await().atMost(WAIT).until {
                body = mvc.get("$REPORTS?status=ready") { with(viewer) }.andReturn().response.contentAsString
                JsonPath.read<Int>(body, "$.items.length()") == count
            }
            return JsonPath.read<List<String>>(body, "$.items[*].id").map(UUID::fromString)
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

        /** Authorises [reports] in the staff web as [staff]: the batch, open. */
        private fun authorise(
            staff: RequestPostProcessor,
            reports: List<UUID>,
        ): String =
            mvc
                .post(SIGN_BATCHES) { batchOf(staff, reports) }
                .andExpect { status { isCreated() } }
                .andReturn()
                .response.contentAsString

        private fun authoriseRefused(
            staff: RequestPostProcessor,
            report: UUID,
            code: String,
        ) {
            mvc.post(SIGN_BATCHES) { batchOf(staff, listOf(report)) }.andExpect { jsonPath("$.code") { value(code) } }
        }

        private fun MockHttpServletRequestDsl.batchOf(
            staff: RequestPostProcessor,
            reports: List<UUID>,
        ) {
            with(staff)
            with(csrfToken())
            header("Idempotency-Key", UUID.randomUUID())
            contentType = MediaType.APPLICATION_JSON
            content = json.writeValueAsString(mapOf("reports" to reports))
        }

        /** The helper's answer to [request]: each report's data signed with the token's key. */
        private fun signed(request: SignRequest): SignResponse =
            SignResponse(
                request.batchId,
                TestAgent.pem(certificate),
                request.items.map { SignResponse.Signed.of(it.reportId, sign(it.bytes())) },
            )

        /** The cloud's answer to what the helper sent last: signing takes seconds. */
        private fun TestChannel.awaitAck(): Outcome {
            val message = nextMessage(SIGNING)
            val ack = message.payload
            check(ack is Ack) { "Expected an ack, got ${message.type}" }
            return ack.outcome
        }

        private fun <T> TestTenant.actAs(
            member: TestStaffMember,
            block: () -> T,
        ): T = TenantContext.runAs(tenantId) { ActorContext.runAs(Actor.user(member.userId), block) }

        /** As [via]'s signatory, through their signing helper. */
        private fun <T> TestTenant.actAs(
            via: Pair<TestStaffMember, DeviceId>,
            block: () -> T,
        ): T = TenantContext.runAs(tenantId) { ActorContext.runAs(Actor.user(via.first.userId, deviceId = via.second), block) }

        private companion object {
            const val REPORTS = "/api/v1/reporting/reports"
            const val SIGN_BATCHES = "/api/v1/reporting/sign-batches"
            val SIGNING: Duration = Duration.ofSeconds(60)
            const val HOUR = 3600L
            val WAIT: Duration = Duration.ofSeconds(10)
        }
    }
