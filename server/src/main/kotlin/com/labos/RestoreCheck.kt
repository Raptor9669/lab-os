package com.labos

import com.labos.platform.internal.restore.RestoreCheckRunner
import org.springframework.boot.SpringApplication
import org.springframework.boot.WebApplicationType
import org.springframework.boot.builder.SpringApplicationBuilder
import kotlin.system.exitProcess

/**
 * Checks a restored database before it serves anyone (ADR-097). A restore drill runs it as a
 * one-off task, from the server image, with the server's own configuration:
 *
 * ```
 * java -cp labos-server.jar com.labos.RestoreCheck --labos.platform.restore-check.failed-at=2027-03-01T05:30:00Z
 * ```
 *
 * Locally, `./gradlew :server:checkLocalRestore` runs it against the database from `./dev up`.
 *
 * It starts the application without its web server, scheduled jobs or event republication, so
 * nothing is sent and nothing changes, prints the report, and exits 0 when the database passed.
 */
object RestoreCheck {
    @JvmStatic
    fun main(args: Array<String>) {
        val context =
            SpringApplicationBuilder(LabOsApplication::class.java)
                .profiles(RestoreCheckRunner.PROFILE)
                .web(WebApplicationType.NONE)
                .run(*args)
        exitProcess(SpringApplication.exit(context))
    }
}
