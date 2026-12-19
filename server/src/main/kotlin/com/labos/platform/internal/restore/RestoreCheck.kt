package com.labos.platform.internal.restore

import com.labos.platform.Actor
import com.labos.platform.ActorContext
import com.labos.platform.TenantContext
import com.labos.platform.TenantId
import com.labos.platform.internal.audit.AuditChainVerifier
import com.labos.platform.internal.db.TenantRepository
import org.jooq.DSLContext
import org.springframework.boot.context.properties.ConfigurationProperties
import org.springframework.stereotype.Service
import java.time.Clock
import java.time.Duration
import java.time.Instant

/**
 * What a restore drill asks for (ADR-097). [failedAt] is when the drill's failure was declared:
 * the last moment whose data should have survived. Without it, the check verifies the data but
 * can't say how much was lost.
 */
@ConfigurationProperties("labos.platform.restore-check")
data class RestoreCheckProperties(
    val failedAt: Instant? = null,
    /** The most data a restore may lose: the recovery point objective (plan §6.6). */
    val dataLossLimit: Duration = Duration.ofMinutes(DEFAULT_DATA_LOSS_LIMIT_MINUTES),
) {
    private companion object {
        const val DEFAULT_DATA_LOSS_LIMIT_MINUTES = 5L
    }
}

/** One tenant's audit chain in a restored database. Problems name sequence numbers, never content. */
data class TenantRestoreCheck(
    val tenantId: TenantId,
    val eventsChecked: Long,
    val anchorsChecked: Int,
    val unsealedEvents: Long,
    val newestEventAt: Instant?,
    val problems: List<String>,
) {
    val valid: Boolean get() = problems.isEmpty()
}

/**
 * The verdict on a restored database. It holds IDs, counts, times and table names only, so it can
 * be kept with the drill's record.
 */
data class RestoreCheckReport(
    val checkedAt: Instant,
    val tenants: List<TenantRestoreCheck>,
    /** Tables with a tenant_id column but without row-level security and the tenant_isolation policy. */
    val tablesWithoutIsolation: List<String>,
    /** Tables the application role owns, to which row-level security would not apply. */
    val tablesOwnedByApplication: List<String>,
    /** The newest audit event in any tenant: the moment the restored data reaches. */
    val recoveryPoint: Instant?,
    val failedAt: Instant?,
    val dataLoss: Duration?,
    val dataLossLimit: Duration,
) {
    val dataLossWithinLimit: Boolean? get() = dataLoss?.let { it <= dataLossLimit }

    val passed: Boolean
        get() =
            tenants.all { it.valid } &&
                tablesWithoutIsolation.isEmpty() &&
                tablesOwnedByApplication.isEmpty() &&
                dataLossWithinLimit != false

    companion object {
        /**
         * How much was lost: from the newest data restored to the declared failure, never negative.
         * A database with no events at all lost everything since [failedAt] can't be measured: null.
         */
        fun dataLoss(
            recoveryPoint: Instant?,
            failedAt: Instant?,
        ): Duration? =
            if (recoveryPoint == null || failedAt == null) {
                null
            } else {
                Duration.between(recoveryPoint, failedAt).takeUnless { it.isNegative } ?: Duration.ZERO
            }
    }
}

/**
 * Checks a restored database before it serves anyone (ADR-097): every tenant's audit chain
 * verifies, against the anchors in write-once storage that no restore brings back; tenant tables
 * keep their isolation; and the newest data restored is measured against the declared failure.
 *
 * It only reads, and records no audit event of its own: the database it checks is evidence.
 */
@Service
internal class RestoreChecks(
    private val tenants: TenantRepository,
    private val verifier: AuditChainVerifier,
    private val dsl: DSLContext,
    private val properties: RestoreCheckProperties,
    private val clock: Clock,
) {
    /** Checks [tenantIds], every tenant with data unless told otherwise, and the schema. */
    fun check(tenantIds: List<TenantId> = tenants.idsWithData()): RestoreCheckReport {
        val checkedAt = clock.instant()
        val results = tenantIds.map(::checkTenant)
        val recoveryPoint = results.mapNotNull { it.newestEventAt }.maxOrNull()
        return RestoreCheckReport(
            checkedAt = checkedAt,
            tenants = results,
            tablesWithoutIsolation = tablesWithoutIsolation(),
            tablesOwnedByApplication = tablesOwnedByApplication(),
            recoveryPoint = recoveryPoint,
            failedAt = properties.failedAt,
            dataLoss = RestoreCheckReport.dataLoss(recoveryPoint, properties.failedAt),
            dataLossLimit = properties.dataLossLimit,
        )
    }

    /** One tenant's chain; a failure to verify it is a problem of that tenant, never the end of the check. */
    private fun checkTenant(tenantId: TenantId): TenantRestoreCheck =
        try {
            val verification = TenantContext.runAs(tenantId) { ActorContext.runAs(Actor.SYSTEM) { verifier.verifyCurrentTenant() } }
            TenantRestoreCheck(
                tenantId = tenantId,
                eventsChecked = verification.eventsChecked,
                anchorsChecked = verification.anchorsChecked,
                unsealedEvents = verification.unsealedEvents,
                newestEventAt = verification.newestEventAt,
                problems = verification.problems,
            )
        } catch (exception: Exception) {
            TenantRestoreCheck(tenantId, 0, 0, 0, null, listOf("The chain could not be verified: ${exception.javaClass.simpleName}"))
        }

    private fun tablesWithoutIsolation(): List<String> =
        dsl.fetch(TABLES_WITHOUT_ISOLATION).map { it.get(0, String::class.java) }

    private fun tablesOwnedByApplication(): List<String> =
        dsl.fetch(TABLES_OWNED_BY_APPLICATION).map { it.get(0, String::class.java) }

    private companion object {
        /** Every schema but PostgreSQL's own: a restore must not have dropped a policy anywhere. */
        const val APPLICATION_TABLES = """
            from pg_class c
            join pg_namespace n on n.oid = c.relnamespace
           where c.relkind in ('r', 'p')
             and n.nspname not in ('pg_catalog', 'information_schema', 'pg_toast')
             and n.nspname not like 'pg_temp%'
        """

        const val TABLES_WITHOUT_ISOLATION = """
          select n.nspname || '.' || c.relname
            $APPLICATION_TABLES
             and exists (select 1 from pg_attribute a
                          where a.attrelid = c.oid and a.attname = 'tenant_id' and not a.attisdropped)
             and (not c.relrowsecurity
                  or not exists (select 1 from pg_policy p
                                  where p.polrelid = c.oid and p.polname = 'tenant_isolation'))
           order by 1
        """

        const val TABLES_OWNED_BY_APPLICATION = """
          select n.nspname || '.' || c.relname
            $APPLICATION_TABLES
             and c.relowner = (select oid from pg_roles where rolname = current_user)
           order by 1
        """
    }
}
