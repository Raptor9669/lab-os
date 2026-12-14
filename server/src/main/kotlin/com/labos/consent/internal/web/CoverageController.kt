package com.labos.consent.internal.web

import com.labos.consent.internal.ConsentPermissions
import com.labos.consent.internal.app.ConsentCoverage
import com.labos.consent.internal.domain.CaptureChannel
import com.labos.consent.internal.domain.CoverageReport
import com.labos.consent.internal.domain.DayCoverage
import com.labos.consent.internal.domain.UnconsentedPatient
import com.labos.consent.internal.web.api.CoverageApi
import com.labos.consent.internal.web.api.model.CoverageDay
import com.labos.consent.internal.web.api.model.PatientWithoutConsent
import com.labos.consent.internal.web.api.model.PatientsWithoutConsentPage
import com.labos.platform.Purpose
import com.labos.platform.Requires
import com.labos.platform.atUtc
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.RestController
import java.time.LocalDate
import com.labos.consent.internal.web.api.model.ConsentCoverage as ConsentCoverageView

/** How many of the lab's registrations have consent, and who has none (REQ-CONS-011). */
@RestController
internal class CoverageController(
    private val coverage: ConsentCoverage,
) : CoverageApi {
    @Requires(ConsentPermissions.VIEW_COVERAGE, Purpose.STATUTORY)
    override fun getConsentCoverage(
        from: LocalDate,
        until: LocalDate,
    ): ResponseEntity<ConsentCoverageView> = ResponseEntity.ok(coverage.report(from, until).toView())

    @Requires(ConsentPermissions.VIEW_COVERAGE, Purpose.STATUTORY)
    override fun listPatientsWithoutConsent(
        from: LocalDate,
        until: LocalDate,
        cursor: String?,
        limit: Int,
    ): ResponseEntity<PatientsWithoutConsentPage> {
        val page = coverage.withoutConsent(from, until, cursor, limit)
        return ResponseEntity.ok(PatientsWithoutConsentPage(items = page.items.map { it.toView() }, nextCursor = page.next?.encode()))
    }
}

private fun CoverageReport.toView() =
    ConsentCoverageView(
        from = period.from,
        until = period.until,
        registered = registered,
        consented = consented,
        days = days.map { it.toView() },
    )

private fun DayCoverage.toView() =
    CoverageDay(
        day = day,
        registered = registered,
        consented = consented,
        desk = consentedBy(CaptureChannel.DESK),
        qr = consentedBy(CaptureChannel.QR),
        web = consentedBy(CaptureChannel.WEB),
    )

private fun UnconsentedPatient.toView() =
    PatientWithoutConsent(
        patientId = registration.patientId.value,
        patientNumber = label.number,
        fullName = label.fullName,
        labReference = label.labReference,
        registeredAt = registration.registeredAt.atUtc(),
    )
