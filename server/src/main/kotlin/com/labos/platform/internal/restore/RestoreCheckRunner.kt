package com.labos.platform.internal.restore

import org.slf4j.LoggerFactory
import org.springframework.boot.ApplicationArguments
import org.springframework.boot.ApplicationRunner
import org.springframework.boot.ExitCodeGenerator
import org.springframework.context.annotation.Profile
import org.springframework.stereotype.Component
import tools.jackson.databind.SerializationFeature
import tools.jackson.databind.json.JsonMapper

/**
 * Runs the restore check once, when the server starts in its profile (`com.labos.RestoreCheck`),
 * prints the report, and gives the process's exit code: 0 when the restored database passed.
 */
@Component
@Profile(RestoreCheckRunner.PROFILE)
internal class RestoreCheckRunner(
    private val checks: RestoreChecks,
    mapper: JsonMapper,
) : ApplicationRunner,
    ExitCodeGenerator {
    private val writer = mapper.rebuild().enable(SerializationFeature.INDENT_OUTPUT).build().writer()

    @Volatile
    private var exitCode = FAILED

    override fun run(args: ApplicationArguments) {
        val report = checks.check()
        // The report is the drill's evidence: on standard output, whatever the logs' format.
        println(writer.writeValueAsString(report.toView()))
        exitCode = if (report.passed) PASSED else FAILED
        log.info("Restore check {}", if (report.passed) "passed" else "failed")
    }

    override fun getExitCode(): Int = exitCode

    companion object {
        const val PROFILE = "restore-check"
        private const val PASSED = 0
        private const val FAILED = 1
        private val log = LoggerFactory.getLogger(RestoreCheckRunner::class.java)

        private fun RestoreCheckReport.toView(): Map<String, Any?> =
            linkedMapOf(
                "passed" to passed,
                "checkedAt" to checkedAt.toString(),
                "recoveryPoint" to recoveryPoint?.toString(),
                "failedAt" to failedAt?.toString(),
                "dataLoss" to dataLoss?.toString(),
                "dataLossLimit" to dataLossLimit.toString(),
                "dataLossWithinLimit" to dataLossWithinLimit,
                "tablesWithoutIsolation" to tablesWithoutIsolation,
                "tablesOwnedByApplication" to tablesOwnedByApplication,
                "tenants" to
                    tenants.map { tenant ->
                        linkedMapOf(
                            "tenantId" to tenant.tenantId.value.toString(),
                            "valid" to tenant.valid,
                            "eventsChecked" to tenant.eventsChecked,
                            "anchorsChecked" to tenant.anchorsChecked,
                            "unsealedEvents" to tenant.unsealedEvents,
                            "newestEventAt" to tenant.newestEventAt?.toString(),
                            "problems" to tenant.problems,
                        )
                    },
            )
    }
}
