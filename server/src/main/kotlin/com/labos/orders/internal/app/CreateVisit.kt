package com.labos.orders.internal.app

import com.labos.identity.PatientDemographics
import com.labos.identity.Patients
import com.labos.identity.Practitioners
import com.labos.identity.ReferringPractitioner
import com.labos.orders.OrderItemId
import com.labos.orders.VisitId
import com.labos.orders.VisitRateCard
import com.labos.orders.events.VisitCreated
import com.labos.orders.internal.OrdersFeatures
import com.labos.orders.internal.OrdersPermissions
import com.labos.orders.internal.db.VisitRepository
import com.labos.orders.internal.domain.BackEntryForm
import com.labos.orders.internal.domain.BackEntryRules
import com.labos.orders.internal.domain.InvalidVisit
import com.labos.orders.internal.domain.OrderItem
import com.labos.orders.internal.domain.OrderItemStatus
import com.labos.orders.internal.domain.PatientSnapshot
import com.labos.orders.internal.domain.RateCardReferences
import com.labos.orders.internal.domain.SiteClosed
import com.labos.orders.internal.domain.Visit
import com.labos.orders.internal.domain.VisitBackEntry
import com.labos.orders.internal.domain.VisitForm
import com.labos.orders.internal.domain.VisitNumbers
import com.labos.orders.internal.domain.VisitPackage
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
import com.labos.platform.SiteDetails
import com.labos.platform.SiteId
import com.labos.platform.Sites
import com.labos.platform.TenantContext
import com.labos.platform.UsageMeter
import com.labos.platform.nowMicros
import com.labos.pricing.Pricing
import com.labos.pricing.Quote
import com.labos.pricing.QuoteResult
import com.labos.pricing.RateCardId
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.Instant

/**
 * Makes a patient's visit to a site with its tests and packages (REQ-ORDR-001, REQ-ORDR-002,
 * REQ-ORDR-004, REQ-ORDR-005, REQ-ORDR-006, ADR-039, ADR-051, ADR-052, ADR-057): each test at its active version and the
 * price quoted now, each package expanded into its tests at the package's price, at the walk-in
 * rate or on the rate card the desk chose with the reference it asks for, a copy of who the
 * patient is and of who referred them, and the site's next visit number of the day. The visit counts against the lab's monthly visits.
 */
