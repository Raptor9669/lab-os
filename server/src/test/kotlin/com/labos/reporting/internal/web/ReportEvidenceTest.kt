package com.labos.reporting.internal.web

import com.jayway.jsonpath.JsonPath
import com.labos.platform.Actor
import com.labos.platform.ActorContext
import com.labos.platform.StandardRole
import com.labos.platform.TenantContext
import com.labos.platform.TenantId
import com.labos.platform.internal.audit.AuditAnchoring
import com.labos.platform.internal.audit.AuditSealer
import com.labos.reporting.internal.domain.sha256
import com.labos.test.IntegrationTest
import com.labos.test.TestLabs
import com.labos.test.TestReports
import com.labos.testkit.Verifies
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.ints.shouldBeGreaterThan
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldNotContain
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.ResultActionsDsl
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.request.RequestPostProcessor
import java.util.HexFormat
import java.util.UUID

/** The data for a §63 certificate (ADR-118), of an invented patient's report. */
@IntegrationTest
@Verifies("REQ-REPT-036")
internal class ReportEvidenceTest
    @Autowired
    constructor(
        private val mvc: MockMvc,
        private val reports: TestReports,
        private val labs: TestLabs,
        private val sealer: AuditSealer,
        private val anchoring: AuditAnchoring,
    ) {
        @Test
        fun `the lab admin draws a sensitive report's evidence, which matches the signed file and shows no result or patient`() {
            val lab = reports.lab(sensitive = true)
            val patient = labs.patient(labs.staff(lab.tenant, StandardRole.FRONT_DESK))
            val report = reports.ready(lab, patient)
            reports.sign(lab, report.id)
            val signatory = labs.staff(lab.tenant, StandardRole.SIGNATORY)
            val version = version(signatory, report.id)
            val pdf =
                mvc
                    .get("$REPORTS/${report.id}/versions/$version/pdf") { with(signatory) }
                    .andReturn()
                    .response.contentAsByteArray
            sealAndAnchor(lab.tenant.tenantId)
            val admin = labs.staff(lab.tenant, StandardRole.LAB_ADMIN)

            val drawn = evidence(admin, report.id, version).andExpect { status { isOk() } }.body()
            JsonPath.read<String>(drawn, "$.hashNow") shouldBe HexFormat.of().formatHex(sha256(pdf))
            JsonPath.read<Boolean>(drawn, "$.unchanged") shouldBe true
            JsonPath.read<List<String>>(drawn, "$.events[*].action") shouldContain "reporting.report.authorised"
            JsonPath.read<List<Boolean>>(drawn, "$.events[*].intact").toSet() shouldBe setOf(true)
            val seqs = JsonPath.read<List<Int>>(drawn, "$.events[*].seq")
            JsonPath.read<Int>(drawn, "$.anchor.seq") + 1 shouldBeGreaterThan seqs.max()
            drawn shouldNotContain patient.toString()
            drawn shouldNotContain "patientName"

            // Drawing it is itself an event, which the chain takes in later.
            labs.audited(lab.tenant, "reporting.report") shouldContain "reporting.report.evidence-drawn"
            evidence(admin, report.id, version).andExpect {
                jsonPath("$.events[-1].action") { value("reporting.report.evidence-drawn") }
                jsonPath("$.anchor") { doesNotExist() }
            }
        }

        @Test
        fun `only the lab admin draws it, and only of their own lab's reports`() {
            val lab = reports.lab()
            val report = reports.ready(lab, labs.patient(labs.staff(lab.tenant, StandardRole.FRONT_DESK)))
            reports.sign(lab, report.id)
            val signatory = labs.staff(lab.tenant, StandardRole.SIGNATORY)
            val version = version(signatory, report.id)

            evidence(signatory, report.id, version).andExpect { status { isForbidden() } }
            val elsewhere = labs.staff(reports.lab().tenant, StandardRole.LAB_ADMIN)
            evidence(elsewhere, report.id, version).andExpect { status { isNotFound() } }
            evidence(labs.staff(lab.tenant, StandardRole.LAB_ADMIN), report.id, UUID.randomUUID()).andExpect { status { isNotFound() } }
        }

        private fun sealAndAnchor(tenant: TenantId) =
            TenantContext.runAs(tenant) {
                ActorContext.runAs(Actor.SYSTEM) {
                    do {
                        val sealed = sealer.sealNextBatch()
                    } while (sealed > 0)
                    anchoring.anchorChainHead()
                }
            }

        private fun version(
            staff: RequestPostProcessor,
            report: UUID,
        ): UUID = UUID.fromString(JsonPath.read(mvc.get("$REPORTS/$report") { with(staff) }.body(), "$.versions[0].id"))

        private fun evidence(
            staff: RequestPostProcessor,
            report: UUID,
            version: UUID,
        ): ResultActionsDsl = mvc.get("$REPORTS/$report/versions/$version/evidence") { with(staff) }

        private fun ResultActionsDsl.body(): String = andReturn().response.contentAsString

        private companion object {
            const val REPORTS = "/api/v1/reporting/reports"
        }
    }
