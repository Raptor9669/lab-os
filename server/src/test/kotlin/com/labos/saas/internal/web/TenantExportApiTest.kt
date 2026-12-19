package com.labos.saas.internal.web

import com.jayway.jsonpath.JsonPath
import com.labos.platform.StandardRole
import com.labos.platform.internal.audit.AuditJobRunner
import com.labos.saas.events.TenantExportReady
import com.labos.saas.internal.app.ExpireTenantExport
import com.labos.saas.internal.app.PrepareTenantExport
import com.labos.test.IntegrationTest
import com.labos.test.TestLabs
import com.labos.test.TestReports
import com.labos.test.TestTenant
import com.labos.test.TestTenants
import com.labos.test.csrfToken
import com.labos.testkit.Verifies
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldContainAll
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.ints.shouldBeGreaterThan
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import io.kotest.matchers.string.shouldStartWith
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.test.context.event.ApplicationEvents
import org.springframework.test.context.event.RecordApplicationEvents
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.ResultActionsDsl
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import org.springframework.test.web.servlet.request.RequestPostProcessor
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import java.io.ByteArrayInputStream
import java.security.MessageDigest
import java.util.HexFormat
import java.util.UUID
import java.util.zip.ZipInputStream

/** The tenant export: the lab admin asks, a task prepares the zip, it is downloaded for 7 days, then deleted (ADR-091). */
@IntegrationTest
@RecordApplicationEvents
internal class TenantExportApiTest
    @Autowired
    constructor(
        private val mvc: MockMvc,
        private val tenants: TestTenants,
        private val labs: TestLabs,
        private val reports: TestReports,
        private val prepare: PrepareTenantExport,
        private val expire: ExpireTenantExport,
        private val audit: AuditJobRunner,
        private val json: JsonMapper,
    ) {
        @Autowired
        private lateinit var events: ApplicationEvents

        @Test
        @Verifies("REQ-SAAS-010", "REQ-INTG-006")
        fun `the lab admin exports the lab's whole record, and only the lab's`() {
            val lab = reports.lab()
            val desk = labs.staff(lab.tenant, StandardRole.FRONT_DESK)
            val patient = labs.patient(desk)
            val report = reports.ready(lab, patient)
            val version = reports.sign(lab, report.id)
            val elsewhere = labs.patient(labs.staff(tenants.create(), StandardRole.FRONT_DESK))
            audit.sealAllTenants()
            audit.anchorAllTenants()

            val admin = labs.staff(lab.tenant, StandardRole.LAB_ADMIN)
            mvc.get(EXPORTS) { with(desk) }.andExpect { status { isForbidden() } }
            request(desk).andExpect { status { isForbidden() } }
            val export = id(request(admin).andExpect { status { isCreated() } })
            request(admin).andExpect {
                status { isOk() }
                jsonPath("$.id") { value(export.toString()) }
                jsonPath("$.state") { value("preparing") }
            }
            download(admin, export).andExpect {
                status { isConflict() }
                jsonPath("$.code") { value("SAAS_EXPORT_NOT_READY") }
            }

            prepare.prepare(lab.tenant.tenantId, export)
            val listed = mvc.get(EXPORTS) { with(admin) }.andReturn().response.contentAsString
            JsonPath.read<String>(listed, "$.items[0].state") shouldBe "ready"
            val zip = download(admin, export).andExpect { status { isOk() } }.andReturn().response
            zip.getHeader("Content-Disposition").orEmpty() shouldStartWith "attachment"
            zip.getHeader("Cache-Control").orEmpty() shouldContain "no-store"
            sha256(zip.contentAsByteArray) shouldBe JsonPath.read<String>(listed, "$.items[0].sha256")
            val files = unzip(zip.contentAsByteArray)

            files.checkManifest(lab.tenant)
            files.checkTables(patient, elsewhere)
            files.checkFhir(patient, report.id, version)
            files.checkAuditChain()
            events.stream(TenantExportReady::class.java).filter { it.exportId == export }.count() shouldBe 1L
            labs.audited(lab.tenant, "saas.tenant-export") shouldContainExactly
                listOf("saas.tenant-export.requested", "saas.tenant-export.ready", "saas.tenant-export.downloaded")
        }

        @Test
        @Verifies("REQ-SAAS-011")
        fun `an export is deleted at the end of its days, and can't be downloaded after`() {
            val lab = tenants.create()
            val admin = labs.staff(lab, StandardRole.LAB_ADMIN)
            val export = id(request(admin))
            prepare.prepare(lab.tenantId, export)
            download(admin, export).andExpect { status { isOk() } }

            expire.expire(lab.tenantId, export)
            expire.expire(lab.tenantId, export)
            mvc.get(EXPORTS) { with(admin) }.andExpect { jsonPath("$.items[0].state") { value("expired") } }
            download(admin, export).andExpect {
                status { isConflict() }
                jsonPath("$.code") { value("SAAS_EXPORT_NOT_READY") }
            }
            val again = id(request(admin).andExpect { status { isCreated() } })
            (again == export) shouldBe false
            labs.audited(lab, "saas.tenant-export") shouldContainExactly
                listOf(
                    "saas.tenant-export.requested",
                    "saas.tenant-export.ready",
                    "saas.tenant-export.downloaded",
                    "saas.tenant-export.expired",
                    "saas.tenant-export.requested",
                )
        }

        /** Every file is in the manifest with its own SHA-256, and the lab is named. */
        private fun Map<String, ByteArray>.checkManifest(lab: TestTenant) {
            val manifest = json.readTree(getValue("manifest.json"))
            manifest["organization"]["id"].asString() shouldBe lab.tenantId.value.toString()
            val listed = manifest["files"].associate { it["path"].asString() to it["sha256"].asString() }
            listed.keys shouldContainExactlyInAnyOrder (keys - "manifest.json")
            listed.forEach { (path, hash) -> sha256(getValue(path)) shouldBe hash }
            String(getValue("README.txt")) shouldContain "SHA-256(prevHash bytes followed by the canonical JSON"
        }

        /** Every module's tables, the lab's rows only, without the secrets each module excludes. */
        private fun Map<String, ByteArray>.checkTables(
            patient: UUID,
            elsewhere: UUID,
        ) {
            val schemas = keys.filter { it.startsWith("csv/") }.map { it.split('/')[1] }.toSet()
            schemas shouldContainAll listOf("identity", "orders", "specimen", "results", "reporting", "platform", "saas", "consent")
            val patients = String(getValue("csv/identity/patient.csv"))
            patients shouldContain patient.toString()
            patients shouldNotContain elsewhere.toString()
            keys shouldNotContain "csv/identity/patient_name_token.csv"
            keys shouldNotContain "csv/platform/tenant_keyset.csv"
            keys shouldNotContain "csv/platform/idempotency_key.csv"
            header("csv/reporting/delivery.csv") shouldNotContain "token_hash"
            header("csv/consent/privacy_link.csv") shouldNotContain "token_hash"
            header("csv/reporting/sign_batch_item.csv") shouldNotContain "document"
        }

        /** The patient, their tests, values and signed report, as FHIR R4 that refer to each other. */
        private fun Map<String, ByteArray>.checkFhir(
            patient: UUID,
            report: UUID,
            version: UUID,
        ) {
            val patients = ndjson("fhir/Patient.ndjson")
            patients.map { it["id"].asString() } shouldContainExactly listOf(patient.toString())
            patients.single()["birthDate"].asString().length shouldBe YEAR_ONLY
            ndjson("fhir/Organization.ndjson").single()["resourceType"].asString() shouldBe "Organization"
            ndjson("fhir/ServiceRequest.ndjson").single()["subject"]["reference"].asString() shouldBe "Patient/$patient"
            ndjson("fhir/Specimen.ndjson").map { it["subject"]["reference"].asString() } shouldContain "Patient/$patient"
            val haemoglobin = ndjson("fhir/Observation.ndjson").single { it["code"]["coding"][0]["code"].asString() == "HB" }
            haemoglobin["status"].asString() shouldBe "final"
            haemoglobin["valueQuantity"]["value"].decimalValue().toPlainString() shouldBe "13.1"
            val diagnostic = ndjson("fhir/DiagnosticReport.ndjson").single()
            diagnostic["id"].asString() shouldBe report.toString()
            diagnostic["status"].asString() shouldBe "final"
            val document = ndjson("fhir/DocumentReference.ndjson").single()
            document["id"].asString() shouldBe version.toString()
            val pdf = document["content"][0]["attachment"]["url"].asString()
            pdf shouldStartWith "files/reports/"
            String(getValue(pdf).copyOfRange(0, PDF_MAGIC.length)) shouldBe PDF_MAGIC
            ndjson("fhir/Patient.ndjson").forEach { it.toString() shouldNotContain "null" }
        }

        /** The audit chain checks from the export alone: each hash is SHA-256 of the previous hash and the canonical JSON. */
        private fun Map<String, ByteArray>.checkAuditChain() {
            val chain = ndjson("audit/chain.ndjson")
            chain.size shouldBeGreaterThan 0
            var previous: String? = null
            chain.forEach { event ->
                val prevHash = event["prevHash"]?.takeUnless { it.isNull }?.asString()
                prevHash shouldBe previous
                val digest = MessageDigest.getInstance("SHA-256")
                prevHash?.let { digest.update(HexFormat.of().parseHex(it)) }
                digest.update(event["canonicalJson"].asString().toByteArray(Charsets.UTF_8))
                HexFormat.of().formatHex(digest.digest()) shouldBe event["hash"].asString()
                previous = event["hash"].asString()
            }
            String(getValue("audit/anchors.csv")).lines().first() shouldBe "seq,hash,anchored_at,location"
        }

        private fun Map<String, ByteArray>.header(path: String): List<String> = String(getValue(path)).lineSequence().first().split(',')

        private fun Map<String, ByteArray>.ndjson(path: String): List<JsonNode> =
            String(getValue(path)).lines().filter { it.isNotEmpty() }.map(json::readTree)

        private fun request(user: RequestPostProcessor): ResultActionsDsl =
            mvc.post(EXPORTS) {
                with(user)
                with(csrfToken())
                header("Idempotency-Key", UUID.randomUUID().toString())
            }

        private fun download(
            user: RequestPostProcessor,
            export: UUID,
        ): ResultActionsDsl = mvc.get("$EXPORTS/$export/file") { with(user) }

        private fun id(result: ResultActionsDsl): UUID = UUID.fromString(JsonPath.read(result.andReturn().response.contentAsString, "$.id"))

        private fun unzip(bytes: ByteArray): Map<String, ByteArray> =
            ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
                generateSequence { zip.nextEntry }.associate { it.name to zip.readAllBytes() }
            }

        private fun sha256(bytes: ByteArray): String = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes))

        private companion object {
            const val EXPORTS = "/api/v1/saas/exports"
            const val PDF_MAGIC = "%PDF-"
            const val YEAR_ONLY = 4
        }
    }
