package com.labos.platform.internal.events

import com.github.kagkarlsson.scheduler.task.helper.RecurringTask
import com.github.kagkarlsson.scheduler.task.helper.Tasks
import com.github.kagkarlsson.scheduler.task.schedule.Schedules
import org.slf4j.LoggerFactory
import org.springframework.boot.context.properties.ConfigurationProperties
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.modulith.events.AbandonPolicy
import org.springframework.modulith.events.AbandonedEventPublications
import org.springframework.modulith.events.FailedEventPublications
import org.springframework.modulith.events.ResubmissionOptions
import org.springframework.modulith.events.core.EventPublicationRegistry
import org.springframework.stereotype.Component
import java.time.Clock
import java.time.Duration

/** When an event a listener didn't finish is delivered again, under `labos.platform.events`. */
@ConfigurationProperties("labos.platform.events")
data class EventRetryProperties(
    /** How often unfinished deliveries are looked for. */
    val retryInterval: Duration = DEFAULT_RETRY_INTERVAL,
    /** How long after an event was published its failed deliveries are first tried again. */
    val retryAfter: Duration = DEFAULT_RETRY_AFTER,
    /** How long a delivery may be under way before it counts as failed: its server stopped, or its listener hung. */
    val staleAfter: Duration = DEFAULT_STALE_AFTER,
    /** How long after it was published an event is no longer retried, and is reported instead. */
    val giveUpAfter: Duration = DEFAULT_GIVE_UP_AFTER,
) {
    init {
        require(!retryInterval.isNegative && !retryInterval.isZero) { "retry-interval must be positive" }
        require(!retryAfter.isNegative) { "retry-after can't be negative" }
        require(!staleAfter.isNegative && !staleAfter.isZero) { "stale-after must be positive" }
        require(giveUpAfter > retryAfter && giveUpAfter > staleAfter) { "give-up-after must be longer than retry-after and stale-after" }
    }

    private companion object {
        val DEFAULT_RETRY_INTERVAL: Duration = Duration.ofMinutes(1)
        val DEFAULT_RETRY_AFTER: Duration = Duration.ofMinutes(1)
        val DEFAULT_STALE_AFTER: Duration = Duration.ofMinutes(10)
        val DEFAULT_GIVE_UP_AFTER: Duration = Duration.ofHours(24)
    }
}

/**
 * Delivers again the events a listener didn't finish (implementation guide §5.4): one whose
 * listener threw, or one still under way when its server stopped. Without it they would wait for
 * the next restart, and the lab with them: a sample accepted but never on the worklist, a payment
 * received but never applied. Listeners are idempotent, so delivering an event twice is safe.
 *
 * An event still undelivered a day after it was published is abandoned: retrying a listener that
 * fails every time helps nobody and holds up the events behind it. Abandoned deliveries stay in
 * the publication table, and every run logs how many there are as an error, for a person to act on in the
 * ops console, where [UndeliveredEvents] lists them (ADR-150).
 */
@Component
internal class EventRetries(
    private val registry: EventPublicationRegistry,
    private val failed: FailedEventPublications,
    private val abandoned: AbandonedEventPublications,
    private val properties: EventRetryProperties,
    private val clock: Clock,
) {
    fun retry() {
        val tooOld = clock.instant() - properties.giveUpAfter
        registry.markStalePublicationsFailed { properties.staleAfter }
        failed.applyAbandonPolicy { publication ->
            if (publication.publicationDate.isBefore(tooOld)) AbandonPolicy.Decision.ABANDON else AbandonPolicy.Decision.DEFAULT
        }
        failed.resubmit(ResubmissionOptions.defaults().withMinAge(properties.retryAfter))
        val givenUp = abandoned.findAll().size
        if (givenUp > 0) {
            log.error("{} event deliveries were abandoned, unfinished {} after publication", givenUp, properties.giveUpAfter)
        }
    }

    companion object {
        const val TASK_NAME = "platform.event-retries"
        private val log = LoggerFactory.getLogger(EventRetries::class.java)
    }
}

@Configuration(proxyBeanMethods = false)
internal class EventRetryConfiguration {
    @Bean
    fun eventRetryTask(
        retries: EventRetries,
        properties: EventRetryProperties,
    ): RecurringTask<Void> =
        Tasks
            .recurring(EventRetries.TASK_NAME, Schedules.fixedDelay(properties.retryInterval))
            .execute { _, _ -> retries.retry() }
}
