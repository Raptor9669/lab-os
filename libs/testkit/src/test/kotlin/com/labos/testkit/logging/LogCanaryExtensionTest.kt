package com.labos.testkit.logging

import com.labos.testkit.Verifies
import com.labos.testkit.synthetic.Canaries
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import org.junit.jupiter.api.Test
import org.slf4j.LoggerFactory
import org.slf4j.MDC
import java.util.UUID

@Verifies("REQ-SEC-001")
class LogCanaryExtensionTest {
    private val log = LoggerFactory.getLogger("com.labos.example")
    private val appender = checkNotNull(CanaryLogAppender.attach()) { "Logback is the backend in tests" }

    @Test
    fun `a canary is caught in the message, its arguments, the MDC, key-value pairs or an exception`() {
        log.info("Registered Ojasvini")
        log.info("Registered {}", Canaries.MOTHER.devanagari.full)
        MDC.putCloseable("patient", "kanaryavanshi").use { log.info("Registered a patient") }
        log.atInfo().addKeyValue("mobile", "+91 60000-00917").log("Sent a message")
        log.warn("Failed", IllegalStateException("Outer", IllegalArgumentException("Bad email ${Canaries.EMAIL}")))

        appender.drain().map { it.canary }.distinct() shouldContainExactlyInAnyOrder
            listOf("Ojasvini", "ओजस्विनी", "कनार्यवंशी", "Kanaryavanshi", Canaries.MOBILE, Canaries.EMAIL)
    }

    @Test
    fun `IDs and ordinary messages pass`() {
        log.info("Registered patient {} for tenant {}", UUID.randomUUID(), UUID.randomUUID())

        appender.drain().shouldBeEmpty()
    }

    @Test
    fun `a test that leaked fails, naming the canary and the logger`() {
        val extension = LogCanaryExtension()
        log.info("Registered {}", Canaries.SON.latin.full)

        val failure = shouldThrow<AssertionError> { extension.afterEach(NO_CONTEXT) }

        failure.message shouldContain "'Tejomay' in a log event from com.labos.example"
        appender.drain().shouldBeEmpty()
        extension.afterEach(NO_CONTEXT) shouldBe Unit
    }

    private companion object {
        /** The extension never reads its context. */
        val NO_CONTEXT = io.mockk.mockk<org.junit.jupiter.api.extension.ExtensionContext>()
    }
}
