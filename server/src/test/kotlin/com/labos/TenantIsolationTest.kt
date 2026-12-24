package com.labos

import com.jayway.jsonpath.JsonPath
import com.labos.astm.ControlText
import com.labos.astm.ResultLine
import com.labos.connect.AnalyzerMessageReceiver
import com.labos.connect.protocol.AnalyzerMessage
import com.labos.platform.Actor
import com.labos.platform.ActorContext
import com.labos.platform.DeviceId
import com.labos.platform.StandardRole
import com.labos.platform.TenantContext
import com.labos.test.IntegrationTest
import com.labos.test.QcReading
import com.labos.test.RecordRequest
import com.labos.test.ResultsLab
import com.labos.test.TestCatalog
import com.labos.test.TestDatabase
import com.labos.test.TestDevices
import com.labos.test.TestInstruments
import com.labos.test.TestIsolation
import com.labos.test.TestLabs
import com.labos.test.TestQuality
import com.labos.test.TestResults
import com.labos.test.csrfToken
import com.labos.testkit.Verifies
import org.awaitility.Awaitility.await
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import org.springframework.test.web.servlet.request.RequestPostProcessor
import org.springframework.transaction.support.TransactionTemplate
import tools.jackson.databind.json.JsonMapper
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.util.UUID
import javax.imageio.ImageIO

/**
 * A lab finds none of another's records by their IDs, endpoint by endpoint (implementation guide
 * §13.2). The other modules check it beside each feature. Invented records and placeholder ranges.
 */
