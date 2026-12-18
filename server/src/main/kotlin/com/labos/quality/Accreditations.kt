package com.labos.quality

import com.labos.catalog.TestId
import com.labos.platform.SiteId
import java.time.LocalDate

/**
 * What a site's reports may claim of its NABL accreditation on a day (ADR-084): the certificate
 * number, the symbol NABL issued to the lab, as PNG bytes, and the tests in its scope.
 */
class ReportAccreditation(
    val certificateNumber: String,
    val symbol: ByteArray,
    val scope: Set<TestId>,
) {
    override fun toString(): String = "ReportAccreditation(certificateNumber=$certificateNumber, scope=${scope.size} tests)"
}

/**
 * NABL symbol control (plan §2, ADR-084), for the module that renders reports. It checks no
 * permission: the use case calling it has checked its own.
 */
interface Accreditations {
    /**
     * What a report of [siteId] rendered on [day], in India, may claim: nothing when the lab's plan
     * doesn't include accreditations, the site holds none, it is suspended, has no symbol yet, or
     * [day] is outside its dates.
     */
    fun forReport(
        siteId: SiteId,
        day: LocalDate,
    ): ReportAccreditation?
}
