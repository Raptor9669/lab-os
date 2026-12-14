package com.labos.consent.internal.db

import com.labos.consent.internal.db.jooq.Tables.CAPTURE
import com.labos.consent.internal.db.jooq.Tables.REGISTRATION
import com.labos.consent.internal.domain.CaptureChannel
import com.labos.consent.internal.domain.CoverageCursor
import com.labos.consent.internal.domain.CoveragePeriod
import com.labos.consent.internal.domain.DayCoverage
import com.labos.consent.internal.domain.Registration
import com.labos.consent.internal.domain.UnconsentedPage
import com.labos.identity.PatientId
import com.labos.platform.IST
import com.labos.platform.TenantContext
import com.labos.platform.atUtc
import org.jooq.DSLContext
import org.jooq.impl.DSL
import org.springframework.stereotype.Repository
import java.time.Instant

/** The lab's registrations, as consent heard of them, and how many have consent (REQ-CONS-011). */
@Repository
internal class RegistrationRepository(
    private val dsl: DSLContext,
) {
    /** Records [patient]'s registration at [at], counted on that day in India; one already recorded is left as it is. */
    fun record(
        patient: PatientId,
        at: Instant,
    ) {
        dsl
            .insertInto(REGISTRATION)
            .set(REGISTRATION.TENANT_ID, TenantContext.current().value)
            .set(REGISTRATION.PATIENT_ID, patient.value)
            .set(REGISTRATION.REGISTERED_AT, at.atUtc())
            .set(REGISTRATION.REGISTERED_ON, at.atZone(IST).toLocalDate())
            .set(REGISTRATION.RETENTION_CLASS, RETENTION_CLASS)
            .onConflictDoNothing()
            .execute()
    }

    /** Every day of [period]: the patients registered, and those with consent by the channel of their first capture. */
    fun coverage(period: CoveragePeriod): List<DayCoverage> {
        val firstChannel =
            DSL
                .field(
                    DSL
                        .select(CAPTURE.CHANNEL)
                        .from(CAPTURE)
                        .where(CAPTURE.TENANT_ID.eq(REGISTRATION.TENANT_ID), CAPTURE.PATIENT_ID.eq(REGISTRATION.PATIENT_ID))
                        .orderBy(CAPTURE.CAPTURED_AT, CAPTURE.ID)
                        .limit(1),
                ).`as`(FIRST_CHANNEL)
        val firsts =
            dsl
                .select(REGISTRATION.REGISTERED_ON, firstChannel)
                .from(REGISTRATION)
                .where(REGISTRATION.REGISTERED_ON.between(period.from, period.until))
                .asTable("firsts")
        val day = checkNotNull(firsts.field(REGISTRATION.REGISTERED_ON))
        val channel = checkNotNull(firsts.field(FIRST_CHANNEL, String::class.java))
        val patients = DSL.count()
        val counts =
            dsl
                .select(day, channel, patients)
                .from(firsts)
                .groupBy(day, channel)
                .fetch()
                .groupBy({ it.get(day) }, { it.get(channel)?.let(CaptureChannel::fromCode) to it.get(patients) })
        return period.days.map { date ->
            val rows = counts[date].orEmpty()
            DayCoverage(
                day = date,
                registered = rows.sumOf { it.second },
                consentedBy = rows.mapNotNull { (captured, count) -> captured?.let { it to count } }.toMap(),
            )
        }
    }

    /** One page of the patients registered in [period] who have no consent captured, newest first, after [after]. */
    fun withoutConsent(
        period: CoveragePeriod,
        after: CoverageCursor?,
        limit: Int,
    ): UnconsentedPage<Registration> {
        val noCapture =
            DSL.notExists(
                DSL
                    .selectOne()
                    .from(CAPTURE)
                    .where(CAPTURE.TENANT_ID.eq(REGISTRATION.TENANT_ID), CAPTURE.PATIENT_ID.eq(REGISTRATION.PATIENT_ID)),
            )
        val afterCursor =
            after?.let { DSL.row(REGISTRATION.REGISTERED_AT, REGISTRATION.PATIENT_ID).lt(it.registeredAt.atUtc(), it.patientId) }
                ?: DSL.noCondition()
        val rows =
            dsl
                .select(REGISTRATION.PATIENT_ID, REGISTRATION.REGISTERED_AT)
                .from(REGISTRATION)
                .where(REGISTRATION.REGISTERED_ON.between(period.from, period.until), noCapture, afterCursor)
                .orderBy(REGISTRATION.REGISTERED_AT.desc(), REGISTRATION.PATIENT_ID.desc())
                .limit(limit + 1)
                .fetch { (patient, at) -> Registration(PatientId(patient), at.toInstant()) }
        val page = rows.take(limit)
        val next = if (rows.size > limit) page.last().let { CoverageCursor(it.registeredAt, it.patientId.value) } else null
        return UnconsentedPage(page, next)
    }

    private companion object {
        const val RETENTION_CLASS = "consent.registration"
        const val FIRST_CHANNEL = "first_channel"
    }
}
