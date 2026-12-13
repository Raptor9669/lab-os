package com.labos.platform.internal.keycloak

import com.fasterxml.jackson.annotation.JsonIgnoreProperties
import com.fasterxml.jackson.annotation.JsonInclude
import com.labos.platform.internal.app.StaffDirectory
import com.labos.platform.internal.security.SignInProperties
import org.springframework.http.HttpStatus
import org.springframework.http.HttpStatusCode
import org.springframework.http.MediaType
import org.springframework.http.client.JdkClientHttpRequestFactory
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter
import org.springframework.security.authentication.AnonymousAuthenticationToken
import org.springframework.security.core.authority.AuthorityUtils
import org.springframework.security.oauth2.client.AuthorizedClientServiceOAuth2AuthorizedClientManager
import org.springframework.security.oauth2.client.InMemoryOAuth2AuthorizedClientService
import org.springframework.security.oauth2.client.registration.ClientRegistration
import org.springframework.security.oauth2.client.registration.InMemoryClientRegistrationRepository
import org.springframework.security.oauth2.client.web.client.OAuth2ClientHttpRequestInterceptor
import org.springframework.security.oauth2.core.AuthorizationGrantType
import org.springframework.security.oauth2.core.ClientAuthenticationMethod
import org.springframework.stereotype.Component
import org.springframework.web.client.RestClient
import org.springframework.web.client.body
import tools.jackson.databind.json.JsonMapper
import java.net.URI
import java.net.http.HttpClient

/**
 * The staff directory in Keycloak, through its Admin REST API as the server's own service account
 * ([StaffDirectoryProperties]). The realm is the one staff sign in to ([SignInProperties.issuer]).
 *
 * An organization's name and alias are both the tenant's slug: Keycloak wants names unique too,
 * and two labs may share a display name, which goes in the description. A person's username is
 * their email address, and their whole name is the first name, because many people in India have
 * a single name.
 */