@IntegrationTest
@Verifies("REQ-PLAT-001")
internal class TenantIsolationTest
    @Autowired
    constructor(
        private val mvc: MockMvc,
        private val isolation: TestIsolation,
        private val labs: TestLabs,
        private val catalog: TestCatalog,
        private val devices: TestDevices,
        private val instruments: TestInstruments,
        private val results: TestResults,
        private val quality: TestQuality,
        private val receiver: AnalyzerMessageReceiver,
        private val transactions: TransactionTemplate,
        private val json: JsonMapper,
    ) {
        @Test
        fun `another lab's patients, merges and practitioners aren't found`() {
            val tenant = labs.tenants.create()
            val desk = labs.staff(tenant, StandardRole.FRONT_DESK)
            val patient = labs.patient(desk)
            val merge = labs.merge(labs.staff(tenant, StandardRole.LAB_ADMIN), patient, labs.patient(desk))
            val practitioner = create(desk, "/api/v1/identity/practitioners", PRACTITIONER)
            isolation.check(
                "identity",
                tenant,
                mapOf(
                    "getPatient" to RecordRequest(patient),
                    "changePatientEmail" to RecordRequest(patient, body = mapOf("email" to "patient@example.invalid")),
                    "changePatientContacts" to
                        RecordRequest(
                            patient,
                            body =
                                mapOf(
                                    "contacts" to listOf(mapOf("mobile" to "9999900001", "relationship" to "self")),
                                    "reason" to REASON,
                                ),
                        ),
                    "changePatientAbha" to RecordRequest(patient, body = mapOf("abhaAddress" to "patient@abdm")),
                    "correctPatient" to
                        RecordRequest(patient, body = mapOf("fullName" to "Other Name", "sex" to "female", "reason" to REASON)),
                    "listPatientMerges" to RecordRequest(patient),
                    "undoPatientMerge" to RecordRequest(merge, body = mapOf("reason" to REASON)),
                    "correctPractitioner" to RecordRequest(practitioner, body = PRACTITIONER),
                    "changePractitionerMobile" to RecordRequest(practitioner, body = mapOf("mobile" to "9999900001")),
                ),
            )
        }

        @Test
        fun `another lab's tests, packages and code mappings aren't found`() {
            val lab = labs.withPricedTests()
            val admin = labs.staff(lab.tenant, StandardRole.LAB_ADMIN)
            val pack = aPackage(admin, lab.cbc, lab.abo)
            val panel = labs.panel(lab.tenant, "PANEL", "Panel", listOf(lab.cbc, lab.abo))
            post(admin, "/api/v1/catalog/test-list-imports", mapOf("csv" to "code,name\nHB01,Haemoglobin"))
            val mapping = firstId(admin, "/api/v1/catalog/test-mappings", "$.items[0].id")
            val version =
                mapOf(
                    "name" to "Renamed",
                    "department" to TestCatalog.HAEMATOLOGY,
                    "tube" to "edta",
                    "turnaroundHours" to mapOf("routine" to TestCatalog.ROUTINE_HOURS),
                    "parameters" to listOf(TestCatalog.HAEMOGLOBIN),
                )
            isolation.check(
                "catalog",
                lab.tenant,
                mapOf(
                    "getTest" to RecordRequest(lab.cbc),
                    "getTestVersion" to RecordRequest(lab.cbc, 1),
                    "saveTestDraft" to RecordRequest(lab.cbc, body = version),
                    "reviewTestDraft" to RecordRequest(catalog.draft(lab.tenant, "DRAFT"), body = mapOf("decision" to "approve")),
                    "setTestRetirement" to RecordRequest(lab.cbc, body = mapOf("retired" to true)),
                    "getPanel" to RecordRequest(panel),
                    "changePanel" to
                        RecordRequest(
                            panel,
                            body = mapOf("name" to "Renamed", "testIds" to listOf(lab.cbc, lab.abo), "status" to "active"),
                        ),
                    "getPackage" to RecordRequest(pack),
                    "changePackage" to
                        RecordRequest(pack, body = mapOf("name" to "Renamed", "testIds" to listOf(lab.cbc, lab.abo), "status" to "active")),
                    "proposeTestMapping" to RecordRequest(mapping, body = mapOf("baseTestCode" to "HB")),
                    "reviewTestMapping" to RecordRequest(mapping, body = mapOf("decision" to "approve")),
                ),
            )
        }

        @Test
        fun `another lab's rate cards aren't found`() {
            val lab = labs.withPricedTests()
            val admin = labs.staff(lab.tenant, StandardRole.LAB_ADMIN)
            val pack = aPackage(admin, lab.cbc, lab.abo)
            val card =
                create(admin, "/api/v1/pricing/rate-cards", mapOf("kind" to "corporate", "name" to "Acme", "unlistedTests" to "refused"))
            isolation.check(
                "pricing",
                lab.tenant,
                mapOf(
                    "getRateCard" to RecordRequest(card),
                    "changeRateCard" to
                        RecordRequest(card, body = mapOf("name" to "Acme Ltd", "unlistedTests" to "refused", "status" to "active")),
                    "setRateCardPrice" to RecordRequest(card, body = mapOf("testId" to lab.cbc, "amountPaise" to PAISE)),
                    "withdrawRateCardPrice" to RecordRequest(card, body = mapOf("testId" to lab.cbc)),
                    "setRateCardPackagePrice" to RecordRequest(card, body = mapOf("packageId" to pack, "amountPaise" to PAISE)),
                    "withdrawRateCardPackagePrice" to RecordRequest(card, body = mapOf("packageId" to pack)),
                ),
                // Its path names a standard role, the same in every lab.
                notRecords = setOf("setDiscountRule"),
            )
        }

        @Test
        fun `another lab's analyzers, code mappings and unmatched results aren't found`() {
            val bench = analyzerLab()
            val device = devices.agent(bench.lab.tenant, bench.admin).deviceId
            val mapping = mapOf("code" to "WBC", "testId" to bench.lab.cbc, "parameterCode" to "TLC")
            isolation.check(
                "instruments",
                bench.lab.tenant,
                mapOf(
                    "getAnalyzer" to RecordRequest(bench.analyzer),
                    "changeAnalyzer" to RecordRequest(bench.analyzer, body = instruments.settings(device, name = "Renamed")),
                    "approveInterfaceValidation" to RecordRequest(bench.analyzer, body = mapOf("evidence" to REASON)),
                    "draftTestMapping" to RecordRequest(bench.analyzer, body = mapping),
                    "listAnalyzerMessages" to RecordRequest(bench.analyzer),
                    "approveTestMapping" to RecordRequest(bench.mapping),
                    "retireTestMapping" to RecordRequest(bench.mapping),
                    "assignUnmatchedResult" to RecordRequest(unmatchedResult(bench), body = mapOf("sampleId" to "0000999993")),
                    "dismissUnmatchedResult" to RecordRequest(unmatchedResult(bench), body = mapOf("reason" to REASON)),
                    "retireAnalyzer" to RecordRequest(bench.analyzer),
                ),
            )
        }

        @Test
        fun `another lab's test results and critical alerts aren't found`() {
            val lab = results.lab()
            val critical = labs.pricedTest(lab.tenant, "CRIT", PAISE, parameters = TestCatalog.CRITICAL_HAEMOGLOBIN)
            val result = resultOf(lab, critical, "CRIT")
            results.enter(lab.bench, result, "HB", version = 1, value = "5.0")
            val alert = firstId(lab.bench, "/api/v1/results/critical-alerts", "$.items[0].id")
            val reflex = proposedReflex(result, lab.abo)
            val call = mapOf("person" to "Dr Invented", "relation" to "doctor", "phone" to "9999900001", "reached" to false)
            isolation.check(
                "results",
                lab.tenant,
                mapOf(
                    "getTestResult" to RecordRequest(result),
                    "enterValue" to RecordRequest(result, "HB", body = mapOf("value" to "5.1", "reason" to REASON)),
                    "withdrawValues" to RecordRequest(result, body = mapOf("reason" to REASON)),
                    "validateTestResult" to RecordRequest(result),
                    "logCriticalCall" to RecordRequest(alert, body = call),
                    "approveReflexOrder" to RecordRequest(reflex),
                    "declineReflexOrder" to RecordRequest(reflex, body = mapOf("note" to REASON)),
                ),
            )
        }

        @Test
        fun `another lab's waste bags aren't found`() {
            val tenant = labs.tenants.create()
            val bag =
                mapOf(
                    "siteId" to tenant.siteId.value,
                    "barcode" to "BMW-0001",
                    "category" to "yellow",
                    "weightGrams" to 1200,
                    "pretreatment" to "none",
                )
            val id = create(labs.staff(tenant, StandardRole.TECHNOLOGIST), "/api/v1/statutory/waste-bags", bag)
            isolation.check("statutory", tenant, mapOf("strikeOutWasteBag" to RecordRequest(id, body = mapOf("reason" to REASON))))
        }

        @Test
        fun `another lab's QC, accreditations, LIS verifications and parallel runs aren't found`() {
            val bench = analyzerLab()
            val lab = bench.lab
            val manager = labs.staff(lab.tenant, StandardRole.QUALITY_MANAGER)
            val material = quality.material(bench.signatory, level = 1)
            quality.target(bench.signatory, bench.analyzer, lab.cbc, material, mean = "10.0", sd = "0.2")
            quality.run(lab.bench, bench.analyzer, lab.cbc, QcReading(material, "HB", "12.0"))
            val violation = firstId(lab.bench, TestQuality.VIOLATIONS, "$.items[0].id")
            val today = LocalDate.now()
            val site = lab.tenant.siteId.value
            val certificate = mapOf("certificateNumber" to "MC-0001", "validFrom" to today, "validUntil" to today.plusYears(1))
            val accreditation = create(manager, "${TestQuality.QUALITY}/accreditations", certificate + ("siteId" to site))
            val period = mapOf("siteId" to site, "from" to today.minusMonths(6), "until" to today)
            val verification = create(manager, "${TestQuality.QUALITY}/lis-verifications", period, id = "$.verification.id")
            val run = create(manager, "${TestQuality.QUALITY}/parallel-runs", mapOf("csv" to PARALLEL_RUN))
            val difference = firstId(manager, "${TestQuality.QUALITY}/parallel-runs/$run", "$.differences[0].id")
            isolation.check(
                "quality",
                lab.tenant,
                mapOf(
                    "getQcRuleSet" to RecordRequest(lab.cbc),
                    "setQcRuleSet" to RecordRequest(lab.cbc, body = mapOf("rules" to listOf("1-3s"))),
                    "recordQcCorrectiveAction" to
                        RecordRequest(violation, body = mapOf("correctiveAction" to REASON, "countsAfresh" to false)),
                    "getQcResultsAtRisk" to RecordRequest(violation),
                    "resolveQcViolation" to RecordRequest(violation, body = mapOf("correctiveAction" to REASON)),
                    "retireQcMaterial" to RecordRequest(material),
                    "dismissQcReading" to RecordRequest(waitingQc(bench), body = mapOf("reason" to REASON)),
                    "changeAccreditation" to RecordRequest(accreditation, body = certificate),
                    "uploadAccreditationSymbol" to RecordRequest(accreditation, body = png()),
                    "suspendAccreditation" to RecordRequest(accreditation, body = mapOf("reason" to REASON)),
                    "liftAccreditationSuspension" to RecordRequest(accreditation),
                    "setAccreditationScope" to RecordRequest(accreditation, body = mapOf("testIds" to listOf(lab.cbc))),
                    "getLisVerification" to RecordRequest(verification),
                    "reviewLisVerification" to RecordRequest(verification, body = mapOf("note" to REASON)),
                    "getParallelRun" to RecordRequest(run),
                    "explainDifference" to RecordRequest(run, difference, body = mapOf("explanation" to REASON)),
                ),
            )
        }

        private class AnalyzerLab(
            val lab: ResultsLab,
            val admin: RequestPostProcessor,
            val signatory: RequestPostProcessor,
            val device: UUID,
            val analyzer: UUID,
            val mapping: UUID,
        )

        /** A lab with a live analyzer that measures its CBC's haemoglobin. */
        private fun analyzerLab(): AnalyzerLab {
            val lab = results.lab()
            val admin = labs.staff(lab.tenant, StandardRole.LAB_ADMIN)
            val signatory = labs.staff(lab.tenant, StandardRole.SIGNATORY)
            val device = devices.agent(lab.tenant, admin).deviceId
            val analyzer = instruments.analyzer(admin, device)
            val mapping = instruments.approvedMapping(admin, signatory, analyzer, "HGB", lab.cbc)
            instruments.approveInterface(signatory, analyzer)
            return AnalyzerLab(lab, admin, signatory, device, analyzer, mapping)
        }

        /** A result [bench]'s analyzer sent under a sample ID the lab doesn't have. */
        private fun unmatchedResult(bench: AnalyzerLab): UUID {
            val sample = "TYPO-${UUID.randomUUID().toString().take(SUFFIX)}"
            val line = ResultLine(1, sample, "HGB", "9.9", "g/dL", "", "N", "F", "20261216093000", "", false)
            val message = AnalyzerMessage.of(bench.analyzer, Instant.now(), ControlText.read(FRAMES), listOf(line), emptyList())
            val device = DeviceId(bench.device)
            TenantContext.runAs(bench.lab.tenant.tenantId) {
                ActorContext.runAs(Actor.device(device, bench.lab.tenant.siteId)) {
                    transactions.executeWithoutResult { receiver.received(device, UUID.randomUUID(), message) }
                }
            }
            return firstId(bench.lab.bench, "/api/v1/instruments/unmatched-results", "$.items[?(@.result.sampleId == '$sample')].result.id")
        }

        /** A control value [bench]'s analyzer sent whose sample ID the lab hasn't set up. */
        private fun waitingQc(bench: AnalyzerLab): UUID {
            val line = ResultLine(1, "QC-UNKNOWN", "HGB", "9.9", "g/dL", "", "N", "F", "20261216093000", "", true)
            instruments.receive(bench.lab.tenant, bench.device, bench.analyzer, Instant.now(), line)
            return await().atMost(Duration.ofSeconds(10)).ignoreExceptions().until(
                { firstId(bench.lab.bench, "/api/v1/quality/qc-readings", "$.items[*].id") },
                { true },
            )
        }

        private fun resultOf(
            lab: ResultsLab,
            test: UUID,
            code: String,
        ): UUID = results.await(lab.bench, instruments.acceptedSample(lab.tenant, test).sampleId, count = 1).getValue(code)

        /** [test] waiting for a decision, as a rule on [result]'s haemoglobin would propose it (ADR-112). */
        private fun proposedReflex(
            result: UUID,
            test: UUID,
        ): UUID {
            val id = UUID.randomUUID()
            TestDatabase.executeAsOwner(
                """
                insert into results.reflex_order
                  (id, tenant_id, test_result_id, result_id, revision, site_id, visit_id, parameter_code, test_id, status, proposed_at, version)
                select '$id', t.tenant_id, t.id, r.id, r.revision, t.site_id, t.visit_id, r.parameter_code, '$test', 'proposed', now(), 1
                  from results.test_result t
                  join results.result r on r.test_result_id = t.id
                 where t.id = '$result' and r.parameter_code = 'HB'
                """,
            )
            return id
        }

        private fun aPackage(
            admin: RequestPostProcessor,
            vararg tests: UUID,
        ): UUID = create(admin, "/api/v1/catalog/packages", mapOf("code" to "PACK", "name" to "Package", "testIds" to tests.toList()))

        /** An invented square PNG, standing in for a symbol. */
        private fun png(): ByteArray =
            ByteArrayOutputStream().use { out ->
                ImageIO.write(BufferedImage(SYMBOL_SIDE, SYMBOL_SIDE, BufferedImage.TYPE_INT_RGB), "png", out)
                out.toByteArray()
            }

        /** What [staff] creates at [path] from [body]: the ID at [id] in the answer. */
        private fun create(
            staff: RequestPostProcessor,
            path: String,
            body: Any,
            id: String = "$.id",
        ): UUID = UUID.fromString(JsonPath.read(post(staff, path, body), id))

        private fun post(
            staff: RequestPostProcessor,
            path: String,
            body: Any,
        ): String =
            mvc
                .post(path) {
                    with(staff)
                    with(csrfToken())
                    header("Idempotency-Key", UUID.randomUUID())
                    contentType = MediaType.APPLICATION_JSON
                    content = json.writeValueAsString(body)
                }.andExpect { status { is2xxSuccessful() } }
                .andReturn()
                .response.contentAsString

        /** The first ID [query] finds in what [staff] reads at [path]. */
        private fun firstId(
            staff: RequestPostProcessor,
            path: String,
            query: String,
        ): UUID {
            val body =
                mvc
                    .get(path) { with(staff) }
                    .andExpect { status { isOk() } }
                    .andReturn()
                    .response.contentAsString
            return when (val found = JsonPath.read<Any>(body, query)) {
                is List<*> -> UUID.fromString(found.first() as String)
                else -> UUID.fromString(found as String)
            }
        }

        private companion object {
            const val REASON = "Checking what another lab can reach"
            const val PAISE = 40_000L
            const val SUFFIX = 8
            const val SYMBOL_SIDE = 300
            const val FRAMES = "<ENQ><STX>1H|\\^&|||Synthetic<CR><ETX>3C<CR><LF><EOT>"
            const val PARALLEL_RUN = "sample_id,test_code,parameter_code,value,unit,flag,range_low,range_high\n0000999993,CBC,HB,12.0,,,,"
            val PRACTITIONER =
                mapOf(
                    "fullName" to "Dr. Anil Fixturemehta",
                    "qualification" to "MBBS, MD",
                    "registerKind" to "medical",
                    "registerState" to "IN-MH",
                    "registrationNumber" to "MMC-4321",
                )
        }
    }
