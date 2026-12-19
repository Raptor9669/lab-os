package com.labos.test.probe

import com.labos.platform.AuditEntry
import com.labos.platform.AuditLog
import com.labos.platform.BusinessRuleViolation
import com.labos.platform.Idempotency
import com.labos.platform.IdempotentResponse
import com.labos.platform.Ids
import com.labos.platform.NoPermissionRequired
import com.labos.platform.PermissionDefinition
import com.labos.platform.PermissionSet
import com.labos.platform.Purpose
import com.labos.platform.Requires
import com.labos.platform.StandardRole
import com.labos.platform.execute
import jakarta.validation.Valid
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Size
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import java.net.URI
import java.util.UUID

/**
 * A test-only module, "probe", that exercises the platform's web layer the way a real module
 * would: permissions, problems, validation and idempotent creation.
 */
@RestController
@RequestMapping("/api/v1/probe")
class ProbeController(
    private val idempotency: Idempotency,
    private val auditLog: AuditLog,
) {
    @Requires("probe.record.view")
    @GetMapping("/records/{id}")
    fun view(
        @PathVariable id: UUID,
    ): ProbeRecord = ProbeRecord(id, "Sample record")

    @Requires("probe.record.validate")
    @PostMapping("/records/{id}/validation")
    fun validate(
        @PathVariable id: UUID,
    ): ProbeRecord = ProbeRecord(id, "Sample record")

    @Requires("probe.record.create")
    @PostMapping("/records")
    fun create(
        @RequestHeader("Idempotency-Key") key: UUID,
        @Valid @RequestBody input: ProbeInput,
    ): ResponseEntity<ProbeRecord> =
        idempotency
            .execute(key, "probe.record.create", input) {
                if (input.name == REFUSED_NAME) throw BusinessRuleViolation("PROBE_NAME_REFUSED", "This name is refused")
                val record = ProbeRecord(Ids.new(), input.name)
                auditLog.record(AuditEntry("probe.record.created", "probe.record", record.id, Purpose.CARE))
                IdempotentResponse.created(record)
            }.toResponseEntity { record -> location(URI.create("/api/v1/probe/records/${record.id}")) }

    @NoPermissionRequired("Test endpoint")
    @PostMapping("/inputs")
    fun echo(
        @Valid @RequestBody input: ProbeInput,
    ): ProbeInput = input

    @NoPermissionRequired("Test endpoint")
    @GetMapping("/rule-violation")
    fun ruleViolation(): ProbeRecord = throw BusinessRuleViolation("PROBE_RULE_BROKEN", "A probe rule was broken")

    @NoPermissionRequired("Test endpoint")
    @GetMapping("/failure")
    fun failure(): ProbeRecord = error("Internal detail that must never reach the client")

    @GetMapping("/undeclared")
    fun undeclared(): ProbeRecord = ProbeRecord(Ids.new(), "Sample record")

    companion object {
        const val REFUSED_NAME = "Refused"
    }
}

data class ProbeInput(
    @field:NotBlank val name: String,
    @field:Size(max = 10) val code: String? = null,
)

data class ProbeRecord(
    val id: UUID,
    val name: String,
)

@Configuration(proxyBeanMethods = false)
class ProbePermissions {
    @Bean
    fun probePermissionSet(): PermissionSet =
        PermissionSet(
            "probe",
            listOf(
                PermissionDefinition(
                    "probe.record.view",
                    setOf(Purpose.CARE),
                    setOf(StandardRole.FRONT_DESK, StandardRole.TECHNOLOGIST),
                    support = true,
                ),
                PermissionDefinition("probe.record.validate", setOf(Purpose.CARE), setOf(StandardRole.TECHNOLOGIST)),
                PermissionDefinition("probe.record.create", setOf(Purpose.CARE), setOf(StandardRole.FRONT_DESK)),
                PermissionDefinition("probe.record.export", setOf(Purpose.STATUTORY), setOf(StandardRole.LAB_ADMIN)),
                PermissionDefinition("probe.record.answer", setOf(Purpose.STATUTORY), emptySet(), patients = true),
            ),
        )
}
