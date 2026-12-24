package com.labos.platform.internal.retention

import com.github.kagkarlsson.scheduler.task.helper.RecurringTask
import com.github.kagkarlsson.scheduler.task.helper.Tasks
import com.github.kagkarlsson.scheduler.task.schedule.Schedules
import com.labos.platform.AuditEntry
import com.labos.platform.AuditLog
import com.labos.platform.FileStore
import com.labos.platform.HeldPatients
import com.labos.platform.IST
import com.labos.platform.Ids
import com.labos.platform.KeptReports
import com.labos.platform.Purpose
import com.labos.platform.RetainedRecord
import com.labos.platform.RetentionSchedule
import com.labos.platform.RetentionSource
import com.labos.platform.internal.db.LegalHoldRepository
import com.labos.platform.internal.db.RetentionRunRepository
import com.labos.platform.internal.jobs.TenantJobs
import com.labos.platform.nowMicros
import org.slf4j.LoggerFactory
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.stereotype.Component
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.time.Clock
import java.time.Instant
import java.time.LocalTime
import java.util.UUID

/**
 * Applies the retention schedule to the current lab's records (ADR-115, plan §4.7). A run counts
 * the records past their period and those a legal hold keeps. It deletes the rest only when the
 * deployment allows it and the schedule's entry is confirmed.
 *
 * Each batch is its own transaction, so a failure leaves whole records, and the next run goes on.
 */
@Component
internal class RetentionEngine(
    private val sources: List<RetentionSource>,
    private val schedule: RetentionSchedule,
    private val holds: LegalHoldRepository,
    private val runs: RetentionRunRepository,
    private val patients: HeldPatients,
    private val reports: KeptReports,
    private val files: FileStore,
    private val auditLog: AuditLog,
    private val properties: RetentionProperties,
    private val clock: Clock,
    transactionManager: PlatformTransactionManager,
) {
    private val transactions = TransactionTemplate(transactionManager)

    init {
        val repeated = sources.groupBy { it.kind }.filterValues { it.size > 1 }.keys
        check(repeated.isEmpty()) { "More than one module applies retention to $repeated" }
        // Fails at start-up, not at night, when the schedule gives a source no fixed period.
        sources.forEach { schedule.keptFor(it.scheduleKey) }
    }

    fun run(): RetentionRun {
        val startedAt = clock.nowMicros()
        val kinds = sources.sortedBy { it.kind }.mapNotNull { source -> apply(source, startedAt) }
        val run = RetentionRun(Ids.new(), startedAt, clock.nowMicros(), properties.delete, kinds)
        transactions.executeWithoutResult { runs.insert(run) }
        return run
    }

    /** One kind's failure is logged and never stops the others; the run then has no counts for it. */
    private fun apply(
        source: RetentionSource,
        now: Instant,
    ): RetentionRun.Kind? =
        try {
            val confirmed = checkNotNull(schedule.entry(source.scheduleKey)).confirmed
            val before = now.atZone(IST).minus(schedule.keptFor(source.scheduleKey)).toInstant()
            var counts = Batch(last = null, seen = 0, pastPeriod = 0, held = 0, deleted = 0)
            do {
                val batch =
                    checkNotNull(transactions.execute { batch(source, before, counts.last, properties.delete && confirmed) })
                counts =
                    Batch(
                        last = batch.last,
                        seen = counts.seen + batch.seen,
                        pastPeriod = counts.pastPeriod + batch.pastPeriod,
                        held = counts.held + batch.held,
                        deleted = counts.deleted + batch.deleted,
                    )
            } while (batch.seen == properties.batchSize)
            RetentionRun.Kind(source.kind, source.scheduleKey, confirmed, counts.pastPeriod, counts.held, counts.deleted)
        } catch (exception: Exception) {
            log.error("Retention failed for {}", source.kind, exception)
            null
        }

    private fun batch(
        source: RetentionSource,
        before: Instant,
        after: UUID?,
        deleting: Boolean,
    ): Batch {
        holds.lock()
        val seen = source.pastPeriod(before, after, properties.batchSize)
        val records = withoutReport(seen)
        val inForce = holds.inForce()
        val heldPatients = if (inForce.patients.isEmpty()) emptySet() else patients.recordsOf(inForce.patients) + inForce.patients
        val (held, free) = records.partition { source.scheduleKey in inForce.scheduleKeys || it.patientId in heldPatients }
        val deleted = if (deleting) free.map { it.id }.toSet() else emptySet()
        if (deleted.isNotEmpty()) {
            val named = runs.asRetentionRole { source.delete(deleted) }
            deleted.forEach { auditLog.record(AuditEntry("platform.retention.deleted", source.kind, it, Purpose.STATUTORY)) }
            // Before the commit: if it fails, the records are still there and the next run removes
            // both. The other way round, a failure would leave a file nothing names.
            named.forEach(files::delete)
        }
        return Batch(seen.lastOrNull()?.id, seen.size, records.size, held.size, deleted.size)
    }

    /** [records] less the evidence behind a report the lab still keeps, whose period ends with the report's. */
    private fun withoutReport(records: List<RetainedRecord>): List<RetainedRecord> {
        val visits = records.mapNotNull { it.evidenceForVisit }.toSet()
        if (visits.isEmpty()) return records
        val reported = reports.visitsWithReports(visits)
        return records.filterNot { it.evidenceForVisit in reported }
    }

    private data class Batch(
        val last: UUID?,
        val seen: Int,
        val pastPeriod: Int,
        val held: Int,
        val deleted: Int,
    )

    private companion object {
        val log = LoggerFactory.getLogger(RetentionEngine::class.java)
    }
}

@Configuration(proxyBeanMethods = false)
internal class RetentionEngineConfiguration {
    /** Every night, for every lab, when its counters are closed. */
    @Bean
    fun retentionTask(
        tenantJobs: TenantJobs,
        engine: RetentionEngine,
    ): RecurringTask<Void> =
        Tasks
            .recurring(TASK_NAME, Schedules.daily(IST, RUN_TIME))
            .execute { _, _ -> tenantJobs.forEachTenant(TASK_NAME) { engine.run() } }

    private companion object {
        const val TASK_NAME = "platform.retention"
        val RUN_TIME: LocalTime = LocalTime.of(3, 0)
    }
}
