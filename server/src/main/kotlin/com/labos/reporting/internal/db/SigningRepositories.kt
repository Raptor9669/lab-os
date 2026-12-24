package com.labos.reporting.internal.db

import com.labos.platform.DeviceId
import com.labos.platform.PresenceRule
import com.labos.platform.StoredFile
import com.labos.platform.TenantContext
import com.labos.platform.UserId
import com.labos.platform.atUtc
import com.labos.reporting.ReportId
import com.labos.reporting.ReportVersionId
import com.labos.reporting.internal.db.jooq.Tables.REPORT
import com.labos.reporting.internal.db.jooq.Tables.REPORT_VERSION
import com.labos.reporting.internal.db.jooq.Tables.REPORT_VERSION_MODEL
import com.labos.reporting.internal.db.jooq.Tables.SIGNING_CERTIFICATE
import com.labos.reporting.internal.db.jooq.Tables.SIGN_BATCH
import com.labos.reporting.internal.db.jooq.Tables.SIGN_BATCH_ITEM
import com.labos.reporting.internal.db.jooq.tables.records.ReportVersionRecord
import com.labos.reporting.internal.db.jooq.tables.records.SigningCertificateRecord
import com.labos.reporting.internal.domain.PresenceShown
import com.labos.reporting.internal.domain.ReportVersion
import com.labos.reporting.internal.domain.ReportVersionStatus
import com.labos.reporting.internal.domain.SignBatch
import com.labos.reporting.internal.domain.SignBatchItem
import com.labos.reporting.internal.domain.SignBatchStatus
import com.labos.reporting.internal.domain.SigningCertificate
import com.labos.reporting.internal.domain.SigningEvidence
import com.labos.reporting.internal.domain.VerificationSummary
import com.labos.reporting.internal.domain.VersionVoiding
import com.labos.reporting.internal.signing.CertificateChecks
import org.jooq.DSLContext
import org.jooq.JSONB
import org.springframework.stereotype.Repository
import java.io.ByteArrayInputStream
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.time.Instant
import java.util.UUID

/** Signatories' certificates (ADR-048). Row-level security limits every query to the current lab. */
@Repository
internal class SigningCertificateRepository(
    private val dsl: DSLContext,
) {
    /** [user]'s certificate in use, or null. */
    fun active(user: UserId): SigningCertificate? =
        dsl
            .selectFrom(SIGNING_CERTIFICATE)
            .where(SIGNING_CERTIFICATE.USER_ID.eq(user.value).and(SIGNING_CERTIFICATE.STATUS.eq(ACTIVE)))
            .fetchOne()
            ?.let(::toCertificate)

    /** When the certificate in use of each of the lab's active signatories who has one ends. */
    fun activeEnds(): Map<UserId, Instant> =
        dsl
            .select(SIGNING_CERTIFICATE.USER_ID, SIGNING_CERTIFICATE.NOT_AFTER)
            .from(SIGNING_CERTIFICATE)
            .where(SIGNING_CERTIFICATE.STATUS.eq(ACTIVE))
            .fetch { (user, end) -> UserId(user) to end.toInstant() }
            .toMap()

    fun find(id: UUID): SigningCertificate? =
        dsl.selectFrom(
            SIGNING_CERTIFICATE,
        ).where(SIGNING_CERTIFICATE.ID.eq(id)).fetchOne()?.let(::toCertificate)

    /** Puts [certificate] in use for its signatory, replacing the one in use, if any, at [at]. */
    fun register(certificate: SigningCertificate) {
        val at = certificate.registeredAt.atUtc()
        dsl
            .update(SIGNING_CERTIFICATE)
            .set(SIGNING_CERTIFICATE.STATUS, REPLACED)
            .set(SIGNING_CERTIFICATE.REPLACED_AT, at)
            .where(SIGNING_CERTIFICATE.USER_ID.eq(certificate.userId.value).and(SIGNING_CERTIFICATE.STATUS.eq(ACTIVE)))
            .execute()
        val leaf = certificate.certificate
        dsl
            .insertInto(SIGNING_CERTIFICATE)
            .set(SIGNING_CERTIFICATE.ID, certificate.id)
            .set(SIGNING_CERTIFICATE.TENANT_ID, TenantContext.current().value)
            .set(SIGNING_CERTIFICATE.USER_ID, certificate.userId.value)
            .set(SIGNING_CERTIFICATE.CHAIN, CertificateFactory.getInstance(X509).generateCertPath(certificate.chain).getEncoded(PKI_PATH))
            .set(SIGNING_CERTIFICATE.FINGERPRINT, certificate.fingerprint)
            .set(SIGNING_CERTIFICATE.SUBJECT_NAME, CertificateChecks.commonName(leaf))
            .set(SIGNING_CERTIFICATE.ISSUER_NAME, leaf.issuerX500Principal.name)
            .set(SIGNING_CERTIFICATE.SERIAL_NUMBER, leaf.serialNumber.toString(HEX))
            .set(SIGNING_CERTIFICATE.NOT_BEFORE, leaf.notBefore.toInstant().atUtc())
            .set(SIGNING_CERTIFICATE.NOT_AFTER, leaf.notAfter.toInstant().atUtc())
            .set(SIGNING_CERTIFICATE.STATUS, ACTIVE)
            .set(SIGNING_CERTIFICATE.REGISTERED_AT, at)
            .execute()
    }

    private fun toCertificate(record: SigningCertificateRecord): SigningCertificate =
        SigningCertificate(
            id = record.id,
            userId = UserId(record.userId),
            chain =
                CertificateFactory
                    .getInstance(X509)
                    .generateCertPath(ByteArrayInputStream(record.chain), PKI_PATH)
                    .certificates
                    .map { it as X509Certificate },
            registeredAt = record.registeredAt.toInstant(),
        )

    private companion object {
        const val ACTIVE = "active"
        const val REPLACED = "replaced"
        const val X509 = "X.509"
        const val PKI_PATH = "PkiPath"
        const val HEX = 16
    }
}

