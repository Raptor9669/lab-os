package com.labos.platform.internal.web

import com.labos.platform.NoPermissionRequired
import com.labos.platform.SupportAccess
import com.labos.platform.TenantContext
import com.labos.platform.TenantId
import com.labos.platform.internal.db.TenantRepository
import com.labos.platform.internal.security.StaffAuthentications
import com.labos.platform.internal.security.SupportPrincipal
import org.springframework.http.CacheControl
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.stereotype.Controller
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestParam
import java.time.Clock
import java.util.UUID

/**
 * Where an operator's entry link leads, on the staff web's host (ADR-089): a code that is good
 * once, for 60 seconds, starts a staff-web session for the support actor in the lab the session is
 * for. Either way the browser moves on at once, so the code leaves the address bar.
 */
@Controller
internal class SupportEntryController(
    private val tenants: TenantRepository,
    private val supportAccess: SupportAccess,
    private val authentications: StaffAuthentications,
    private val clock: Clock,
) {
    @GetMapping(SupportAccess.ENTRY_PATH)
    @NoPermissionRequired("The single-use entry code is the credential, which the support session's owner checks")
    fun enter(
        @RequestParam tenant: UUID,
        @RequestParam session: UUID,
        @RequestParam code: String,
    ): ResponseEntity<Void> {
        val tenantId = TenantId(tenant)
        val record = if (code.length <= MAX_CODE_LENGTH) tenants.findById(tenantId) else null
        val grant = record?.let { TenantContext.runAs(tenantId) { supportAccess.enter(session, code) } }
        if (record == null || grant == null) return moveOn(FAILED_PATH)
        authentications.startSupportSession(SupportPrincipal(tenantId, record.displayName, grant, clock.instant()))
        return moveOn("/")
    }

    private fun moveOn(path: String): ResponseEntity<Void> =
        ResponseEntity
            .status(HttpStatus.SEE_OTHER)
            .header(HttpHeaders.LOCATION, path)
            .header(REFERRER_POLICY, "no-referrer")
            .cacheControl(CacheControl.noStore())
            .build()

    companion object {
        /** The staff web's page saying the link has expired or was used. */
        const val FAILED_PATH = "/support-entry-failed"
        private const val MAX_CODE_LENGTH = 64
        private const val REFERRER_POLICY = "Referrer-Policy"
    }
}
