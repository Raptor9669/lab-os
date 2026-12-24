package com.labos.test

import com.jayway.jsonpath.JsonPath
import com.labos.platform.SiteId
import com.labos.platform.StandardRole
import com.labos.platform.internal.db.jooq.Tables.AUDIT_EVENT
import org.jooq.DSLContext
import org.springframework.http.MediaType
import org.springframework.stereotype.Component
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import org.springframework.test.web.servlet.put
import org.springframework.test.web.servlet.request.RequestPostProcessor
import org.springframework.transaction.support.TransactionTemplate
import tools.jackson.databind.json.JsonMapper
import java.util.UUID

/**
 * Labs ready for the desk's work: tests the lab can order at walk-in prices, patients and sites,
 * made through the API as the lab's staff make them. Invented data only.
 */
@Component
class TestLabs(
    private val mvc: MockMvc,
    val tenants: TestTenants,
    val signIn: TestSignIn,
    val catalog: TestCatalog,
    private val json: JsonMapper,
    private val dsl: DSLContext,
    private val transactions: TransactionTemplate,
) {
    /** A lab on an LIS plan whose admin has priced the CBC at ₹450 and the blood group at ₹150.50. */
    fun withPricedTests(): PricedLab {
        val tenant = tenants.create()
        val admin = staff(tenant, StandardRole.LAB_ADMIN)
        val cbc = catalog.orderable(tenant, "CBC", "Complete blood count")
        val abo = catalog.orderable(tenant, "ABO", "Blood group")
        price(admin, cbc, CBC_PAISE)
        price(admin, abo, ABO_PAISE)
        return PricedLab(tenant, cbc, abo)
    }

    fun staff(
        tenant: TestTenant,
        role: StandardRole,
        site: SiteId? = null,
    ): RequestPostProcessor = signIn.asStaff(tenant, tenants.addStaff(tenant, role, site = site))

    /**
     * A signatory at [site], or at every site, whom the lab admin has registered (ADR-047): an MD in
     * [subject], with an invented council registration valid until [validUntil], or with no renewal
     * date when it is null.
     */
    fun registeredSignatory(
        tenant: TestTenant,
        site: SiteId? = null,
        subject: String = "pathology",
        validUntil: String? = "2030-03-31",
    ): RequestPostProcessor = signIn.asStaff(tenant, registeredSignatoryMember(tenant, site, subject, validUntil))

    /** A signatory as [registeredSignatory] makes one, for tests that act as them outside a request. */
    fun registeredSignatoryMember(
        tenant: TestTenant,
        site: SiteId? = null,
        subject: String = "pathology",
        validUntil: String? = "2030-03-31",
    ): TestStaffMember {
        val member = tenants.addStaff(tenant, StandardRole.SIGNATORY, site = site)
        val admin = staff(tenant, StandardRole.LAB_ADMIN)
        val staffMember = "/api/v1/platform/staff/${member.userId.value}"
        val version = JsonPath.read<Int>(mvc.get(staffMember) { with(admin) }.andReturn().response.contentAsString, "$.version")
        val registration = mapOf("council" to "Fixture Medical Council", "number" to "FMC/0001", "validUntil" to validUntil)
        mvc
            .put("$staffMember/profile") {
                with(admin)
                with(csrfToken())
                header("If-Match", "\"$version\"")
                contentType = MediaType.APPLICATION_JSON
                content =
                    json.writeValueAsString(
                        mapOf(
                            "registeredName" to "Dr Fixture Signatory",
                            "qualifications" to listOf(mapOf("degree" to "md", "subject" to subject)),
                            "councilRegistration" to registration.filterValues { it != null },
                        ),
                    )
            }.andExpect { status { isOk() } }
        return member
    }

    /** A patient registered by [desk]: a woman born in [BIRTH_YEAR], who gave the year only, with [labReference] if given (ADR-036). */
    fun patient(
        desk: RequestPostProcessor,
        labReference: String? = null,
        sex: String = "female",
        birthYear: Int = BIRTH_YEAR,
    ): UUID =
        id(
            mvc.post("/api/v1/identity/patients") {
                sendJson(
                    desk,
                    buildMap {
                        put("fullName", "Test Patient")
                        put("sex", sex)
                        put("birth", mapOf("birthYear" to birthYear))
                        labReference?.let { put("labReference", it) }
                    },
                )
            },
        )

    /** [admin] merges patient [merged] into [kept], with a reason (ADR-059); the merge's ID. */
    fun merge(
        admin: RequestPostProcessor,
        kept: UUID,
        merged: UUID,
    ): UUID =
        id(
            mvc.post("/api/v1/identity/patient-merges") {
                sendJson(admin, mapOf("keptPatientId" to kept, "mergedPatientId" to merged, "reason" to "Same mobile and birth year"))
            },
        )

    /**
     * A test [tenant] can order, collected in [tube] and measuring [parameters], priced by its admin
     * at [amountPaise]; [sensitive], whose reports never go out on their own, if asked.
     */
    fun pricedTest(
        tenant: TestTenant,
        code: String,
        amountPaise: Long,
        tube: String = "edta",
        parameters: List<Map<String, Any>> = listOf(TestCatalog.HAEMOGLOBIN),
        sensitive: Boolean = false,
        urgentHours: Int? = null,
        department: String = TestCatalog.HAEMATOLOGY,
        stability: Map<String, Any>? = null,
        timing: Map<String, Any>? = null,
        reportComment: Map<String, Any>? = null,
    ): UUID {
        val test =
            catalog.orderable(
                tenant,
                code,
                tube = tube,
                parameters = parameters,
                sensitive = sensitive,
                urgentHours = urgentHours,
                department = department,
                stability = stability,
                timing = timing,
                reportComment = reportComment,
            )
        price(staff(tenant, StandardRole.LAB_ADMIN), test, amountPaise)
        return test
    }

    /**
     * A routine visit [desk] made for [patient] at [site], with [tests] and [packages], at the walk-in
     * rate or on [rateCard] with its [reference], back-entered with [backEntry] if given (ADR-092).
     */
    fun visit(
        desk: RequestPostProcessor,
        patient: UUID,
        site: SiteId,
        vararg tests: UUID,
        rateCard: UUID? = null,
        reference: String? = null,
        packages: List<UUID> = emptyList(),
        priority: String = "routine",
        backEntry: Map<String, Any>? = null,
    ): UUID =
        id(
            mvc.post("/api/v1/orders/visits") {
                sendJson(
                    desk,
                    mapOf(
                        "siteId" to site.value,
                        "patientId" to patient,
                        "priority" to priority,
                        "testIds" to tests.toList(),
                        "packageIds" to packages.takeIf { it.isNotEmpty() },
                        "rateCardId" to rateCard,
                        "rateCardReference" to reference,
                        "backEntry" to backEntry,
                    ).filterValues { it != null },
                )
            },
        )

    /** Cancels [visit]'s tests of [codes], or every test when none is named, as [staff] (ADR-100). */
    fun cancelTests(
        staff: RequestPostProcessor,
        visit: UUID,
        vararg codes: String,
    ) {
        val seen = mvc.get("/api/v1/orders/visits/$visit") { with(staff) }.andReturn().response.contentAsString
        val items =
            JsonPath
                .read<List<Map<String, Any>>>(seen, "$.items[*]")
                .filter { codes.isEmpty() || it["testCode"] in codes }
                .map { it["id"] }
        mvc
            .post("/api/v1/orders/visits/$visit/test-cancellations") {
                with(staff)
                with(csrfToken())
                header("Idempotency-Key", UUID.randomUUID())
                contentType = MediaType.APPLICATION_JSON
                content = json.writeValueAsString(mapOf("orderItemIds" to items, "reason" to "Not wanted"))
            }.andExpect { status { is2xxSuccessful() } }
    }

    /** The status of each test of [visit], in the order the desk ordered them, as [staff] see the visit. */
    fun itemStatuses(
        staff: RequestPostProcessor,
        visit: UUID,
    ): List<String> =
        JsonPath.read(
            mvc
                .get("/api/v1/orders/visits/$visit") { with(staff) }
                .andExpect { status { isOk() } }
                .andReturn()
                .response.contentAsString,
            "$.items[*].status",
        )

    /**
     * A rate card of [kind] the lab admin made, named [name], asking for [referenceLabel] if given,
     * with [prices] by test and [unlisted] tests refused or at the walk-in price; its payer settles
     * later when it is [onCredit].
     */
    fun rateCard(
        tenant: TestTenant,
        name: String,
        prices: Map<UUID, Long>,
        kind: String = "scheme",
        referenceLabel: String? = null,
        unlisted: String = "refused",
        onCredit: Boolean = false,
        client: Map<String, String>? = null,
        creditLimitPaise: Long? = null,
    ): UUID {
        val admin = staff(tenant, StandardRole.LAB_ADMIN)
        val settings =
            mapOf(
                "kind" to kind,
                "name" to name,
                "referenceLabel" to referenceLabel,
                "unlistedTests" to unlisted,
                "onCredit" to onCredit,
                "client" to client,
                "creditLimitPaise" to creditLimitPaise,
            ).filterValues { it != null }
        val card = id(mvc.post("/api/v1/pricing/rate-cards") { sendJson(admin, settings) })
        prices.forEach { (test, amountPaise) ->
            mvc
                .post("/api/v1/pricing/rate-cards/$card/prices") { sendJson(admin, mapOf("testId" to test, "amountPaise" to amountPaise)) }
                .andExpect { status { isCreated() } }
        }
        return card
    }

    /**
     * A package [tenant]'s admin made with [code] and [tests], at [amountPaise] on the walk-in card,
     * or not priced when it is null (ADR-052).
     */
    fun pricedPackage(
        tenant: TestTenant,
        code: String,
        tests: List<UUID>,
        amountPaise: Long?,
    ): UUID {
        val admin = staff(tenant, StandardRole.LAB_ADMIN)
        val made =
            id(
                mvc.post("/api/v1/catalog/packages") {
                    sendJson(admin, mapOf("code" to code, "name" to "Package $code", "testIds" to tests))
                },
            )
        if (amountPaise != null) {
            mvc
                .post("/api/v1/pricing/walk-in-rates/package-prices") {
                    sendJson(admin, mapOf("packageId" to made, "amountPaise" to amountPaise))
                }.andExpect { status { isCreated() } }
        }
        return made
    }

    /** A panel [tenant]'s admin made with [code] and [tests], headed [name] on reports (ADR-113). */
    fun panel(
        tenant: TestTenant,
        code: String,
        name: String,
        tests: List<UUID>,
    ): UUID =
        id(
            mvc.post("/api/v1/catalog/panels") {
                sendJson(staff(tenant, StandardRole.LAB_ADMIN), mapOf("code" to code, "name" to name, "testIds" to tests))
            },
        )

    /** Another open site of [tenant], with [code], in [stateCode]. */
    fun addSite(
        tenant: TestTenant,
        code: String,
        stateCode: String = "IN-HR",
    ): SiteId {
        val site = UUID.randomUUID()
        TestDatabase.executeAsOwner(
            """
            insert into platform.site (id, tenant_id, code, name, state_code, pincode, status, created_at, updated_at, version)
            values ('$site', '${tenant.tenantId}', '$code', 'Site $code', '$stateCode', '122002', 'active', now(), now(), 1)
            """.trimIndent(),
        )
        return SiteId(site)
    }

    /** The actions audited in [tenant] whose module is [module], oldest first. */
    fun audited(
        tenant: TestTenant,
        module: String,
    ): List<String> =
        tenant.asSystem {
            checkNotNull(
                transactions.execute {
                    dsl
                        .select(AUDIT_EVENT.ACTION)
                        .from(AUDIT_EVENT)
                        .where(AUDIT_EVENT.ACTION.startsWith("$module."))
                        .orderBy(AUDIT_EVENT.ID)
                        .fetch(AUDIT_EVENT.ACTION)
                },
            ).filterNotNull()
        }

    /** How many visits [tenant] made this month, as its plan's usage counts them. */
    fun visitsThisMonth(tenant: TestTenant): Long =
        TestDatabase.ownerConnection().use { connection ->
            connection
                .prepareStatement(
                    "select coalesce(sum(quantity), 0) from saas.usage_counter where tenant_id = ? and meter = 'orders.monthly-visits'",
                ).use { statement ->
                    statement.setObject(1, tenant.tenantId.value)
                    statement.executeQuery().use { rows ->
                        rows.next()
                        rows.getLong(1)
                    }
                }
        }

    private fun price(
        admin: RequestPostProcessor,
        test: UUID,
        amountPaise: Long,
    ) {
        mvc
            .post("/api/v1/pricing/walk-in-rates/prices") { sendJson(admin, mapOf("testId" to test, "amountPaise" to amountPaise)) }
            .andExpect { status { isCreated() } }
    }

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

    private fun id(result: org.springframework.test.web.servlet.ResultActionsDsl): UUID =
        UUID.fromString(JsonPath.read(result.andExpect { status { isCreated() } }.andReturn().response.contentAsString, "$.id"))

    companion object {
        const val CBC_PAISE = 45_000L
        const val ABO_PAISE = 15_050L
        const val BIRTH_YEAR = 1990
    }
}

/** A lab with the CBC and the blood group priced, at its first site, coded MAIN. */
data class PricedLab(
    val tenant: TestTenant,
    val cbc: UUID,
    val abo: UUID,
) {
    val siteCode: String get() = "MAIN"
}
