package com.labos.dev

import com.labos.catalog.RangeSex
import com.labos.catalog.TestId
import com.labos.catalog.Tube
import com.labos.catalog.internal.app.ManageTests
import com.labos.catalog.internal.app.TestDecision
import com.labos.catalog.internal.db.TestRepository
import com.labos.catalog.internal.domain.ParameterForm
import com.labos.catalog.internal.domain.RangeForm
import com.labos.catalog.internal.domain.TestContentForm
import com.labos.identity.internal.app.PractitionerIndex
import com.labos.identity.internal.domain.PractitionerForm
import com.labos.identity.internal.domain.PractitionerRegistered
import com.labos.identity.internal.domain.RegisterKind
import com.labos.platform.Actor
import com.labos.platform.ActorContext
import com.labos.platform.Department
import com.labos.platform.Paise
import com.labos.platform.SiteId
import com.labos.platform.TenantContext
import com.labos.platform.TenantId
import com.labos.platform.UserId
import com.labos.platform.internal.db.AppUserRepository
import com.labos.pricing.internal.app.RateCards
import com.labos.results.internal.app.CriticalCalls
import com.labos.results.internal.domain.ContactForm
import org.slf4j.LoggerFactory
import org.springframework.context.ApplicationContext
import org.springframework.transaction.support.TransactionTemplate
import java.math.BigDecimal

/**
 * The demo tenant's own catalogue (implementation guide §4): a few tests a demo can order, result
 * and report, each with a walk-in price, and two referring doctors. The lab admin drafts each test
 * and prices it, the signatory approves it, and the desk registers the doctors, through the use
 * cases staff use, so the demo data keeps every rule real data does.
 *
 * Every range and critical limit here is a placeholder for the local demo: none is clinical
 * content, and none was reviewed. The tests say so in their names and their sources.
 *
 * Each piece is added only if it is missing, so `./dev up` runs it every time, and a load that
 * stopped halfway finishes on the next run.
 */
