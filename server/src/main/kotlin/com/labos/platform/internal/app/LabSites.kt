package com.labos.platform.internal.app

import com.labos.platform.ActorContext
import com.labos.platform.AuditEntry
import com.labos.platform.AuditLog
import com.labos.platform.FieldError
import com.labos.platform.InvalidInput
import com.labos.platform.Policy
import com.labos.platform.Purpose
import com.labos.platform.ResourceNotFound
import com.labos.platform.RulePack
import com.labos.platform.SiteId
import com.labos.platform.StaleVersion
import com.labos.platform.atUtc
import com.labos.platform.internal.PlatformPermissions
import com.labos.platform.internal.db.SiteRepository
import com.labos.platform.internal.db.jooq.tables.records.SiteRecord
import com.labos.platform.internal.rulepacks.RulePackCatalogue
import com.labos.platform.nowMicros
import org.springframework.stereotype.Service
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.time.Clock

/** One of the lab's sites, with the details its documents print and the rule-pack it follows (ADR-045). */
internal data class LabSite(
    val id: SiteId,
    val code: String,
    val name: String,
    val stateCode: String,
    val pincode: String,
    val open: Boolean,
    val address: String?,
    val registrationNumber: String?,
    val rules: RulePack,
    val version: Int,
)

/** The details of a site its documents print, as the lab admin sets them. */
internal data class SiteDetailsForm(
    val address: String,
    val registrationNumber: String?,
)

/** The current lab's sites (implementation guide §22.3), and the details its documents print about each. */
@Service
internal class LabSites(
    private val sites: SiteRepository,
    private val catalogue: RulePackCatalogue,
    private val policy: Policy,
    private val auditLog: AuditLog,
    private val clock: Clock,
    transactionManager: PlatformTransactionManager,
) {
    private val readOnly = TransactionTemplate(transactionManager).apply { isReadOnly = true }
    private val writing = TransactionTemplate(transactionManager)

    /** Every site, open or closed, by code. */
    fun all(purpose: Purpose): List<LabSite> {
        policy.require(PlatformPermissions.VIEW_SITES, purpose)
        return readOnly.execute { sites.findAll() }.orEmpty().map(::toLabSite)
    }

    fun find(
        id: SiteId,
        purpose: Purpose,
    ): LabSite {
        policy.require(PlatformPermissions.VIEW_SITES, purpose)
        return readOnly.execute { sites.findById(id) }?.let(::toLabSite) ?: throw ResourceNotFound("site")
    }

    /**
     * Sets what [id]'s documents print about it (REQ-PLAT-021): its address, and its registration
     * number where its rule-pack names a registration law, and only there. A form that changes
     * nothing changes nothing, and records nothing.
     */
    fun changeDetails(
        id: SiteId,
        form: SiteDetailsForm,
        expectedVersion: Int,
    ): LabSite {
        policy.require(PlatformPermissions.MANAGE_SITES, Purpose.STATUTORY)
        return checkNotNull(
            writing.execute {
                val site = sites.findById(id) ?: throw ResourceNotFound("site")
                val rules = catalogue.forState(site.stateCode)
                val address = SiteRules.address(form.address)
                val number = form.registrationNumber?.trim()?.takeIf { it.isNotEmpty() }
                checkDetails(address, number, rules)
                if (site.version != expectedVersion) throw StaleVersion()
                val changed =
                    listOfNotNull(
                        "address".takeIf { address != site.address },
                        "registrationNumber".takeIf {
                            number !=
                                site.registrationNumber
                        },
                    )
                if (changed.isEmpty()) return@execute toLabSite(site)

                val updated =
                    sites.updateDetails(
                        id,
                        address,
                        number,
                        expectedVersion,
                        clock.nowMicros().atUtc(),
                        ActorContext.current().userId?.value,
                    )
                if (!updated) throw StaleVersion()
                auditLog.record(
                    AuditEntry(
                        "platform.site.details-changed",
                        "platform.site",
                        id.value,
                        Purpose.STATUTORY,
                        detail = mapOf("address" to ("address" in changed), "registrationNumber" to ("registrationNumber" in changed)),
                    ),
                )
                toLabSite(checkNotNull(sites.findById(id)))
            },
        )
    }

    private fun checkDetails(
        address: String?,
        number: String?,
        rules: RulePack,
    ) {
        val errors =
            buildList {
                if (address == null) add(FieldError("address", "Size"))
                when {
                    number == null -> Unit
                    rules.establishmentRegistration == null -> add(FieldError("registrationNumber", "NotApplicable"))
                    !SiteRules.REGISTRATION_NUMBER.matches(number) -> add(FieldError("registrationNumber", "Pattern"))
                }
            }
        if (errors.isNotEmpty()) throw SiteDetailsInvalid(errors)
    }

    private fun toLabSite(site: SiteRecord): LabSite =
        LabSite(
            id = SiteId(site.id),
            code = site.code,
            name = site.name,
            stateCode = site.stateCode,
            pincode = site.pincode,
            open = site.status == SiteRules.OPEN,
            address = site.address,
            registrationNumber = site.registrationNumber,
            rules = catalogue.forState(site.stateCode),
            version = site.version,
        )
}

/** How a site's details are written. */
internal object SiteRules {
    const val OPEN = "active"
    const val MAX_ADDRESS = 300
    const val MAX_ADDRESS_LINES = 4
    val REGISTRATION_NUMBER = Regex("^[A-Za-z0-9][A-Za-z0-9 ./-]{0,39}$")

    /**
     * [address] as documents print it: each line trimmed, blank lines dropped, at most
     * [MAX_ADDRESS_LINES] lines and [MAX_ADDRESS] characters; null if it is empty or too long.
     */
    fun address(address: String): String? {
        val lines = address.lines().map { it.trim().replace(SPACES, " ") }.filter { it.isNotEmpty() }
        val joined = lines.joinToString("\n")
        return joined.takeIf { lines.isNotEmpty() && lines.size <= MAX_ADDRESS_LINES && joined.length <= MAX_ADDRESS }
    }

    private val SPACES = Regex("\\s+")
}

/** The address or registration number isn't one a site's documents can print. */
internal class SiteDetailsInvalid(
    errors: List<FieldError>,
) : InvalidInput("PLATFORM_SITE_DETAILS_INVALID", "The site's details aren't valid", errors)