@Service
internal class CreateVisit(
    private val entitlements: Entitlements,
    private val policy: Policy,
    private val sites: Sites,
    private val patients: Patients,
    private val practitioners: Practitioners,
    private val pricing: Pricing,
    private val visits: VisitRepository,
    private val usage: UsageMeter,
    private val auditLog: AuditLog,
    private val events: ApplicationEventPublisher,
    private val clock: Clock,
) {
    @Transactional
    fun create(form: VisitForm): Visit {
        entitlements.require(OrdersFeatures.VISITS)
        policy.require(OrdersPermissions.CREATE_VISITS, Purpose.CARE, form.siteId)
        if (form.backEntry != null) policy.require(OrdersPermissions.BACK_ENTER, Purpose.CARE, form.siteId)
        val now = clock.nowMicros()
        val checked = checked(form, now)
        val site = checked.site
        if (!site.open) throw SiteClosed()
        val day = now.atZone(IST).toLocalDate()
        val visit =
            Visit(
                id = VisitId(Ids.new()),
                siteId = site.id,
                number = VisitNumbers.of(site.code, day, visits.nextNumber(site.id, day)),
                patientId = form.patientId,
                priority = form.priority,
                patient = checked.patient.snapshot(form.pregnant),
                items = itemsOf(checked.quote),
                createdAt = now,
                createdBy = ActorContext.current().userId,
                rateCard = checked.card,
                packages =
                    checked.quote.packages.mapIndexed {
                        index,
                        line,
                        ->
                        VisitPackage(index + 1, line.pkg.id, line.pkg.code, line.pkg.name, line.amount)
                    },
                referringDoctor = checked.referring,
                backEntry = checked.backEntry,
            )
        visits.insert(visit)
        usage.record(OrdersFeatures.MONTHLY_VISITS)
        recorded(visit)
        return visit
    }

    /** An item for each test quoted on its own, at its price, then for each test of each package, in the package's order. */
    private fun itemsOf(quote: Quote): List<OrderItem> {
        val single = quote.lines.map { line -> Triple(line.test, line.amount, null as Int?) }
        val packed = quote.packages.flatMapIndexed { index, line -> line.pkg.tests.map { Triple(it, null as Paise?, index + 1) } }
        return (single + packed).mapIndexed { index, (test, amount, packageLine) ->
            OrderItem(
                id = OrderItemId(Ids.new()),
                line = index + 1,
                testId = test.id,
                testVersionId = test.versionId,
                testCode = test.code,
                testName = test.name,
                amount = amount,
                status = OrderItemStatus.ORDERED,
                packageLine = packageLine,
            )
        }
    }

    /** The site, the patient, the quote and the rate card [form] asks for, or every reason it can't have them. */
    private fun checked(
        form: VisitForm,
        now: Instant,
    ): Checked {
        val errors = mutableListOf<FieldError>()
        val backEntry = form.backEntry?.let { backEntry(it, form.siteId, now, errors) }
        val site = sites.find(form.siteId)
        if (site == null) errors += FieldError("siteId", "Unknown")
        val patient = patients.demographics(form.patientId)
        if (patient == null) errors += FieldError(PATIENT, "Unknown")
        // A merged record takes nothing new: the desk makes the visit on the record kept (ADR-059).
        if (patient != null && patients.records(form.patientId)?.kept != form.patientId) errors += FieldError(PATIENT, "Merged")
        val referring = form.referringPractitioner?.let(practitioners::referring)
        if (form.referringPractitioner != null && referring == null) errors += FieldError(REFERRING, "Unknown")
        val card = form.rateCard?.let { rateCard(it, form.reference, errors) }
        if (form.rateCard == null && !form.reference.isNullOrBlank()) errors += FieldError(REFERENCE, "NotAllowed")
        val quote = if (form.rateCard != null && card == null) null else quote(form, errors)
        // Each missing part has added its reason, so no reason means every part is here.
        if (errors.isNotEmpty()) throw InvalidVisit(errors)
        return Checked(checkNotNull(site), checkNotNull(patient), checkNotNull(quote), card, referring, backEntry)
    }

    /**
     * [form] as the visit keeps it (ADR-092): it happened at most [BackEntryRules.WINDOW] before
     * [now], and not after; its paper reference, if any, is a bill number, and one no visit at [site]
     * was back-entered from already (REQ-ORDR-017). Null, with the reasons in [errors], when it isn't.
     */
    private fun backEntry(
        form: BackEntryForm,
        site: SiteId,
        now: Instant,
        errors: MutableList<FieldError>,
    ): VisitBackEntry? {
        val before = errors.size
        if (form.occurredAt.isAfter(now) || form.occurredAt.isBefore(now.minus(BackEntryRules.WINDOW))) {
            errors += FieldError(OCCURRED_AT, "Range")
        }
        val reference = form.paperReference?.takeIf { it.isNotBlank() }
        val paperReference = reference?.let(BackEntryRules::paperReference)
        if (reference != null && paperReference == null) errors += FieldError(PAPER_REFERENCE, "Format")
        if (paperReference != null && visits.paperReferenceUsed(site, paperReference)) errors += FieldError(PAPER_REFERENCE, "Used")
        if (errors.size > before) return null
        val by = checkNotNull(ActorContext.current().userId) { "Staff back-enter visits" }
        return VisitBackEntry(form.occurredAt, paperReference, now, by)
    }

    /** [form]'s tests and packages priced on its card, or at the walk-in rate; null, with the reasons in [errors], when they can't be. */
    private fun quote(
        form: VisitForm,
        errors: MutableList<FieldError>,
    ): Quote? {
        val none = form.tests.isEmpty() && form.packages.isEmpty()
        if (none || form.tests.size > Pricing.MAX_TESTS || form.packages.size > Pricing.MAX_TESTS) {
            errors += FieldError(TESTS, "Size")
            return null
        }
        return when (val result = pricing.quote(form.tests, form.rateCard, form.packages)) {
            is QuoteResult.Priced -> {
                result.quote
            }

            is QuoteResult.Refused -> {
                errors += result.problems.map { (index, problem) -> FieldError("$TESTS[$index]", problem.code) }
                errors += result.packageProblems.map { (index, problem) -> FieldError("$PACKAGES[$index]", problem.code) }
                null
            }

            QuoteResult.TooManyTests -> {
                errors += FieldError(TESTS, "Size")
                null
            }

            QuoteResult.CardUnavailable -> {
                errors += FieldError(RATE_CARD, "Unavailable")
                null
            }
        }
    }

    /**
     * Rate card [id] as the visit keeps it, with the [reference] it asks for; null, with the reasons
     * in [errors], when the lab has no such active card. A missing or malformed reference is a reason too.
     */
    private fun rateCard(
        id: RateCardId,
        reference: String?,
        errors: MutableList<FieldError>,
    ): VisitRateCard? {
        val card = pricing.card(id)?.takeIf { it.active }
        if (card == null) {
            errors += FieldError(RATE_CARD, "Unavailable")
            return null
        }
        val typed = reference?.takeIf { it.isNotBlank() }
        val label = card.referenceLabel
        val problem =
            when {
                label == null -> if (typed == null) null else "NotAllowed"
                typed == null -> "Required"
                RateCardReferences.parse(typed) == null -> "Format"
                else -> null
            }
        if (problem != null) errors += FieldError(REFERENCE, problem)
        val kept = if (label == null || typed == null) null else RateCardReferences.parse(typed)
        return VisitRateCard(card.id, card.kind, card.name, label?.takeIf { kept != null }, kept)
    }

    private fun recorded(visit: Visit) {
        auditLog.record(
            AuditEntry(
                "orders.visit.created",
                "orders.visit",
                visit.id.value,
                Purpose.CARE,
                detail =
                    mapOf(
                        "number" to visit.number,
                        "patient" to visit.patientId.value,
                        "site" to visit.siteId.value,
                        "items" to visit.items.size,
                        "packages" to visit.packages.size,
                        "totalPaise" to visit.total.value,
                        "rateCard" to (visit.rateCard?.id?.value?.toString() ?: "walk-in"),
                        "referredBy" to visit.referringDoctor?.id?.value,
                        "backEnteredOccurredAt" to visit.backEntry?.occurredAt?.toString(),
                    ),
            ),
        )
        events.publishEvent(
            VisitCreated(
                eventId = Ids.new(),
                tenantId = TenantContext.current(),
                occurredAt = visit.createdAt,
                visitId = visit.id,
                siteId = visit.siteId,
                patientId = visit.patientId,
                items = visit.items.map { VisitCreated.Item(it.id, it.testVersionId) },
            ),
        )
    }

    private data class Checked(
        val site: SiteDetails,
        val patient: PatientDemographics,
        val quote: Quote,
        val card: VisitRateCard?,
        val referring: ReferringPractitioner?,
        val backEntry: VisitBackEntry?,
    )

    private companion object {
        /** The request's fields the tests, the rate card and its reference come in. */
        const val TESTS = "testIds"
        const val PATIENT = "patientId"
        const val PACKAGES = "packageIds"
        const val RATE_CARD = "rateCardId"
        const val REFERENCE = "rateCardReference"
        const val REFERRING = "referringPractitionerId"
        const val OCCURRED_AT = "backEntry.occurredAt"
        const val PAPER_REFERENCE = "backEntry.paperReference"
    }
}

private fun PatientDemographics.snapshot(pregnant: Boolean?): PatientSnapshot =
    PatientSnapshot(number, fullName, sex, birthDate, birthDateApproximate, pregnant)
