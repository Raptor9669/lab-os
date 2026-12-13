package com.labos.testkit.logging

import org.junit.jupiter.api.extension.AfterEachCallback
import org.junit.jupiter.api.extension.BeforeEachCallback
import org.junit.jupiter.api.extension.ExtensionContext

/**
 * Fails any test during which a canary value from the synthetic data reached a log (implementation
 * guide §8.6). It reads each event as the code wrote it, before masking: the mask is only a safety
 * net, and code logs IDs, never values.
 *
 * Every test runs it through JUnit's extension auto-detection, which the Gradle conventions switch
 * on. Where Logback isn't the logging backend it does nothing.
 */
class LogCanaryExtension :
    BeforeEachCallback,
    AfterEachCallback {
    override fun beforeEach(context: ExtensionContext) {
        // Attached before every test, because starting a Spring context resets Logback's appenders.
        CanaryLogAppender.attach()?.drain()
    }

    override fun afterEach(context: ExtensionContext) {
        val leaks = CanaryLogAppender.attach()?.drain().orEmpty()
        if (leaks.isEmpty()) return
        val found = leaks.distinct().joinToString("\n") { "  '${it.canary}' in a log event from ${it.logger}" }
        throw AssertionError("Synthetic personal data reached the logs; log IDs, never values (guide §8.6):\n$found")
    }
}
