package com.labos

import com.labos.platform.NoPermissionRequired
import com.labos.platform.Requires
import com.labos.platform.internal.web.SharedDeviceCredential
import com.labos.test.IntegrationTest
import com.labos.testkit.Verifies
import io.kotest.matchers.collections.shouldBeEmpty
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.util.ClassUtils
import org.springframework.web.method.HandlerMethod
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping
import tools.jackson.databind.JsonNode
import tools.jackson.dataformat.yaml.YAMLMapper
import java.io.File

/**
 * Every operation in the staff API contract is implemented, and its controller method enforces the
 * permission the contract's `x-permission` names (implementation guide §7.1). `authenticated`
 * means any signed-in staff member, which a controller states with [NoPermissionRequired], and
 * `shared-device` an enrolled shared PC's cookie in place of a session, with [SharedDeviceCredential].
 */
@IntegrationTest
@Verifies("REQ-SEC-002")
class ContractPermissionsTest
    @Autowired
    constructor(
        @Qualifier("requestMappingHandlerMapping") private val mapping: RequestMappingHandlerMapping,
    ) {
        @Test
        fun `controllers implement every contract operation with the permission it declares`() {
            val operations = contractOperations()
            val handlers = generatedApiHandlers()
            val mismatches = mutableListOf<String>()

            operations.forEach { (operationId, permission) ->
                val handler = handlers[operationId]
                when {
                    handler == null -> {
                        mismatches += "$operationId is not implemented"
                    }

                    declaredPermission(handler) != permission -> {
                        mismatches += "$operationId declares ${declaredPermission(handler)}, but the contract says $permission"
                    }
                }
            }
            (handlers.keys - operations.keys).forEach { mismatches += "$it implements no operation in the contract" }

            mismatches.shouldBeEmpty()
        }

        private fun declaredPermission(handler: HandlerMethod): String? =
            handler.getMethodAnnotation(Requires::class.java)?.permission
                ?: AUTHENTICATED.takeIf { handler.hasMethodAnnotation(NoPermissionRequired::class.java) }
                ?: SHARED_DEVICE.takeIf { handler.hasMethodAnnotation(SharedDeviceCredential::class.java) }

        /** operationId to x-permission, for every operation in every module's contract. */
        private fun contractOperations(): Map<String, String?> {
            val root = File(checkNotNull(System.getProperty("labos.contracts.dir")) { "Run tests through Gradle" })
            val operations =
                root
                    .listFiles()
                    .orEmpty()
                    .map { it.resolve("${it.name}.yaml") }
                    .filter { it.isFile }
                    .flatMap { contract -> operationsIn(YAMLMapper().readTree(contract)) }
            val duplicates = operations.groupBy { it.first }.filterValues { it.size > 1 }.keys
            check(duplicates.isEmpty()) { "operationIds must be unique across modules: $duplicates" }
            return operations.toMap()
        }

        private fun operationsIn(contract: JsonNode): List<Pair<String, String?>> =
            contract["paths"].properties().flatMap { (_, pathItem) ->
                HTTP_METHODS.mapNotNull { method -> pathItem[method] }.map { operation ->
                    operation["operationId"].asString() to operation["x-permission"]?.asString()
                }
            }

        /** Controller methods that implement a generated contract interface, by method name (the operationId). */
        private fun generatedApiHandlers(): Map<String, HandlerMethod> =
            mapping.handlerMethods.values
                .filter { handler ->
                    ClassUtils.getAllInterfacesForClass(handler.beanType).any { api ->
                        GENERATED_API_PACKAGE.matches(api.packageName) && api.methods.any { it.name == handler.method.name }
                    }
                }.associateBy { it.method.name }

        private companion object {
            const val AUTHENTICATED = "authenticated"
            const val SHARED_DEVICE = "shared-device"
            val HTTP_METHODS = listOf("get", "put", "post", "delete", "patch")
            val GENERATED_API_PACKAGE = Regex("""^com\.labos\.[a-z]+\.internal\.web\.api$""")
        }
    }
