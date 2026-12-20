package com.labos.dev

import com.labos.LabOsApplication
import com.labos.identity.Sex
import com.labos.identity.internal.app.RegisterPatient
import com.labos.identity.internal.domain.AgeUnit
import com.labos.identity.internal.domain.BirthInput
import com.labos.identity.internal.domain.ContactRelationship
import com.labos.identity.internal.domain.PatientForm
import com.labos.platform.Actor
import com.labos.platform.ActorContext
import com.labos.platform.AuditEntry
import com.labos.platform.AuditLog
import com.labos.platform.NewSite
import com.labos.platform.NewStaffMember
import com.labos.platform.ProvisionTenant
import com.labos.platform.SiteId
import com.labos.platform.StandardRole
import com.labos.platform.TenantContext
import com.labos.platform.TenantId
import com.labos.platform.UserId
import com.labos.platform.atUtc
import com.labos.platform.internal.app.StaffDirectory
import com.labos.platform.internal.app.TenantProvisioning
import com.labos.platform.internal.db.AppUserRepository
import com.labos.platform.internal.db.RoleGrantRepository
import com.labos.platform.internal.db.SiteRepository
import com.labos.platform.internal.db.TenantRepository
import com.labos.platform.nowMicros
import com.labos.platform.todayInIst
import com.labos.saas.internal.app.Subscriptions
import com.labos.testkit.synthetic.SyntheticHousehold
import com.labos.testkit.synthetic.SyntheticPeople
import com.labos.testkit.synthetic.SyntheticPerson
import org.slf4j.LoggerFactory
import org.springframework.boot.WebApplicationType
import org.springframework.boot.builder.SpringApplicationBuilder
import org.springframework.context.ApplicationContext
import org.springframework.transaction.support.TransactionTemplate
import tools.jackson.databind.json.JsonMapper
import java.nio.file.Path
import java.time.Clock
import com.labos.testkit.synthetic.Sex as SyntheticSex

/**
 * Loads the demo tenant into the local database (implementation guide §4): "Demo Diagnostics",
 * on the Lab plan, with two sites, one member of staff per standard role, a newcomer, 500
 * synthetic patients and a small catalogue of its own ([DemoCatalogue]). It leaves an existing demo
 * tenant alone, adding only what it lacks, so `./dev up` runs it every time.
 *
 * Everything goes through the server's own services and repositories, so the demo data keeps
 * every rule real data does: row-level security, patient numbers, audit events and tenant events.
 */
fun main(args: Array<String>) {
    SpringApplicationBuilder(LabOsApplication::class.java)
        .profiles("dev")
        .web(WebApplicationType.NONE)
        .run(*LOADING_ONLY, *args)
        .use { context ->
            DemoStaff.requireInKeycloakRealm(context.getBean(JsonMapper::class.java))
            val demo = DemoTenant.from(context).load()
            DemoCatalogue.from(context).load(demo.tenantId, demo.siteId)
        }
}

/**
 * Nothing but the loading runs, with no scheduled jobs and no retries of old events, and only
 * what ./dev up should say is logged. As command-line properties, these outrank application-dev.yaml.
 */
private val LOADING_ONLY =
    arrayOf(
        "--db-scheduler.enabled=false",
        "--spring.modulith.events.republish-outstanding-events-on-restart=false",
        "--spring.main.log-startup-info=false",
        "--logging.level.root=warn",
        "--logging.level.com.labos=warn",
        "--logging.level.com.labos.dev=info",
    )