/** Batches of reports waiting for a signatory's token (ADR-048). */
@Repository
internal class SignBatchRepository(
    private val dsl: DSLContext,
) {
    fun insert(
        batch: SignBatch,
        at: Instant,
    ) {
        val tenant = TenantContext.current().value
        dsl
            .insertInto(SIGN_BATCH)
            .set(SIGN_BATCH.ID, batch.id)
            .set(SIGN_BATCH.TENANT_ID, tenant)
            .set(SIGN_BATCH.SIGNATORY_ID, batch.signatoryId.value)
            .set(SIGN_BATCH.CERTIFICATE_ID, batch.certificateId)
            .set(SIGN_BATCH.STATUS, batch.status.code)
            .set(SIGN_BATCH.SIGNING_TIME, batch.signingTime.atUtc())
            .set(SIGN_BATCH.EXPIRES_AT, batch.expiresAt.atUtc())
            .set(SIGN_BATCH.CHECKSUM, batch.checksum)
            .set(SIGN_BATCH.CREATED_AT, at.atUtc())
            .set(SIGN_BATCH.VERSION, batch.version)
            .set(SIGN_BATCH.HELPER_ID, batch.helperId?.value)
            .execute()
        dsl
            .batch(
                batch.items.map { item ->
                    dsl
                        .insertInto(SIGN_BATCH_ITEM)
                        .set(SIGN_BATCH_ITEM.TENANT_ID, tenant)
                        .set(SIGN_BATCH_ITEM.BATCH_ID, batch.id)
                        .set(SIGN_BATCH_ITEM.POSITION, item.position)
                        .set(SIGN_BATCH_ITEM.REPORT_ID, item.reportId.value)
                        .set(SIGN_BATCH_ITEM.REPORT_VERSION, item.reportVersion)
                        .set(SIGN_BATCH_ITEM.VERSION_ID, item.versionId.value)
                        .set(SIGN_BATCH_ITEM.CONTENT_HASH, item.contentHash)
                        .set(SIGN_BATCH_ITEM.DOCUMENT, item.document)
                        .set(SIGN_BATCH_ITEM.MODEL, item.model?.let(JSONB::valueOf))
                        .set(SIGN_BATCH_ITEM.TO_BE_SIGNED, item.toBeSigned)
                        .set(SIGN_BATCH_ITEM.PRESENCE_AGENT_ID, item.presence?.agentId?.value)
                        .set(SIGN_BATCH_ITEM.PRESENCE_ADDRESS, item.presence?.address)
                        .set(SIGN_BATCH_ITEM.SHARES, item.shares?.let(Departments::writeShares))
                        .set(SIGN_BATCH_ITEM.CO_SIGNING_ID, item.coSigningId)
                },
            ).execute()
    }

    fun find(id: UUID): SignBatch? = read(id, lock = false)

    /** [id], locked until the transaction ends, so its signatures are taken once. */
    fun lock(id: UUID): SignBatch? = read(id, lock = true)

    /** Closes [id] as [status] at [at], with [reason] when declined or failed, clearing its PDFs: the signed versions are the record. */
    fun close(
        id: UUID,
        status: SignBatchStatus,
        at: Instant,
        expectedVersion: Int,
        reason: String? = null,
    ) {
        require(status != SignBatchStatus.OPEN) { "A batch closes as completed, lapsed, declined or failed" }
        require((reason != null) == (status in WITH_REASON)) { "Only a declined or failed batch has a reason" }
        val updated =
            dsl
                .update(SIGN_BATCH)
                .set(SIGN_BATCH.STATUS, status.code)
                .set(SIGN_BATCH.REASON, reason)
                .set(SIGN_BATCH.CLOSED_AT, at.atUtc())
                .set(SIGN_BATCH.VERSION, expectedVersion + 1)
                .where(SIGN_BATCH.ID.eq(id).and(SIGN_BATCH.VERSION.eq(expectedVersion)))
                .execute()
        check(updated == 1) { "Sign batch $id changed while it was locked" }
        dsl
            .update(SIGN_BATCH_ITEM)
            .setNull(SIGN_BATCH_ITEM.DOCUMENT)
            .setNull(SIGN_BATCH_ITEM.MODEL)
            .where(SIGN_BATCH_ITEM.BATCH_ID.eq(id))
            .execute()
    }

    private fun read(
        id: UUID,
        lock: Boolean,
    ): SignBatch? {
        val query = dsl.selectFrom(SIGN_BATCH).where(SIGN_BATCH.ID.eq(id))
        val batch = (if (lock) query.forUpdate() else query).fetchOne() ?: return null
        val items =
            dsl
                .selectFrom(SIGN_BATCH_ITEM)
                .where(SIGN_BATCH_ITEM.BATCH_ID.eq(id))
                .orderBy(SIGN_BATCH_ITEM.POSITION)
                .fetch { item ->
                    SignBatchItem(
                        position = item.position,
                        reportId = ReportId(item.reportId),
                        reportVersion = item.reportVersion,
                        versionId = ReportVersionId(item.versionId),
                        contentHash = item.contentHash,
                        document = item.document,
                        toBeSigned = item.toBeSigned,
                        presence = item.presenceAgentId?.let { PresenceShown(DeviceId(it), checkNotNull(item.presenceAddress)) },
                        model = item.model?.data(),
                        shares = item.shares?.let(Departments::readShares),
                        coSigningId = item.coSigningId,
                    )
                }
        return SignBatch(
            id = batch.id,
            signatoryId = UserId(batch.signatoryId),
            certificateId = batch.certificateId,
            status = SignBatchStatus.fromCode(batch.status),
            signingTime = batch.signingTime.toInstant(),
            expiresAt = batch.expiresAt.toInstant(),
            items = items,
            version = batch.version,
            helperId = batch.helperId?.let(::DeviceId),
            reason = batch.reason,
        )
    }

    private companion object {
        val WITH_REASON = setOf(SignBatchStatus.DECLINED, SignBatchStatus.FAILED)
    }
}