internal class DemoCatalogue(
    private val manageTests: ManageTests,
    private val tests: TestRepository,
    private val rateCards: RateCards,
    private val practitioners: PractitionerIndex,
    private val users: AppUserRepository,
    private val criticalCalls: CriticalCalls,
    private val transactions: TransactionTemplate,
) {
    fun load(
        tenantId: TenantId,
        siteId: SiteId,
    ) {
        TenantContext.runAs(tenantId) {
            val staff = checkNotNull(transactions.execute { staff(siteId) })
            val added = TESTS.count { test -> add(test, staff) }
            val registered = DOCTORS.count { doctor -> ActorContext.runAs(staff.getValue(DemoStaff.DESK)) { register(doctor) } }
            ActorContext.runAs(staff.getValue(DemoStaff.ADMIN)) { nameEscalationContact() }
            if (added == 0 && registered == 0) {
                log.info("The demo catalogue is already loaded")
            } else {
                log.info("Loaded the demo catalogue: {} tests and {} referring doctors", added, registered)
            }
        }
    }

    /** The demo staff who make the catalogue, as actors at [siteId]. */
    private fun staff(siteId: SiteId): Map<DemoStaff, Actor> =
        listOf(DemoStaff.ADMIN, DemoStaff.SIGNATORY, DemoStaff.DESK).associateWith { member ->
            val user = checkNotNull(users.findBySubject(member.subject)) { "The demo tenant has no ${member.username}" }
            Actor.user(UserId(user.id), siteId)
        }

    /** Makes [demo] orderable at its price, doing only the steps still to do; whether any was. */
    private fun add(
        demo: DemoTest,
        staff: Map<DemoStaff, Actor>,
    ): Boolean {
        val admin = staff.getValue(DemoStaff.ADMIN)
        val listed = transactions.execute { tests.listing().firstOrNull { it.code == demo.code } }
        val id = listed?.id ?: ActorContext.runAs(admin) { manageTests.create(demo.code, demo.content).test.id }
        val approved = listed?.activeVersion != null
        if (!approved) {
            ActorContext.runAs(staff.getValue(DemoStaff.SIGNATORY)) {
                val version = checkNotNull(transactions.execute { tests.find(id) }).version
                manageTests.review(id, version, TestDecision.Approve(note = NOT_REVIEWED, rangeGapsReason = NOT_REVIEWED))
            }
        }
        val priced =
            ActorContext.runAs(admin) {
                val unpriced = rateCards.walkIn().items.any { it.test.id == TestId(id) && it.current == null && it.next == null }
                if (unpriced) rateCards.setPrice(TestId(id), demo.price, effectiveOn = null)
                unpriced
            }
        return listed == null || !approved || priced
    }

    /** Registers [doctor] in the lab's index, unless they are there; whether they were added. */
    private fun register(doctor: PractitionerForm): Boolean =
        try {
            practitioners.register(doctor)
            true
        } catch (_: PractitionerRegistered) {
            false
        }

    /** Names who hears of an overdue critical alert, unless the lab has named someone, so the escalation can be tried. */
    private fun nameEscalationContact() {
        val current = criticalCalls.policy()
        if (current.escalation == null) {
            criticalCalls.setPolicy(current.callWithinMinutes, ContactForm(ESCALATION_NAME, ESCALATION_MOBILE))
        }
    }

    /** A test of the demo catalogue: the lab's code for it, its first version and its walk-in price. */
    private data class DemoTest(
        val code: String,
        val content: TestContentForm,
        val price: Paise,
    )

    companion object {
        private const val NOT_REVIEWED = "Placeholder for the local demo, not reviewed"
        private const val ROUTINE_HOURS = 6
        private const val URGENT_HOURS = 2
        private const val PAISE_PER_RUPEE = 100

        private val log = LoggerFactory.getLogger(DemoCatalogue::class.java)

        /** A placeholder range for anyone of [sex], with critical limits either side. */
        private fun range(
            low: String,
            high: String,
            criticalLow: String,
            criticalHigh: String,
            sex: RangeSex = RangeSex.ANY,
        ) = RangeForm(
            sex = sex.code,
            ageFromDays = 0,
            ageToDays = null,
            low = BigDecimal(low),
            high = BigDecimal(high),
            source = NOT_REVIEWED,
            criticalLow = BigDecimal(criticalLow),
            criticalHigh = BigDecimal(criticalHigh),
        )

        /** A measured parameter named by its base test in tools/dev/demo-base-catalogue.csv. */
        private fun parameter(
            baseTest: String,
            name: String,
            decimals: Int,
            vararg ranges: RangeForm,
        ) = ParameterForm(code = baseTest, name = name, baseTest = baseTest, decimals = decimals, ranges = ranges.toList())

        private fun test(
            code: String,
            name: String,
            department: Department,
            tube: Tube,
            rupees: Long,
            preparation: String? = null,
            vararg parameters: ParameterForm,
        ) = DemoTest(
            code = code,
            content =
                TestContentForm(
                    name = name,
                    department = department.code,
                    method = null,
                    tube = tube.code,
                    routineHours = ROUTINE_HOURS,
                    urgentHours = URGENT_HOURS,
                    preparation = preparation,
                    parameters = parameters.toList(),
                ),
            price = Paise(rupees * PAISE_PER_RUPEE),
        )

        private val TESTS =
            listOf(
                test(
                    "DEMO-CBC",
                    "Demo complete blood count",
                    Department.HAEMATOLOGY,
                    Tube.EDTA,
                    rupees = 350,
                    preparation = null,
                    parameter(
                        "HB",
                        "Haemoglobin",
                        1,
                        range("12.0", "15.5", "7.0", "20.0", RangeSex.FEMALE),
                        range("13.0", "17.0", "7.0", "20.0", RangeSex.MALE),
                    ),
                    parameter("TLC", "Total leucocyte count", 2, range("4.00", "11.00", "2.00", "30.00")),
                    parameter("PLT", "Platelet count", 0, range("150", "450", "50", "1000")),
                ),
                test(
                    "DEMO-GLUF",
                    "Demo fasting glucose",
                    Department.BIOCHEMISTRY,
                    Tube.FLUORIDE,
                    rupees = 120,
                    preparation = "Nothing to eat or drink but water for 8 hours.",
                    parameter("GLU-F", "Glucose fasting", 0, range("70", "100", "50", "400")),
                ),
                test(
                    "DEMO-CREA",
                    "Demo creatinine",
                    Department.BIOCHEMISTRY,
                    Tube.SERUM,
                    rupees = 180,
                    preparation = null,
                    parameter("CREA", "Creatinine", 2, range("0.60", "1.20", "0.20", "5.00")),
                ),
            )

        /** Invented doctors, with registration numbers no council gives. */
        private val DOCTORS =
            listOf(
                PractitionerForm("Rekha Referrer", "MBBS", RegisterKind.MEDICAL, "IN-HR", "DEMO/0001", hprId = null),
                PractitionerForm("Rohan Referrer", "MBBS, MD", RegisterKind.MEDICAL, "IN-HR", "DEMO/0002", hprId = null),
            )

        /** An invented contact: the demo signatory, on a number no one has. */
        private const val ESCALATION_NAME = "Sunita Signatory"
        private const val ESCALATION_MOBILE = "9000000005"

        fun from(context: ApplicationContext) =
            DemoCatalogue(
                manageTests = context.getBean(ManageTests::class.java),
                tests = context.getBean(TestRepository::class.java),
                rateCards = context.getBean(RateCards::class.java),
                practitioners = context.getBean(PractitionerIndex::class.java),
                users = context.getBean(AppUserRepository::class.java),
                criticalCalls = context.getBean(CriticalCalls::class.java),
                transactions = context.getBean(TransactionTemplate::class.java),
            )
    }
}
