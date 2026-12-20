package com.labos.reporting.internal.app

import com.labos.platform.CouncilRegistration
import com.labos.platform.Degree
import com.labos.platform.Qualification
import com.labos.platform.StaffProfile
import com.labos.platform.Subject
import com.labos.platform.TenantContext
import com.labos.platform.TenantId
import com.labos.platform.UserId
import com.labos.reporting.internal.domain.ReportContentFixture
import com.labos.reporting.internal.domain.SignatoryEngine
import com.labos.reporting.internal.domain.SigningCertificate
import com.labos.reporting.internal.signing.LocalSigningPki
import com.labos.reporting.internal.signing.PadesSigner
import com.labos.reporting.internal.signing.SigningPki
import com.labos.test.IntegrationTest
import com.labos.testkit.Verifies
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.comparables.shouldBeLessThan
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import java.security.KeyPair
import java.security.Signature
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.util.UUID
import kotlin.time.measureTimedValue
import kotlin.time.toJavaDuration

/**
 * Signing at its targets (REQ-REPT-020, plan §6.6): the server's part of a batch, rendering each
 * report through our renderer, preparing what the token signs and embedding its signature as
 * PAdES-B-LTA with a timestamp, for one report and for a batch of 100. A key in memory stands in for
 * the token, signing one report after another as a token does, and the local PKI for the licensed
 * CA's time-stamping and revocation services. Invented patient and values: not a medical report.
 */
@IntegrationTest
internal class SignBatchSpeedTest
    @Autowired
    constructor(
        private val documents: SignedDocuments,
        private val signer: PadesSigner,
        signingPki: SigningPki,
    ) {
        private val keys: KeyPair = LocalSigningPki.newRsaKeyPair()
        private val certificate =
            SigningCertificate(
                id = UUID.randomUUID(),
                userId = UserId(UUID.randomUUID()),
                chain =
                    listOf(
                        (signingPki as LocalSigningPki).issueSignatory("FIXTURE SIGNATORY", keys.public, Instant.now().minusSeconds(60)),
                    ),
                registeredAt = Instant.now(),
            )
        private val profile =
            StaffProfile(
                userId = certificate.userId,
                registeredName = "Dr Fixture Signatory",
                qualifications = setOf(Qualification(Degree.MD, Subject.PATHOLOGY)),
                councilRegistration = CouncilRegistration("Fixture Medical Council", "FMC/0001", LocalDate.now().plusYears(1)),
            )

        @Test
        @Verifies("REQ-REPT-020")
        fun `one report is signed in under 5 seconds, and a batch of 100 in under 2 minutes`() {
            TenantContext.runAs(TenantId(UUID.randomUUID())) {
                signed(reports = 1) // The renderer and the signing libraries warm up, as they are in a running server.

                signed(reports = 1) shouldBeLessThan Duration.ofSeconds(5)
                signed(reports = BATCH) shouldBeLessThan Duration.ofMinutes(2)
            }
        }

        /** How long the server takes to prepare [reports] reports and embed their signatures, besides the token's time. */
        private fun signed(reports: Int): Duration {
            val content = ReportContentFixture.content()
            val signingTime = Instant.now().truncatedTo(ChronoUnit.SECONDS)
            val plan = checkNotNull(SignatoryEngine.plan(content, profile, emptyList(), LocalDate.now()))
            val chosen = List(reports) { ChosenReport.Afresh(content, 1, plan) }
            val (items, preparing) = measureTimedValue { documents.prepare(chosen, certificate, signingTime, emptyMap()) }
            val signatures = items.map { sign(it.toBeSigned) }
            val (pdfs, embedding) =
                measureTimedValue {
                    Parallel.map(items.zip(signatures), CompleteSignBatch.PARALLEL_EMBEDDING) { (item, signature) ->
                        signer.embed(checkNotNull(item.document), certificate.chain, signingTime, signature)
                    }
                }
            pdfs shouldHaveSize reports
            return (preparing + embedding).toJavaDuration().also {
                println("Signed $reports in $it: preparing $preparing, embedding $embedding")
            }
        }

        private fun sign(data: ByteArray): ByteArray =
            Signature.getInstance("SHA256withRSA").run {
                initSign(keys.private)
                update(data)
                sign()
            }

        private companion object {
            const val BATCH = 100
        }
    }