/** The signed versions of the current lab's reports (ADR-048). */
@Repository
internal class ReportVersionRepository(
    private val dsl: DSLContext,
) {
    fun insert(
        version: ReportVersion,
        at: Instant,
    ) {
        dsl
            .insertInto(REPORT_VERSION)
            .set(REPORT_VERSION.ID, version.id.value)
            .set(REPORT_VERSION.TENANT_ID, TenantContext.current().value)
            .set(REPORT_VERSION.REPORT_ID, version.reportId.value)
            .set(REPORT_VERSION.NUMBER, version.number)
            .set(REPORT_VERSION.STATUS, version.status.code)
            .set(REPORT_VERSION.CONTENT_HASH, version.contentHash)
            .set(REPORT_VERSION.TEMPLATE_ID, version.templateId)
            .set(REPORT_VERSION.TEMPLATE_VERSION, version.templateVersion)
            .set(REPORT_VERSION.CONFIGURATION_HASH, version.configurationHash)
            .set(REPORT_VERSION.FILE_KEY, version.file.key)
            .set(REPORT_VERSION.SHA256, version.sha256)
            .set(REPORT_VERSION.SIZE_BYTES, version.sizeBytes)
            .set(REPORT_VERSION.SIGNED_BY, version.signedBy.value)
            .set(REPORT_VERSION.CERTIFICATE_ID, version.certificateId)
            .set(REPORT_VERSION.SIGNED_AT, version.signedAt.atUtc())
            .set(REPORT_VERSION.RETAIN_UNTIL, version.retainUntil.atUtc())
            .set(REPORT_VERSION.LAB_NAME, version.summary.labName)
            .set(REPORT_VERSION.SITE_NAME, version.summary.siteName)
            .set(REPORT_VERSION.PATIENT_INITIALS, version.summary.patientInitials)
            .set(REPORT_VERSION.PATIENT_AGE, version.summary.patientAge)
            .set(REPORT_VERSION.PATIENT_SEX, version.summary.patientSex)
            .set(REPORT_VERSION.TEST_NAMES, version.summary.testNames.toTypedArray())
            .set(REPORT_VERSION.SIGNATORY_NAME, version.summary.signatoryName)
            .set(REPORT_VERSION.CO_SIGNATORY_NAMES, version.summary.coSignatoryNames.toTypedArray())
            .set(REPORT_VERSION.HELPER_ID, version.evidence?.helperId?.value)
            .set(REPORT_VERSION.PRESENCE_RULE, version.evidence?.presenceRule?.code)
            .set(REPORT_VERSION.PRESENCE_AGENT_ID, version.evidence?.presence?.agentId?.value)
            .set(REPORT_VERSION.PRESENCE_ADDRESS, version.evidence?.presence?.address)
            .set(REPORT_VERSION.AMENDMENT_REASON, version.amendmentReason)
            .set(REPORT_VERSION.INTERIM, version.interim)
            .set(REPORT_VERSION.FOLLOWS_INTERIM, version.followsInterim)
            .set(REPORT_VERSION.REISSUED, version.reissued)
            .set(REPORT_VERSION.CREATED_AT, at.atUtc())
            .execute()
    }

    /** Keeps the render model [version] was signed from, as JSON (ADR-077). */
    fun insertModel(
        version: ReportVersionId,
        model: String,
    ) {
        dsl
            .insertInto(REPORT_VERSION_MODEL)
            .set(REPORT_VERSION_MODEL.TENANT_ID, TenantContext.current().value)
            .set(REPORT_VERSION_MODEL.VERSION_ID, version.value)
            .set(REPORT_VERSION_MODEL.MODEL, JSONB.valueOf(model))
            .execute()
    }

    /** The render model [version] was signed from, as JSON; null for a version signed before models were kept. */
    fun modelOf(version: ReportVersionId): String? =
        dsl
            .select(REPORT_VERSION_MODEL.MODEL)
            .from(REPORT_VERSION_MODEL)
            .where(REPORT_VERSION_MODEL.VERSION_ID.eq(version.value))
            .fetchOne(REPORT_VERSION_MODEL.MODEL)
            ?.data()

    /**
     * The kept render models of the signed versions of [visits]' reports, latest version first, as
     * JSON: what each version printed (ADR-077), for LIS verification (ADR-085). A voided version
     * stands for nothing, so it isn't among them (ADR-141).
     */
    fun printedModels(visits: Collection<UUID>): List<PrintedModel> =
        if (visits.isEmpty()) {
            emptyList()
        } else {
            dsl
                .select(REPORT.VISIT_ID, REPORT_VERSION.NUMBER, REPORT_VERSION.SIGNED_AT, REPORT_VERSION_MODEL.MODEL)
                .from(REPORT_VERSION)
                .join(REPORT)
                .on(REPORT.TENANT_ID.eq(REPORT_VERSION.TENANT_ID), REPORT.ID.eq(REPORT_VERSION.REPORT_ID))
                .join(REPORT_VERSION_MODEL)
                .on(REPORT_VERSION_MODEL.TENANT_ID.eq(REPORT_VERSION.TENANT_ID), REPORT_VERSION_MODEL.VERSION_ID.eq(REPORT_VERSION.ID))
                .where(REPORT.VISIT_ID.`in`(visits), REPORT_VERSION.STATUS.ne(ReportVersionStatus.VOIDED.code))
                .orderBy(REPORT.VISIT_ID, REPORT_VERSION.NUMBER.desc())
                .fetch { row ->
                    PrintedModel(
                        row[REPORT.VISIT_ID],
                        row[REPORT_VERSION.NUMBER],
                        row[REPORT_VERSION.SIGNED_AT].toInstant(),
                        row[REPORT_VERSION_MODEL.MODEL].data(),
                    )
                }
        }

    /** Those of [versions] whose render model is kept. */
    fun withModels(versions: Collection<ReportVersionId>): Set<ReportVersionId> =
        if (versions.isEmpty()) {
            emptySet()
        } else {
            dsl
                .select(REPORT_VERSION_MODEL.VERSION_ID)
                .from(REPORT_VERSION_MODEL)
                .where(REPORT_VERSION_MODEL.VERSION_ID.`in`(versions.map { it.value }))
                .fetchSet(REPORT_VERSION_MODEL.VERSION_ID)
                .mapTo(mutableSetOf(), ::ReportVersionId)
        }

    /** Marks [id] superseded, as the amendment that replaces it is signed (ADR-073). */
    fun supersede(id: ReportVersionId) {
        val updated =
            dsl
                .update(REPORT_VERSION)
                .set(REPORT_VERSION.STATUS, ReportVersionStatus.SUPERSEDED.code)
                .where(REPORT_VERSION.ID.eq(id.value), REPORT_VERSION.STATUS.eq(ReportVersionStatus.AUTHORISED.code))
                .execute()
        check(updated == 1) { "Only the report's current version is superseded" }
    }

    /** Voids every version of [report] that isn't yet (ADR-141). */
    fun void(
        report: ReportId,
        voiding: VersionVoiding,
    ) {
        dsl
            .update(REPORT_VERSION)
            .set(REPORT_VERSION.STATUS, ReportVersionStatus.VOIDED.code)
            .set(REPORT_VERSION.VOIDED_AT, voiding.at.atUtc())
            .set(REPORT_VERSION.VOIDED_BY, voiding.by.value)
            .set(REPORT_VERSION.VOID_REASON, voiding.reason)
            .where(REPORT_VERSION.REPORT_ID.eq(report.value), REPORT_VERSION.STATUS.ne(ReportVersionStatus.VOIDED.code))
            .execute()
    }

    fun find(id: ReportVersionId): ReportVersion? =
        dsl.selectFrom(REPORT_VERSION).where(REPORT_VERSION.ID.eq(id.value)).fetchOne()?.let(::toVersion)

    /** Which of [ids] are versions the lab has. */
    fun existing(ids: Collection<ReportVersionId>): Set<ReportVersionId> =
        dsl
            .select(REPORT_VERSION.ID)
            .from(REPORT_VERSION)
            .where(REPORT_VERSION.ID.`in`(ids.map { it.value }))
            .fetchSet(REPORT_VERSION.ID)
            .mapTo(HashSet(), ::ReportVersionId)

    /** [report]'s versions, oldest first. */
    fun ofReport(report: ReportId): List<ReportVersion> =
        dsl
            .selectFrom(REPORT_VERSION)
            .where(REPORT_VERSION.REPORT_ID.eq(report.value))
            .orderBy(REPORT_VERSION.NUMBER)
            .fetch(::toVersion)

    private fun toVersion(record: ReportVersionRecord): ReportVersion =
        ReportVersion(
            id = ReportVersionId(record.id),
            reportId = ReportId(record.reportId),
            number = record.number,
            status = ReportVersionStatus.fromCode(record.status),
            contentHash = record.contentHash,
            templateId = record.templateId,
            templateVersion = record.templateVersion,
            configurationHash = record.configurationHash,
            file = StoredFile(record.fileKey),
            sha256 = record.sha256,
            sizeBytes = record.sizeBytes,
            signedBy = UserId(record.signedBy),
            certificateId = record.certificateId,
            signedAt = record.signedAt.toInstant(),
            retainUntil = record.retainUntil.toInstant(),
            summary =
                VerificationSummary(
                    labName = record.labName,
                    siteName = record.siteName,
                    patientInitials = record.patientInitials,
                    patientAge = record.patientAge,
                    patientSex = record.patientSex,
                    testNames = record.testNames.toList(),
                    signatoryName = record.signatoryName,
                    coSignatoryNames = record.coSignatoryNames.filterNotNull(),
                ),
            evidence =
                record.helperId?.let { helper ->
                    SigningEvidence(
                        helperId = DeviceId(helper),
                        presenceRule = checkNotNull(PresenceRule.fromCode(checkNotNull(record.presenceRule))),
                        presence = record.presenceAgentId?.let { PresenceShown(DeviceId(it), checkNotNull(record.presenceAddress)) },
                    )
                },
            amendmentReason = record.amendmentReason,
            interim = record.interim,
            followsInterim = record.followsInterim,
            reissued = record.reissued,
            voiding =
                record.voidedAt?.let {
                    VersionVoiding(checkNotNull(record.voidReason), it.toInstant(), UserId(checkNotNull(record.voidedBy)))
                },
        )
}

/** A signed version's render model, as JSON, with its report's visit (ADR-085). */
internal data class PrintedModel(
    val visitId: UUID,
    val number: Int,
    val signedAt: Instant,
    val model: String,
) {
    override fun toString(): String = "PrintedModel(visitId=$visitId, number=$number)"
}
