package com.labos.test

import com.labos.platform.StandardRole
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import org.springframework.http.HttpMethod
import org.springframework.http.MediaType
import org.springframework.mock.web.MockHttpServletResponse
import org.springframework.mock.web.MockMultipartFile
import org.springframework.stereotype.Component
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.AbstractMockHttpServletRequestBuilder
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request
import org.springframework.test.web.servlet.request.RequestPostProcessor
import tools.jackson.databind.json.JsonMapper
import tools.jackson.dataformat.yaml.YAMLMapper
import java.io.File
import java.util.UUID

/** A request that names one of a lab's records: the [ids] its path takes, in order, and its body, JSON or an uploaded [ByteArray]. */
class RecordRequest(
    vararg val ids: Any,
    val body: Any? = null,
)

/**
 * The probe of implementation guide §13.2: a record made in one lab isn't found by another. It reads
 * a module's operations from its contract, so an endpoint added without a request here fails.
 */
@Component
class TestIsolation(
    private val mvc: MockMvc,
    private val tenants: TestTenants,
    private val signIn: TestSignIn,
    private val json: JsonMapper,
) {
    /**
     * Sends every operation of [module] whose path names a record, by operationId, with one of
     * [owner]'s own records: someone holding every role in another lab gets 404, and in [owner]
     * anything else, which shows the record is there to be found. [notRecords] are the operations
     * whose path takes a value that is no lab's record.
     */
    fun check(
        module: String,
        owner: TestTenant,
        requests: Map<String, RecordRequest>,
        notRecords: Set<String> = emptySet(),
    ) {
        val operations = operationsOf(module)
        requests.keys + notRecords shouldContainExactlyInAnyOrder operations.keys
        val stranger = everyRole(tenants.create())
        val colleague = everyRole(owner)
        requests.forEach { (id, request) ->
            val operation = operations.getValue(id)
            withClue("$id, from another lab") {
                val refused = send(operation, request, stranger)
                refused.status shouldBe NOT_FOUND
                json.readTree(refused.contentAsString)["code"]?.asString() shouldBe "PLATFORM_NOT_FOUND"
            }
            withClue("$id, from the record's own lab") { send(operation, request, colleague).status shouldNotBe NOT_FOUND }
        }
    }

    private fun everyRole(tenant: TestTenant): RequestPostProcessor =
        signIn.asStaff(tenant, tenants.addStaff(tenant, *StandardRole.entries.toTypedArray()))

    private fun send(
        operation: Operation,
        request: RecordRequest,
        staff: RequestPostProcessor,
    ): MockHttpServletResponse {
        val builder: AbstractMockHttpServletRequestBuilder<*> =
            if (request.body is ByteArray) {
                multipart(operation.method, operation.path, *request.ids)
                    .file(MockMultipartFile("file", "file.png", MediaType.IMAGE_PNG_VALUE, request.body))
            } else {
                request(operation.method, operation.path, *request.ids).apply {
                    request.body?.let { contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(it)) }
                }
            }
        builder
            .with(staff)
            .with(csrfToken())
            .header("If-Match", "\"1\"")
            .header("Idempotency-Key", UUID.randomUUID())
        return mvc.perform(builder).andReturn().response
    }

    /** [module]'s operations whose path takes a parameter, by operationId. */
    private fun operationsOf(module: String): Map<String, Operation> {
        val root = checkNotNull(System.getProperty("labos.contracts.dir")) { "Run tests through Gradle" }
        val paths = YAMLMapper().readTree(File(root, "$module/$module.yaml"))["paths"]
        return paths
            .properties()
            .filter { (path, _) -> '{' in path }
            .flatMap { (path, item) ->
                METHODS.mapNotNull { method ->
                    item[method.name().lowercase()]?.let { it["operationId"].asString() to Operation(method, path) }
                }
            }.toMap()
    }

    private data class Operation(
        val method: HttpMethod,
        val path: String,
    )

    private companion object {
        const val NOT_FOUND = 404
        val METHODS = listOf(HttpMethod.GET, HttpMethod.PUT, HttpMethod.POST, HttpMethod.PATCH, HttpMethod.DELETE)
    }
}
