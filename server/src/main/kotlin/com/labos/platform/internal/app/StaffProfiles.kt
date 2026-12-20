package com.labos.platform.internal.app

import com.labos.platform.CouncilRegistration
import com.labos.platform.FieldError
import com.labos.platform.InvalidInput
import com.labos.platform.Qualification
import com.labos.platform.SiteId
import com.labos.platform.StaffProfile
import com.labos.platform.StaffRegistry
import com.labos.platform.UserId
import com.labos.platform.internal.db.RoleGrantRepository
import com.labos.platform.internal.db.StaffProfileRepository
import com.labos.platform.internal.policy.PolicyService
import org.springframework.stereotype.Service
import java.time.LocalDate

/** A staff member's profile as the lab admin wrote it, before [StaffProfileRules] checks it. */
internal data class StaffProfileForm(
    val registeredName: String,
    val qualifications: List<Qualification>,
    val councilRegistration: CouncilRegistrationForm?,
)

internal data class CouncilRegistrationForm(
    val council: String,
    val number: String,
    val validUntil: LocalDate?,
)

/** How a profile in the staff registry is written (ADR-047), naming every field that breaks a rule as the contract names it. */
internal object StaffProfileRules {
    const val MAX_NAME = 100
    const val MAX_QUALIFICATIONS = 6
    const val MIN_COUNCIL = 2
    const val MAX_COUNCIL = 100

    /** A council registration number as certificates write them, such as `HMC/2011/04512`. */
    val COUNCIL_NUMBER = Regex("^[A-Za-z0-9][A-Za-z0-9 ./-]{0,39}$")

    private val SPACES = Regex("\\s+")

    fun check(
        user: UserId,
        form: StaffProfileForm,
    ): StaffProfile {
        val errors = mutableListOf<FieldError>()
        val name = form.registeredName.trim().replace(SPACES, " ")
        if (name.isEmpty() || name.length > MAX_NAME) errors += FieldError("registeredName", if (name.isEmpty()) "Required" else "Size")
        if (form.qualifications.size > MAX_QUALIFICATIONS) errors += FieldError("qualifications", "Size")
        form.qualifications.withIndex().filter { (index, qualification) -> qualification in form.qualifications.take(index) }.forEach {
            errors += FieldError("qualifications[${it.index}]", "Duplicate")
        }
        val registration =
            form.councilRegistration?.let { entered ->
                val council = entered.council.trim().replace(SPACES, " ")
                val number = entered.number.trim().replace(SPACES, " ")
                if (council.length !in MIN_COUNCIL..MAX_COUNCIL) {
                    errors += FieldError("councilRegistration.council", if (council.isEmpty()) "Required" else "Size")
                }
                if (!COUNCIL_NUMBER.matches(number)) {
                    errors += FieldError("councilRegistration.number", if (number.isEmpty()) "Required" else "Format")
                }
                CouncilRegistration(council, number, entered.validUntil)
            }
        if (errors.isNotEmpty()) throw StaffProfileInvalid(errors)
        return StaffProfile(user, name, form.qualifications.toCollection(LinkedHashSet()), registration)
    }
}

/** The profile isn't one the registry can record. */
internal class StaffProfileInvalid(
    errors: List<FieldError>,
) : InvalidInput("PLATFORM_STAFF_PROFILE_INVALID", "The staff member's profile isn't valid", errors)

/** The staff registry as other modules read it (implementation guide §22.3). */
@Service
internal class StaffRegistryService(
    private val profiles: StaffProfileRepository,
    private val grants: RoleGrantRepository,
    private val policy: PolicyService,
) : StaffRegistry {
    override fun profile(user: UserId): StaffProfile? = profiles.find(user)

    override fun holding(
        permission: String,
        site: SiteId,
    ): List<StaffProfile> {
        val roles = requireNotNull(policy.definition(permission)) { "No module defines the permission $permission" }.roles
        return profiles.findAll(grants.activeHoldersOf(roles, site)).values.sortedWith(
            compareBy({
                it.registeredName
            }, { it.userId.value }),
        )
    }
}
