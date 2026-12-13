package com.labos.platform.internal.keycloak

import com.labos.platform.internal.security.SignInProperties
import com.labos.testkit.Verifies
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import org.awaitility.Awaitility.await
import org.junit.jupiter.api.Test
import org.testcontainers.containers.GenericContainer
import org.testcontainers.containers.Network
import org.testcontainers.containers.wait.strategy.Wait
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import org.testcontainers.utility.DockerImageName
import org.testcontainers.utility.MountableFile
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import tools.jackson.module.kotlin.KotlinModule
import java.net.URI
import java.net.URLEncoder
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.util.UUID

/**
 * The directory against a real Keycloak, with the realm developers use and the server's own
 * service account, so its roles are proved enough. Keycloak's email goes to a real Mailpit.
 */
@Testcontainers
@Verifies("REQ-PLAT-014")
class KeycloakStaffDirectoryTest {
    private val directory =
        KeycloakStaffDirectory(
            SignInProperties(URI.create("${keycloakUrl()}/realms/staff"), "labos-staff-web", LOCAL_SECRET),
            StaffDirectoryProperties("labos-server", LOCAL_SECRET),
            JSON,
        )

    @Test
    fun `a lab's organization is created once, named and aliased by its slug`() {
        val slug = uniqueSlug()

        directory.ensureOrganization(slug, "Sharma Pathology")
        directory.ensureOrganization(slug, "Sharma Pathology")

        val found = admin("/organizations?search=$slug&exact=true")
        found shouldHaveSize 1
        found[0]["alias"].asString() shouldBe slug
        found[0]["description"].asString() shouldBe "Sharma Pathology"
    }

    @Test
    fun `a new person gets one account, with their whole name, and an email to set a password`() {
        val email = "kavya-${UUID.randomUUID()}@labs.example"

        val subject = directory.ensurePerson(email, "Kavya")

        val account = admin("/users/$subject")
        account["username"].asString() shouldBe email
        account["firstName"].asString() shouldBe "Kavya"
        account.has("lastName") shouldBe false
        await().atMost(MAIL_DELIVERY).until { emailsTo(email).isNotEmpty() }
        directory.ensurePerson(email.uppercase(), "Kavya") shouldBe subject
    }

    @Test
    fun `someone who has a password is found by email and never invited again`() {
        directory.ensurePerson("desk@demo-diagnostics.example", "Deepak Desk") shouldBe DESK

        Thread.sleep(MAIL_DELIVERY.toMillis())
        emailsTo("desk@demo-diagnostics.example").shouldBeEmpty()
    }

    @Test
    fun `a person becomes a member of the lab once, however often they are added`() {
        val slug = uniqueSlug()
        directory.ensureOrganization(slug, "Sharma Pathology")

        directory.addMember(slug, DESK)
        directory.addMember(slug, DESK)

        val organization = admin("/organizations?search=$slug&exact=true")[0]["id"].asString()
        admin("/organizations/$organization/members").toList().map { it["id"].asString() } shouldBe listOf(DESK)
    }

    @Test
    fun `nobody joins a lab that has no organization`() {
        shouldThrow<IllegalStateException> { directory.addMember(uniqueSlug(), DESK) }
    }

    private fun uniqueSlug() = "lab-${UUID.randomUUID().toString().take(SLUG_SUFFIX)}"

    /** Reads Keycloak as its master admin, independently of the directory under test. */
    private fun admin(path: String): JsonNode {
        val token =
            post(
                "${keycloakUrl()}/realms/master/protocol/openid-connect/token",
                "grant_type=password&client_id=admin-cli&username=$ADMIN&password=$ADMIN",
            )["access_token"].asString()
        return get("${keycloakUrl()}/admin/realms/staff$path", token)
    }

    private fun emailsTo(address: String): List<JsonNode> {
        val query = URLEncoder.encode("to:\"$address\"", Charsets.UTF_8)
        val url = "http://${mailpit.host}:${mailpit.getMappedPort(MAILPIT_API_PORT)}/api/v1/search?query=$query"
        return get(url, token = null)["messages"].toList()
    }

    private fun get(
        url: String,
        token: String?,
    ): JsonNode {
        val request = HttpRequest.newBuilder(URI.create(url)).GET()
        token?.let { request.header("Authorization", "Bearer $it") }
        return send(request.build())
    }

    private fun post(
        url: String,
        form: String,
    ): JsonNode =
        send(
            HttpRequest
                .newBuilder(URI.create(url))
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(form))
                .build(),
        )

    private fun send(request: HttpRequest): JsonNode {
        val response = HTTP.send(request, HttpResponse.BodyHandlers.ofString())
        check(response.statusCode() == HTTP_OK) { "${request.method()} ${request.uri().path} answered ${response.statusCode()}" }
        return JSON.readTree(response.body())
    }

    companion object {
        /** The fixed ID of the demo realm's `desk`, who has a password. */
        private const val DESK = "3f6d2a7e-1c4b-4e8a-9b2d-5a7c1e3f9d02"
        private const val LOCAL_SECRET = "local-development-only"
        private const val ADMIN = "admin"
        private const val KEYCLOAK_PORT = 8080
        private const val KEYCLOAK_MANAGEMENT_PORT = 9000
        private const val MAILPIT_API_PORT = 8025
        private const val HTTP_OK = 200
        private const val SLUG_SUFFIX = 12
        private val MAIL_DELIVERY: Duration = Duration.ofSeconds(3)
        private val STARTUP: Duration = Duration.ofMinutes(3)
        private val HTTP: HttpClient = HttpClient.newHttpClient()
        private val JSON: JsonMapper = JsonMapper.builder().addModule(KotlinModule.Builder().build()).build()
        private val network: Network = Network.newNetwork()

        @Container
        @JvmStatic
        val mailpit: GenericContainer<*> =
            GenericContainer(DockerImageName.parse(requiredProperty("labos.mailpit.image")))
                .withNetwork(network)
                .withNetworkAliases("mailpit")
                .withExposedPorts(MAILPIT_API_PORT)
                .waitingFor(Wait.forHttp("/livez").forPort(MAILPIT_API_PORT))

        @Container
        @JvmStatic
        val keycloak: GenericContainer<*> =
            GenericContainer(DockerImageName.parse(requiredProperty("labos.keycloak.image")))
                .withNetwork(network)
                .dependsOn(mailpit)
                .withCommand("start-dev", "--import-realm")
                .withEnv(
                    mapOf("KC_BOOTSTRAP_ADMIN_USERNAME" to ADMIN, "KC_BOOTSTRAP_ADMIN_PASSWORD" to ADMIN, "KC_HEALTH_ENABLED" to "true"),
                )
                .withCopyFileToContainer(
                    MountableFile.forHostPath(requiredProperty("labos.keycloak.realm")),
                    "/opt/keycloak/data/import/staff-realm.json",
                ).withExposedPorts(KEYCLOAK_PORT, KEYCLOAK_MANAGEMENT_PORT)
                .waitingFor(Wait.forHttp("/health/ready").forPort(KEYCLOAK_MANAGEMENT_PORT).withStartupTimeout(STARTUP))

        private fun keycloakUrl() = "http://${keycloak.host}:${keycloak.getMappedPort(KEYCLOAK_PORT)}"

        private fun requiredProperty(name: String): String =
            System.getProperty(name) ?: error("System property $name is missing; run tests through Gradle")
    }
}