internal class DemoTenant(
    private val tenants: TenantRepository,
    private val sites: SiteRepository,
    private val provisioning: TenantProvisioning,
    private val directory: StaffDirectory,
    private val subscriptions: Subscriptions,
    private val staffing: DemoStaffing,
    private val registerPatient: RegisterPatient,
    private val transactions: TransactionTemplate,
    private val clock: Clock,
) {
    /** The demo tenant and its first site, loading them unless they are there. */
    fun load(): Loaded {
        tenants.findBySlug(SLUG)?.let { existing ->
            log.info("The demo tenant is already loaded")
            val tenantId = TenantId(existing.id)
            val main = TenantContext.runAs(tenantId) { transactions.execute { sites.findAll().first { it.code == MAIN_SITE } } }
            return Loaded(tenantId, SiteId(checkNotNull(main).id))
        }
        val admin = DemoStaff.ADMIN
        val tenant =
            provisioning.provision(
                ProvisionTenant(
                    slug = SLUG,
                    legalName = "Demo Diagnostics Private Limited",
                    displayName = "Demo Diagnostics",
                    firstSite = NewSite(code = MAIN_SITE, name = "Demo Diagnostics, Sector 14", stateCode = "IN-HR", pincode = "122001"),
                    firstAdmin = NewStaffMember(displayName = admin.displayName, email = admin.email),
                ),
            )
        subscriptions.start(tenant.tenantId, PLAN, renewsOn = clock.todayInIst().plusYears(1))
        DemoStaff.entries.forEach { member ->
            val subject = directory.ensurePerson(member.email, member.displayName)
            check(subject == member.subject) { "Keycloak has another account for ${member.username}" }
            directory.addMember(SLUG, subject)
        }
        val staff =
            TenantContext.runAs(tenant.tenantId) {
                ActorContext.runAs(Actor.user(tenant.adminUserId, tenant.siteId)) {
                    transactions.execute { staffing.addSiteAndStaff(tenant.adminUserId) }
                }
            }
        val desk = checkNotNull(staff).getValue(DemoStaff.DESK)
        val registered = registerPatients(tenant.tenantId, Actor.user(desk, tenant.siteId))
        log.info("Loaded the demo tenant: {} staff and {} synthetic patients", DemoStaff.entries.size, registered)
        return Loaded(tenant.tenantId, tenant.siteId)
    }

    /** The demo tenant, with the site its staff work at. */
    data class Loaded(
        val tenantId: TenantId,
        val siteId: SiteId,
    )

    /** Registers the first [PATIENTS] synthetic people, household by household, as the front desk would. */
    private fun registerPatients(
        tenantId: TenantId,
        desk: Actor,
    ): Int =
        TenantContext.runAs(tenantId) {
            ActorContext.runAs(desk) {
                SyntheticPeople()
                    .households()
                    .flatMap { household -> household.members.mapIndexed { index, person -> formFor(household, index, person) } }
                    .take(PATIENTS)
                    .onEach { registerPatient.register(it) }
                    .count()
            }
        }

    private fun formFor(
        household: SyntheticHousehold,
        index: Int,
        person: SyntheticPerson,
    ): PatientForm =
        PatientForm(
            fullName = person.name.full,
            sex =
                when (person.sex) {
                    SyntheticSex.FEMALE -> Sex.FEMALE
                    SyntheticSex.MALE -> Sex.MALE
                    SyntheticSex.OTHER -> Sex.OTHER
                },
            birth = person.dateOfBirth?.let(BirthInput::OnDate) ?: BirthInput.AtAge(person.ageYears, AgeUnit.YEARS),
            // The household shares one number, which its first member gave as their own.
            contacts =
                listOf(
                    PatientForm.ContactForm(
                        household.mobile,
                        if (index == 0) ContactRelationship.SELF else ContactRelationship.RELATIVE,
                    ),
                ),
            pincode = person.pincode,
        )

    companion object {
        /** The tenant's slug, and the alias of its Keycloak organization. */
        const val SLUG = "demo-diagnostics"
        const val MAIN_SITE = "MAIN"
        const val PATIENTS = 500

        /** Two sites and eight staff fit the Lab plan's limits (plan §5.2). */
        const val PLAN = "lab"

        private val log = LoggerFactory.getLogger(DemoTenant::class.java)

        fun from(context: ApplicationContext) =
            DemoTenant(
                tenants = context.getBean(TenantRepository::class.java),
                sites = context.getBean(SiteRepository::class.java),
                provisioning = context.getBean(TenantProvisioning::class.java),
                directory = context.getBean(StaffDirectory::class.java),
                subscriptions = context.getBean(Subscriptions::class.java),
                staffing =
                    DemoStaffing(
                        sites = context.getBean(SiteRepository::class.java),
                        users = context.getBean(AppUserRepository::class.java),
                        grants = context.getBean(RoleGrantRepository::class.java),
                        auditLog = context.getBean(AuditLog::class.java),
                        clock = context.getBean(Clock::class.java),
                    ),
                registerPatient = context.getBean(RegisterPatient::class.java),
                transactions = context.getBean(TransactionTemplate::class.java),
                clock = context.getBean(Clock::class.java),
            )
    }
}

