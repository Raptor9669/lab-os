package com.labos.testkit.logging

import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.LoggerContext
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.classic.spi.ThrowableProxyUtil
import ch.qos.logback.core.AppenderBase
import com.labos.testkit.synthetic.Canaries
import org.slf4j.LoggerFactory
import java.util.concurrent.ConcurrentLinkedQueue

/** A canary value found in a log event. */
internal data class CanaryLeak(
    val canary: String,
    val logger: String,
)

/**
 * Looks for canary values in every log event: the message with its arguments, the MDC, key-value
 * pairs and any exception with its causes. It keeps only what it finds.
 */
internal class CanaryLogAppender : AppenderBase<ILoggingEvent>() {
    private val leaks = ConcurrentLinkedQueue<CanaryLeak>()

    override fun append(event: ILoggingEvent) {
        Canaries.findIn(textOf(event)).forEach { leaks += CanaryLeak(it, event.loggerName) }
    }

    /** The leaks found since the last call. */
    fun drain(): List<CanaryLeak> = generateSequence { leaks.poll() }.toList()

    private fun textOf(event: ILoggingEvent): String =
        buildString {
            appendLine(event.formattedMessage)
            event.mdcPropertyMap.values.forEach(::appendLine)
            event.keyValuePairs?.forEach { appendLine("${it.key}=${it.value}") }
            event.throwableProxy?.let { appendLine(ThrowableProxyUtil.asString(it)) }
        }

    companion object {
        private const val NAME = "labos-log-canary"

        /** The appender on Logback's root logger, attached on first use; null where Logback isn't in use. */
        fun attach(): CanaryLogAppender? {
            val context = LoggerFactory.getILoggerFactory() as? LoggerContext ?: return null
            val root = context.getLogger(Logger.ROOT_LOGGER_NAME)
            synchronized(root) {
                (root.getAppender(NAME) as? CanaryLogAppender)?.let { return it }
                return CanaryLogAppender().apply {
                    this.context = context
                    name = NAME
                    start()
                    root.addAppender(this)
                }
            }
        }
    }
}
