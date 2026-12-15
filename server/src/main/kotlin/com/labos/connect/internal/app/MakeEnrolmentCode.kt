package com.labos.connect.internal.app

import com.labos.connect.internal.ConnectFeatures
import com.labos.connect.internal.ConnectPermissions
import com.labos.connect.internal.ConnectProperties
import com.labos.connect.internal.db.EnrolmentCodeRepository
import com.labos.connect.internal.db.OpenEnrolmentCode
import com.labos.connect.internal.domain.EnrolmentCode
import com.labos.connect.internal.domain.SiteClosed
import com.labos.platform.ActorContext
import com.labos.platform.AuditEntry
import com.labos.platform.AuditLog
import com.labos.platform.Entitlements
import com.labos.platform.Ids
import com.labos.platform.Labs
import com.labos.platform.Policy
import com.labos.platform.Purpose
import com.labos.platform.ResourceNotFound
import com.labos.platform.SiteDetails
import com.labos.platform.SiteId
import com.labos.platform.Sites
import com.labos.platform.nowMicros
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.Instant
import java.util.UUID

/** A one-time code, as the lab admin who made it sees it once (ADR-042). */
data class IssuedEnrolmentCode(
    val id: UUID,
    val code: EnrolmentCode,
    /** The lab's ID, which the installer asks for with the code. */
    val lab: String,
    val deviceName: String,
    val site: SiteDetails,
    val expiresAt: Instant,
)

/** Makes a one-time code for enrolling a device at a site (REQ-CONN-001, ADR-042). */
@Service
internal class MakeEnrolmentCode(
    private val entitlements: Entitlements,
    private val policy: Policy,
    private val sites: Sites,
    private val labs: Labs,
    private val codes: EnrolmentCodeRepository,
    private val properties: ConnectProperties,
    private val auditLog: AuditLog,
    private val clock: Clock,
) {
    @Transactional
    fun make(
        siteId: SiteId,
        deviceName: String,
    ): IssuedEnrolmentCode {
        entitlements.require(ConnectFeatures.DEVICES)
        policy.require(ConnectPermissions.ENROL_DEVICES, Purpose.CARE)
        val site = sites.find(siteId)?.takeIf { policy.allows(ConnectPermissions.ENROL_DEVICES, it.id) } ?: throw ResourceNotFound("site")
        if (!site.open) throw SiteClosed()
        val code = EnrolmentCode.issue()
        val now = clock.nowMicros()
        val open =
            OpenEnrolmentCode(
                id = Ids.new(),
                siteId = site.id,
                hash = code.hash,
                deviceName = deviceName.trim(),
                createdAt = now,
                createdBy = checkNotNull(ActorContext.current().userId) { "Staff make enrolment codes" },
                expiresAt = now + properties.enrolment.codeLifetime,
            )
        codes.insert(open)
        auditLog.record(
            AuditEntry(
                "connect.enrolment-code.created",
                ENTITY,
                open.id,
                Purpose.CARE,
                detail = mapOf("site" to site.id.value, "expiresAt" to open.expiresAt.toString()),
            ),
        )
        return IssuedEnrolmentCode(open.id, code, labs.current().slug, open.deviceName, site, open.expiresAt)
    }

    companion object {
        const val ENTITY = "connect.enrolment-code"
    }
}