/**
 * Adds the demo's second site and its staff, inside the caller's transaction, tenant and actor,
 * once they are members of the lab's Keycloak organization. There is no use case for this yet, so
 * it writes the audit entries one would.
 */
internal class DemoStaffing(
    private val sites: SiteRepository,
    private val users: AppUserRepository,
    private val grants: RoleGrantRepository,
    private val auditLog: AuditLog,
    private val clock: Clock,
) {
    fun addSiteAndStaff(adminId: UserId): Map<DemoStaff, UserId> {
        val now = clock.nowMicros().atUtc()
        val siteId = SiteId.new()
        sites.insert(siteId, "NOIDA", "Demo Diagnostics collection centre, Noida", "IN-UP", "201301", now, adminId.value)
        auditLog.record(AuditEntry("platform.site.created", "platform.site", siteId.value, purpose = null))

        return DemoStaff.entries.filter { it != DemoStaff.ADMIN }.associateWith { member ->
            val userId = UserId.new()
            users.insert(userId, member.subject, member.displayName, member.email, now, adminId.value)
            auditLog.record(AuditEntry("platform.user.created", "platform.app-user", userId.value, purpose = null))
            val grantId = grants.grant(userId, member.role, siteId = null, now, adminId.value)
            auditLog.record(
                AuditEntry(
                    "platform.role.granted",
                    "platform.role-grant",
                    grantId,
                    purpose = null,
                    detail = mapOf("userId" to userId.value, "role" to member.role.code),
                ),
            )
            userId
        } + (DemoStaff.ADMIN to adminId)
    }
}

/** One member of staff per standard role. Each [subject] is their user ID in infra/keycloak/staff-realm.json. */
internal enum class DemoStaff(
    val subject: String,
    val username: String,
    val displayName: String,
    val role: StandardRole,
) {
    ADMIN("3f6d2a7e-1c4b-4e8a-9b2d-5a7c1e3f9d01", "admin", "Anita Admin", StandardRole.LAB_ADMIN),
    DESK("3f6d2a7e-1c4b-4e8a-9b2d-5a7c1e3f9d02", "desk", "Deepak Desk", StandardRole.FRONT_DESK),
    PHLEBOTOMIST("3f6d2a7e-1c4b-4e8a-9b2d-5a7c1e3f9d03", "phlebotomist", "Pooja Phlebotomist", StandardRole.PHLEBOTOMIST),
    TECHNOLOGIST("3f6d2a7e-1c4b-4e8a-9b2d-5a7c1e3f9d04", "technologist", "Tarun Technologist", StandardRole.TECHNOLOGIST),
    SIGNATORY("3f6d2a7e-1c4b-4e8a-9b2d-5a7c1e3f9d05", "signatory", "Sunita Signatory", StandardRole.SIGNATORY),
    QUALITY("3f6d2a7e-1c4b-4e8a-9b2d-5a7c1e3f9d06", "quality", "Qasim Quality", StandardRole.QUALITY_MANAGER),
    ACCOUNTS("3f6d2a7e-1c4b-4e8a-9b2d-5a7c1e3f9d07", "accounts", "Arjun Accounts", StandardRole.ACCOUNTS),

    /** New at the front desk, with no authenticator yet: shows a first sign-in (REQ-SEC-007). */
    NEWCOMER("3f6d2a7e-1c4b-4e8a-9b2d-5a7c1e3f9d08", "newcomer", "Naina Newcomer", StandardRole.FRONT_DESK),
    ;

    val email: String get() = "$username@demo-diagnostics.example"

    companion object {
        val REALM_FILE: Path = Path.of("infra/keycloak/staff-realm.json")

        /** The demo staff sign in through Keycloak, so each must be in its realm, with the same ID. */
        fun requireInKeycloakRealm(mapper: JsonMapper) {
            val realm = mapper.readTree(REALM_FILE.toFile())
            val users = realm.path("users").associate { it.path("username").asString() to it.path("id").asString() }
            val missing = entries.filter { users[it.username] != it.subject }
            check(missing.isEmpty()) { "$REALM_FILE lacks the demo staff ${missing.map { it.username }}, or has other IDs for them" }
        }
    }
}