@Component
internal class KeycloakStaffDirectory(
    signIn: SignInProperties,
    private val properties: StaffDirectoryProperties,
    jsonMapper: JsonMapper,
) : StaffDirectory {
    private val signInClientId = signIn.clientId
    private val admin: RestClient = adminClient(signIn.issuerUrl, properties, jsonMapper)

    override fun ensureOrganization(
        slug: String,
        displayName: String,
    ) {
        if (organizationId(slug) != null) return
        val organization = OrganizationRepresentation(name = slug, alias = slug, description = displayName, enabled = true)
        admin
            .post()
            .uri("/organizations")
            .contentType(MediaType.APPLICATION_JSON)
            .body(organization)
            .retrieve()
            .onStatus(::isConflict) { _, _ -> }
            .toBodilessEntity()
        // A conflict means another run created it meanwhile, or another organization has the slug.
        checkNotNull(organizationId(slug)) { "Keycloak has an organization with the alias or name $slug that isn't this tenant's" }
    }

    override fun ensurePerson(
        email: String,
        displayName: String,
    ): String {
        val address = email.trim().lowercase()
        val subject = personWithEmail(address) ?: createPerson(address, displayName)
        if (!hasPassword(subject)) invite(subject)
        return subject
    }

    override fun addMember(
        slug: String,
        subject: String,
    ) {
        val organization = checkNotNull(organizationId(slug)) { "Keycloak has no organization for the tenant $slug" }
        admin
            .post()
            .uri("/organizations/{organization}/members", organization)
            .contentType(MediaType.APPLICATION_JSON)
            // The body is the user's ID as a JSON string.
            .body("\"$subject\"")
            .retrieve()
            .onStatus(::isConflict) { _, _ -> }
            .toBodilessEntity()
    }

    private fun organizationId(slug: String): String? =
        admin
            .get()
            .uri("/organizations?search={slug}&exact=true&briefRepresentation=true", slug)
            .retrieve()
            .body<List<OrganizationRepresentation>>()
            .orEmpty()
            .firstOrNull { it.alias == slug && it.name == slug }
            ?.id

    private fun personWithEmail(address: String): String? =
        admin
            .get()
            .uri("/users?email={email}&exact=true&briefRepresentation=true", address)
            .retrieve()
            .body<List<UserRepresentation>>()
            .orEmpty()
            .firstOrNull { it.email.equals(address, ignoreCase = true) }
            ?.id

    private fun createPerson(
        address: String,
        displayName: String,
    ): String {
        val person = UserRepresentation(username = address, email = address, firstName = displayName, enabled = true)
        val created =
            admin
                .post()
                .uri("/users")
                .contentType(MediaType.APPLICATION_JSON)
                .body(person)
                .retrieve()
                .onStatus(::isConflict) { _, _ -> }
                .toBodilessEntity()
        // The new account's ID ends its location. A conflict means another run created it meanwhile.
        return created.headers.location?.path?.substringAfterLast('/')
            ?: checkNotNull(personWithEmail(address)) { "Keycloak has another account with the username of a new person" }
    }

    private fun hasPassword(subject: String): Boolean =
        admin
            .get()
            .uri("/users/{subject}/credentials", subject)
            .retrieve()
            .body<List<CredentialRepresentation>>()
            .orEmpty()
            .any { it.type == PASSWORD }

    /** Emails the person a link to set their password. Their first sign-in then sets up an authenticator. */
    private fun invite(subject: String) {
        admin
            .put()
            .uri(
                "/users/{subject}/execute-actions-email?client_id={client}&lifespan={seconds}",
                subject,
                signInClientId,
                properties.invitationLifespan.toSeconds(),
            ).contentType(MediaType.APPLICATION_JSON)
            .body(listOf(UPDATE_PASSWORD))
            .retrieve()
            .toBodilessEntity()
    }

    // Keycloak's representations carry far more; only these fields are read or sent.
    @JsonIgnoreProperties(ignoreUnknown = true)
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private data class OrganizationRepresentation(
        val id: String? = null,
        val name: String? = null,
        val alias: String? = null,
        val description: String? = null,
        val enabled: Boolean? = null,
    )

    @JsonIgnoreProperties(ignoreUnknown = true)
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private data class UserRepresentation(
        val id: String? = null,
        val username: String? = null,
        val email: String? = null,
        val firstName: String? = null,
        val enabled: Boolean? = null,
    )

    @JsonIgnoreProperties(ignoreUnknown = true)
    private data class CredentialRepresentation(
        val type: String? = null,
    )

    private companion object {
        const val REGISTRATION_ID = "staff-directory"
        const val PASSWORD = "password"
        const val UPDATE_PASSWORD = "UPDATE_PASSWORD"

        /** Tokens for the service account belong to the server, whoever's request needs them. */
        val SERVER =
            AnonymousAuthenticationToken("labos-server", "labos-server", AuthorityUtils.createAuthorityList("ROLE_ANONYMOUS"))

        fun isConflict(status: HttpStatusCode): Boolean = status.isSameCodeAs(HttpStatus.CONFLICT)

        /** Calls the realm's Admin REST API with a client-credentials token, fetched again when it expires. */
        fun adminClient(
            issuer: String,
            properties: StaffDirectoryProperties,
            jsonMapper: JsonMapper,
        ): RestClient {
            val registration =
                ClientRegistration
                    .withRegistrationId(REGISTRATION_ID)
                    .clientId(properties.clientId)
                    .clientSecret(properties.clientSecret)
                    .clientAuthenticationMethod(ClientAuthenticationMethod.CLIENT_SECRET_BASIC)
                    .authorizationGrantType(AuthorizationGrantType.CLIENT_CREDENTIALS)
                    .tokenUri("$issuer/protocol/openid-connect/token")
                    .build()
            val registrations = InMemoryClientRegistrationRepository(registration)
            val tokens = InMemoryOAuth2AuthorizedClientService(registrations)
            val authorization =
                OAuth2ClientHttpRequestInterceptor(AuthorizedClientServiceOAuth2AuthorizedClientManager(registrations, tokens)).apply {
                    setClientRegistrationIdResolver { REGISTRATION_ID }
                    setPrincipalResolver { SERVER }
                    // A token Keycloak refuses is dropped, so the next call fetches a new one.
                    setAuthorizationFailureHandler(OAuth2ClientHttpRequestInterceptor.authorizationFailureHandler(tokens))
                }
            val http = HttpClient.newBuilder().connectTimeout(properties.connectTimeout).build()
            return RestClient
                .builder()
                .baseUrl(adminUrl(issuer))
                .requestFactory(JdkClientHttpRequestFactory(http).apply { setReadTimeout(properties.readTimeout) })
                .configureMessageConverters { it.registerDefaults().withJsonConverter(JacksonJsonHttpMessageConverter(jsonMapper)) }
                .requestInterceptor(authorization)
                .build()
        }

        /** `https://auth.example.in/realms/staff` has its Admin REST API at `https://auth.example.in/admin/realms/staff`. */
        fun adminUrl(issuer: String): URI {
            val marker = "/realms/"
            val at = issuer.lastIndexOf(marker)
            require(at >= 0) { "The staff realm's issuer $issuer isn't a Keycloak realm URL" }
            return URI.create(issuer.substring(0, at) + "/admin" + issuer.substring(at))
        }
    }
}
