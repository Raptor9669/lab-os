package com.labos.platform.internal.app

/**
 * Keycloak's side of labs and their staff (implementation guide §8.1): each tenant is an
 * organization whose alias is its slug, and each person has one account, whichever labs they work
 * for. Signing in needs both a membership here and an active account in the lab ([StaffSessions]).
 *
 * Every call is idempotent, so a step that failed part-way is finished by running it again.
 */
internal interface StaffDirectory {
    /** Creates the tenant's organization, unless it exists. */
    fun ensureOrganization(
        slug: String,
        displayName: String,
    )

    /**
     * The subject of the person with [email], whose account is created first if there is none.
     * Anyone yet to set a password is sent an email to set one.
     */
    fun ensurePerson(
        email: String,
        displayName: String,
    ): String

    /** Makes the person a member of the tenant's organization, unless they already are. */
    fun addMember(
        slug: String,
        subject: String,
    )
}
