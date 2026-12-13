package com.labos.testkit

import org.junit.platform.engine.TestExecutionResult
import org.junit.platform.engine.support.descriptor.MethodSource
import org.junit.platform.launcher.TestExecutionListener
import org.junit.platform.launcher.TestIdentifier
import org.junit.platform.launcher.TestPlan
import tools.jackson.databind.json.JsonMapper
import tools.jackson.module.kotlin.kotlinModule
import java.nio.file.Files
import java.nio.file.Path
import java.util.UUID
import java.util.concurrent.ConcurrentLinkedQueue

/** One tagged test's outcome, as the validation report reads it. */
data class RequirementResult(
    val requirement: String,
    val test: String,
    val status: Status,
) {
    enum class Status { PASSED, FAILED, ABORTED }
}

/**
 * Records the outcome of every test tagged with [Verifies] (implementation guide §13.1).
 *
 * Registered through `META-INF/services`, so it runs in every test JVM that has the testkit on its
 * classpath. It writes one JSON file per test run into the folder named by the
 * `labos.requirements.dir` system property, which the Gradle conventions set.
 */
class RequirementResultsListener : TestExecutionListener {
    private val results = ConcurrentLinkedQueue<RequirementResult>()

    override fun executionFinished(
        testIdentifier: TestIdentifier,
        testExecutionResult: TestExecutionResult,
    ) {
        if (!testIdentifier.isTest) return
        val source = testIdentifier.source.orElse(null) as? MethodSource ?: return
        val requirements = requirementsOf(source)
        if (requirements.isEmpty()) return
        val status =
            when (testExecutionResult.status) {
                TestExecutionResult.Status.SUCCESSFUL -> RequirementResult.Status.PASSED
                TestExecutionResult.Status.FAILED -> RequirementResult.Status.FAILED
                TestExecutionResult.Status.ABORTED -> RequirementResult.Status.ABORTED
            }
        val test = testName(source, testIdentifier.displayName)
        requirements.forEach { results += RequirementResult(it, test, status) }
    }

    /** `Class#method`, plus the display name when it says more, as for one parameterized invocation. */
    private fun testName(
        source: MethodSource,
        displayName: String,
    ): String {
        val method = "${source.className}#${source.methodName}"
        return if (displayName == "${source.methodName}()") method else "$method [$displayName]"
    }

    override fun testPlanExecutionFinished(testPlan: TestPlan) {
        val directory = System.getProperty(RESULTS_DIRECTORY_PROPERTY) ?: return
        if (results.isEmpty()) return
        val folder = Files.createDirectories(Path.of(directory))
        mapper.writeValue(folder.resolve("requirements-${UUID.randomUUID()}.json").toFile(), results.toList())
        results.clear()
    }

    private fun requirementsOf(source: MethodSource): Set<String> {
        val method = runCatching { source.javaMethod }.getOrNull() ?: return emptySet()
        val onMethod = method.getAnnotation(Verifies::class.java)?.value?.toList().orEmpty()
        val onClass = method.declaringClass.getAnnotation(Verifies::class.java)?.value?.toList().orEmpty()
        return (onMethod + onClass).toSortedSet()
    }

    companion object {
        const val RESULTS_DIRECTORY_PROPERTY = "labos.requirements.dir"
        private val mapper = JsonMapper.builder().addModule(kotlinModule()).build()
    }
}
