package com.labos.test

import com.labos.platform.internal.app.StaffDirectory
import org.springframework.context.annotation.Primary
import org.springframework.stereotype.Component
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Stands in for Keycloak in integration tests, which sign staff in without it (KeycloakStaffDirectoryTest
 * tests the real directory against a real Keycloak). It keeps the same rules: a person is found by
 * email, and only an organization that exists has members.
 */
@Primary
@Component
internal class InMemoryStaffDirectory : StaffDirectory {
    private val organizations = ConcurrentHashMap.newKeySet<String>()
    private val people = ConcurrentHashMap<String, String>()
    private val memberships = ConcurrentHashMap.newKeySet<Membership>()

    override fun ensureOrganization(
        slug: String,
        displayName: String,
    ) {
        organizations += slug
    }

    override fun ensurePerson(
        email: String,
        displayName: String,
    ): String = people.computeIfAbsent(email.trim().lowercase()) { "kc-${UUID.randomUUID()}" }

    override fun addMember(
        slug: String,
        subject: String,
    ) {
        check(slug in organizations) { "Keycloak has no organization for the tenant $slug" }
        memberships += Membership(slug, subject)
    }

    fun hasOrganization(slug: String): Boolean = slug in organizations

    fun subjectOf(email: String): String? = people[email.lowercase()]

    fun isMember(
        slug: String,
        subject: String,
    ): Boolean = Membership(slug, subject) in memberships

    private data class Membership(
        val slug: String,
        val subject: String,
    )
}
