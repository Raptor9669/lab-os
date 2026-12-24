package com.labos.billing.internal.app

import com.labos.billing.DayCloseId
import com.labos.billing.events.DayEndClosed
import com.labos.billing.internal.BillingFeatures
import com.labos.billing.internal.BillingPermissions
import com.labos.billing.internal.db.BillRepository
import com.labos.billing.internal.db.DayCloseRepository
import com.labos.billing.internal.domain.DayClose
import com.labos.billing.internal.domain.DayCloseForm
import com.labos.billing.internal.domain.DayCloseTerms
import com.labos.billing.internal.domain.DayClosed
import com.labos.billing.internal.domain.DayTakings
import com.labos.billing.internal.domain.InvalidDayClose
import com.labos.platform.ActorContext
import com.labos.platform.AuditEntry
import com.labos.platform.AuditLog
import com.labos.platform.Entitlements
import com.labos.platform.FieldError
import com.labos.platform.IST
import com.labos.platform.Ids
import com.labos.platform.Paise
import com.labos.platform.Policy
import com.labos.platform.Purpose
import com.labos.platform.ResourceNotFound
import com.labos.platform.SiteDetails
import com.labos.platform.SiteId
import com.labos.platform.Sites
import com.labos.platform.StaffNames
import com.labos.platform.TenantContext
import com.labos.platform.UserId
import com.labos.platform.nowMicros
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.Instant
import java.time.LocalDate

/** A staff member's day at a site as it stands, with their close of it if they made one. */
internal data class DaySummary(
    val site: SiteDetails,
    val date: LocalDate,
    val takings: DayTakings,
    val close: DayClose?,
    /** What their last close before this day left in the till, which this day starts with. */
    val lastLeft: Paise = Paise.ZERO,
)

/** Someone who took or gave back money at a site in a day without closing it. */
internal data class UnclosedDay(
    val site: SiteDetails,
    val userId: UserId,
    val takings: DayTakings,
)

/** A day's closes at the sites a supervisor sees, and who hasn't closed. */
internal data class DayCloses(
    val closes: List<DayClose>,
    val unclosed: List<UnclosedDay>,
    val sites: Map<SiteId, SiteDetails>,
    val staffNames: Map<UserId, String>,
)

/**
 * Day-end closes (REQ-BILL-013, ADR-056): each staff member who takes payments closes their own day
 * at a site once, against what the records expect, with a reason for any difference; supervisors see
 * every close and who hasn't closed.
 */
