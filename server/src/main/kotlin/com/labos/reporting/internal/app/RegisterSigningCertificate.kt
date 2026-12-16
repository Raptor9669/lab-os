package com.labos.reporting.internal.app

import com.labos.platform.ActorContext
import com.labos.platform.AuditEntry
import com.labos.platform.AuditLog
import com.labos.platform.Entitlements
import com.labos.platform.Ids
import com.labos.platform.Policy
import com.labos.platform.Purpose
import com.labos.platform.StaffRegistry
import com.labos.platform.nowMicros
import com.labos.reporting.internal.ReportingFeatures
import com.labos.reporting.internal.ReportingPermissions
import com.labos.reporting.internal.db.SigningCertificateRepository
import com.labos.reporting.internal.domain.CertificateRefused
import com.labos.reporting.internal.domain.SignatoryNotRegistered
import com.labos.reporting.internal.domain.SigningCertificate
import com.labos.reporting.internal.signing.CertificateChecks
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.security.cert.X509Certificate
import java.time.Clock

/**
 * Registers the certificate on a signatory's DSC token as the one they sign with (REQ-REPT-007,
 * ADR-048), once it passes every check: a trusted, unrevoked Class 3 path, a key for signatures, and
 * the name the staff registry records for them. The signing helper calls it when it pairs; the same
 * certificate again changes nothing, and a new one replaces the old.
 */
@Service
internal class RegisterSigningCertificate(
    private val entitlements: Entitlements,
    private val policy: Policy,
    private val registry: StaffRegistry,
    private val checks: CertificateChecks,
    private val certificates: SigningCertificateRepository,
    private val auditLog: AuditLog,
    private val clock: Clock,
) {
    /** A refusal is audited too: it commits, with nothing else written before it. */
    @Transactional(noRollbackFor = [CertificateRefused::class])
    fun register(chain: List<X509Certificate>): SigningCertificate {
        entitlements.require(ReportingFeatures.REPORTS)
        policy.require(ReportingPermissions.AUTHORISE, Purpose.CARE)
        require(chain.isNotEmpty()) { "A chain starts with the signatory's certificate" }
        val signatory = checkNotNull(ActorContext.current().userId) { "Only a person signs reports" }
        val active = certificates.active(signatory)
        if (active != null && active.certificate == chain.first()) return active

        val profile = registry.profile(signatory) ?: throw SignatoryNotRegistered()
        val now = clock.nowMicros()
        val checked =
            when (val result = checks.check(chain, profile.registeredName, now)) {
                is CertificateChecks.Result.Refused -> {
                    auditLog.record(
                        AuditEntry(
                            "reporting.signing-certificate.refused",
                            ENTITY,
                            null,
                            Purpose.CARE,
                            mapOf("fingerprint" to SigningCertificate.fingerprintOf(chain.first()), "reason" to result.problem.code),
                        ),
                    )
                    throw CertificateRefused(result.problem.code)
                }

                is CertificateChecks.Result.Passed -> {
                    result.certificate
                }
            }
        val registered = SigningCertificate(Ids.new(), signatory, checked.chain, now)
        certificates.register(registered)
        auditLog.record(
            AuditEntry(
                "reporting.signing-certificate.registered",
                ENTITY,
                registered.id,
                Purpose.CARE,
                mapOf("fingerprint" to registered.fingerprint, "replaced" to (active != null)),
            ),
        )
        return registered
    }

    companion object {
        const val ENTITY = "reporting.signing-certificate"
    }
}