@Service
internal class CloseDays(
    private val entitlements: Entitlements,
    private val policy: Policy,
    private val sites: Sites,
    private val bills: BillRepository,
    private val closes: DayCloseRepository,
    private val names: StaffNames,
    private val auditLog: AuditLog,
    private val events: ApplicationEventPublisher,
    private val clock: Clock,
) {
    /** The staff member's day at [siteId] on [date] as it stands. */
    @Transactional(readOnly = true)
    fun summary(
        siteId: SiteId,
        date: LocalDate,
    ): DaySummary {
        val (site, me) = mine(siteId, date)
        val left = closes.lastBefore(site.id, me, date)?.cashLeft ?: Paise.ZERO
        return DaySummary(site, date, takings(site.id, me, date), closes.find(site.id, me, date), left)
    }

    /** Closes the staff member's day as [form] counts it. */
    @Transactional
    fun close(form: DayCloseForm): DaySummary {
        val (site, me) = mine(form.siteId, form.date)
        return close(form, site, me, me)
    }

    /**
     * Closes someone's day for them, when they can't, such as one who left (ADR-139): a supervisor counts
     * what they left and says why. Their own day is theirs to close.
     */
    @Transactional
    fun closeFor(form: DayCloseForm): DaySummary {
        entitlements.require(BillingFeatures.BILLS)
        policy.require(BillingPermissions.CLOSE_FOR_OTHERS, Purpose.BILLING)
        val whose = checkNotNull(form.forUser) { "A supervisor's close names whose day it is" }
        val site =
            sites.find(form.siteId)?.takeIf { policy.allows(BillingPermissions.CLOSE_FOR_OTHERS, it.id) } ?: throw ResourceNotFound("site")
        requirePast(form.date)
        val me = checkNotNull(ActorContext.current().userId) { "Only staff close a day" }
        if (whose == me) throw InvalidDayClose(listOf(FieldError("userId", "Own")))
        val (from, until) = day(form.date)
        if (whose !in closes.active(site.id, from, until)) throw InvalidDayClose(listOf(FieldError("userId", "NothingToClose")))
        return close(form, site, whose, me)
    }

    private fun close(
        form: DayCloseForm,
        site: SiteDetails,
        whose: UserId,
        by: UserId,
    ): DaySummary {
        DayCloseTerms.till(form).takeIf { it.isNotEmpty() }?.let { throw InvalidDayClose(it) }
        form.till.handedOverTo?.let { to ->
            if (to == whose ||
                names.of(setOf(to)).isEmpty()
            ) {
                throw InvalidDayClose(listOf(FieldError("handedOverTo", "Unknown")))
            }
        }
        // Their till waits for any money they are taking there that day, and that money for this close.
        bills.lockTill(site.id, whose, form.date)
        if (closes.find(site.id, whose, form.date) != null) throw DayClosed()
        val takings = takings(site.id, whose, form.date)
        val reason = form.reason?.trim()?.takeIf { it.isNotEmpty() }
        val differs =
            form.countedCash.value != form.till.openingFloat.value + takings.expectedCash ||
                form.countedUpi.value != takings.expectedUpi ||
                form.countedCard.value != takings.expectedCard
        val explained = differs || by != whose
        DayCloseTerms.reason(explained, reason)?.let { throw InvalidDayClose(listOf(it)) }
        val close =
            DayClose(
                id = DayCloseId(Ids.new()),
                siteId = site.id,
                userId = whose,
                date = form.date,
                takings = takings,
                countedCash = form.countedCash,
                countedUpi = form.countedUpi,
                countedCard = form.countedCard,
                reason = if (explained) reason else null,
                closedAt = clock.nowMicros(),
                closedBy = by,
                till = form.till,
            )
        closes.insert(close)
        record(close)
        events.publishEvent(
            DayEndClosed(Ids.new(), TenantContext.current(), close.closedAt, close.id, site.id, whose, close.date, close.differs),
        )
        return DaySummary(site, form.date, takings, close)
    }

    /** The closes of [date] at [siteId], or every site the supervisor sees closes at, and who hasn't closed. */
    @Transactional(readOnly = true)
    fun ofDay(
        siteId: SiteId?,
        date: LocalDate,
    ): DayCloses {
        entitlements.requireReadable(BillingFeatures.BILLS)
        policy.require(BillingPermissions.VIEW_CLOSES, Purpose.BILLING)
        val visible =
            sites
                .all()
                .filter { (siteId == null || it.id == siteId) && policy.allows(BillingPermissions.VIEW_CLOSES, it.id) }
                .associateBy { it.id }
        if (visible.isEmpty()) return DayCloses(emptyList(), emptyList(), emptyMap(), emptyMap())
        val closed = closes.ofDay(visible.keys, date)
        val (from, until) = day(date)
        val closedBy = closed.map { it.siteId to it.userId }.toSet()
        val unclosed =
            visible.values.flatMap { site ->
                closes
                    .active(site.id, from, until)
                    .filter { (site.id to it) !in closedBy }
                    .map { UnclosedDay(site, it, closes.takings(site.id, it, from, until)) }
                    .filter { it.takings.active }
            }
        val staffNames =
            names.of(
                (closed.flatMap { listOfNotNull(it.userId, it.closedBy, it.till.handedOverTo) } + unclosed.map { it.userId }).toSet(),
            )
        return DayCloses(closed, unclosed, visible, staffNames)
    }

    /** [siteId] where the staff member takes payments, and who they are, for a [date] not after today. */
    private fun mine(
        siteId: SiteId,
        date: LocalDate,
    ): Pair<SiteDetails, UserId> {
        entitlements.require(BillingFeatures.BILLS)
        policy.require(BillingPermissions.TAKE_PAYMENTS, Purpose.BILLING)
        val site = sites.find(siteId)?.takeIf { policy.allows(BillingPermissions.TAKE_PAYMENTS, it.id) } ?: throw ResourceNotFound("site")
        requirePast(date)
        val me = checkNotNull(ActorContext.current().userId) { "Only staff close their day" }
        return site to me
    }

    /** The names [close]'s screen shows besides whose day it is. */
    @Transactional(readOnly = true)
    fun namesOn(close: DayClose): Map<UserId, String> =
        listOfNotNull(close.closedBy.takeIf { it != close.userId }, close.till.handedOverTo)
            .toSet()
            .let { if (it.isEmpty()) emptyMap() else names.of(it) }

    private fun requirePast(date: LocalDate) {
        if (date.isAfter(clock.instant().atZone(IST).toLocalDate())) throw InvalidDayClose(listOf(FieldError("date", "Future")))
    }

    private fun takings(
        site: SiteId,
        user: UserId,
        date: LocalDate,
    ): DayTakings {
        val (from, until) = day(date)
        return closes.takings(site, user, from, until)
    }

    /** When [date] starts and ends in IST. */
    private fun day(date: LocalDate): Pair<Instant, Instant> =
        date.atStartOfDay(IST).toInstant() to date.plusDays(1).atStartOfDay(IST).toInstant()

    private fun record(close: DayClose) {
        auditLog.record(
            AuditEntry(
                "billing.day-close.closed",
                "billing.day-close",
                close.id.value,
                Purpose.BILLING,
                detail =
                    mapOf(
                        "site" to close.siteId.value,
                        "date" to close.date.toString(),
                        "user" to close.userId.value,
                        "expectedCashPaise" to close.expectedCash,
                        "countedCashPaise" to close.countedCash.value,
                        "expectedUpiPaise" to close.takings.expectedUpi,
                        "countedUpiPaise" to close.countedUpi.value,
                        "expectedCardPaise" to close.takings.expectedCard,
                        "countedCardPaise" to close.countedCard.value,
                        "bankedCashPaise" to close.till.banked.value,
                        "handedOverPaise" to close.till.handedOver.value,
                        "differs" to close.differs,
                    ),
            ),
        )
    }
}
