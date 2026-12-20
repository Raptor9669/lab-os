package com.labos.reporting.internal.db

import com.labos.platform.Department
import com.labos.platform.DeviceId
import com.labos.platform.PresenceRule
import com.labos.platform.SiteId
import com.labos.platform.TenantContext
import com.labos.platform.UserId
import com.labos.platform.atUtc
import com.labos.reporting.ReportId
import com.labos.reporting.ReportVersionId
import com.labos.reporting.internal.db.jooq.Tables.CO_SIGNATURE
import com.labos.reporting.internal.db.jooq.Tables.CO_SIGNING
import com.labos.reporting.internal.db.jooq.Tables.REPORT
import com.labos.reporting.internal.db.jooq.tables.records.CoSigningRecord
import com.labos.reporting.internal.domain.CoSignature
import com.labos.reporting.internal.domain.CoSigning
import com.labos.reporting.internal.domain.CoSigningStatus
import com.labos.reporting.internal.domain.PresenceShown
import com.labos.reporting.internal.domain.SigningEvidence
import com.labos.reporting.internal.domain.SigningShare
import org.jooq.DSLContext
import org.jooq.JSONB
import org.springframework.stereotype.Repository
import tools.jackson.databind.json.JsonMapper
import java.time.Instant
import java.util.UUID

/** Reports being signed by more than one signatory (ADR-106). Row-level security limits every query to the current lab. */
@Repository
internal class CoSigningRepository(
    private val dsl: DSLContext,
) {
    fun insert(coSigning: CoSigning) {
        val tenant = TenantContext.current().value
        dsl
            .insertInto(CO_SIGNING)
            .set(CO_SIGNING.ID, coSigning.id)
            .set(CO_SIGNING.TENANT_ID, tenant)
            .set(CO_SIGNING.REPORT_ID, coSigning.reportId.value)
            .set(CO_SIGNING.VERSION_ID, coSigning.versionId.value)
            .set(CO_SIGNING.REPORT_VERSION, coSigning.reportVersion)
            .set(CO_SIGNING.CONTENT_HASH, coSigning.contentHash)
            .set(CO_SIGNING.DOCUMENT, coSigning.document)
            .set(CO_SIGNING.MODEL, coSigning.model?.let(JSONB::valueOf))
            .set(CO_SIGNING.STATUS, coSigning.status.code)
            .set(CO_SIGNING.STARTED_AT, coSigning.startedAt.atUtc())
            .execute()
        dsl
            .batch(
                coSigning.signatures.map { signature ->
                    dsl
                        .insertInto(CO_SIGNATURE)
                        .set(CO_SIGNATURE.TENANT_ID, tenant)
                        .set(CO_SIGNATURE.CO_SIGNING_ID, coSigning.id)
                        .set(CO_SIGNATURE.POSITION, signature.position)
                        .set(CO_SIGNATURE.SIGNATORY_ID, signature.share.signatory.value)
                        .set(CO_SIGNATURE.SIGNATORY_NAME, signature.share.name)
                        .set(CO_SIGNATURE.DEPARTMENTS, Departments.write(signature.share.departments))
                        .set(CO_SIGNATURE.CERTIFICATE_ID, signature.certificateId)
                        .set(CO_SIGNATURE.SIGNED_AT, signature.signedAt?.atUtc())
                        .set(CO_SIGNATURE.HELPER_ID, signature.evidence?.helperId?.value)
                        .set(CO_SIGNATURE.PRESENCE_RULE, signature.evidence?.presenceRule?.code)
                        .set(CO_SIGNATURE.PRESENCE_AGENT_ID, signature.evidence?.presence?.agentId?.value)
                        .set(CO_SIGNATURE.PRESENCE_ADDRESS, signature.evidence?.presence?.address)
                },
            ).execute()
    }

    fun find(id: UUID): CoSigning? = dsl.selectFrom(CO_SIGNING).where(CO_SIGNING.ID.eq(id)).fetchOne()?.let { read(listOf(it)).single() }

    /** [report]'s open co-signing, if it has one, whether or not it still stands. */
    fun openOf(report: ReportId): CoSigning? = openOf(listOf(report))[report]

    /** The open co-signing of each of [reports] that has one. */
    fun openOf(reports: Collection<ReportId>): Map<ReportId, CoSigning> =
        read(
            dsl
                .selectFrom(CO_SIGNING)
                .where(CO_SIGNING.REPORT_ID.`in`(reports.map { it.value }).and(CO_SIGNING.STATUS.eq(CoSigningStatus.OPEN.code)))
                .fetch(),
        ).associateBy { it.reportId }

    /** [report]'s open co-signing, locked until the transaction ends, so its signatures are taken one at a time. */
    fun lockOpenOf(report: ReportId): CoSigning? =
        dsl
            .selectFrom(CO_SIGNING)
            .where(CO_SIGNING.REPORT_ID.eq(report.value).and(CO_SIGNING.STATUS.eq(CoSigningStatus.OPEN.code)))
            .forUpdate()
            .fetchOne()
            ?.let { read(listOf(it)).single() }

    /** The completed co-signing that made each of [versions] that was co-signed. */
    fun ofVersions(versions: Collection<ReportVersionId>): Map<ReportVersionId, CoSigning> =
        read(
            dsl
                .selectFrom(CO_SIGNING)
                .where(CO_SIGNING.VERSION_ID.`in`(versions.map { it.value }).and(CO_SIGNING.STATUS.eq(CoSigningStatus.COMPLETED.code)))
                .fetch(),
        ).associateBy { it.versionId }

    /** Which of [versions] [signatory] gave a signature for at [signedAt], in a co-signing whatever became of it. */
    fun signedFor(
        versions: Collection<ReportVersionId>,
        signatory: UserId,
        signedAt: Instant,
    ): Set<ReportVersionId> =
        dsl
            .select(CO_SIGNING.VERSION_ID)
            .from(CO_SIGNING)
            .join(CO_SIGNATURE)
            .on(CO_SIGNATURE.TENANT_ID.eq(CO_SIGNING.TENANT_ID).and(CO_SIGNATURE.CO_SIGNING_ID.eq(CO_SIGNING.ID)))
            .where(CO_SIGNING.VERSION_ID.`in`(versions.map { it.value }))
            .and(CO_SIGNATURE.SIGNATORY_ID.eq(signatory.value))
            .and(CO_SIGNATURE.SIGNED_AT.eq(signedAt.atUtc()))
            .fetchSet { ReportVersionId(it.value1()) }

    /**
     * The reports at [sites] whose open co-signing waits for [signatory] and still stands: those of
     * urgent visits first, then the longest waiting, at most [limit].
     */
    fun reportsWaitingFor(
        signatory: UserId,
        sites: Collection<SiteId>,
        limit: Int,
    ): List<ReportId> =
        dsl
            .select(REPORT.ID)
            .from(CO_SIGNATURE)
            .join(CO_SIGNING)
            .on(CO_SIGNING.TENANT_ID.eq(CO_SIGNATURE.TENANT_ID).and(CO_SIGNING.ID.eq(CO_SIGNATURE.CO_SIGNING_ID)))
            .join(REPORT)
            .on(REPORT.TENANT_ID.eq(CO_SIGNING.TENANT_ID).and(REPORT.ID.eq(CO_SIGNING.REPORT_ID)))
            .where(CO_SIGNATURE.SIGNATORY_ID.eq(signatory.value))
            .and(CO_SIGNATURE.SIGNED_AT.isNull)
            .and(CO_SIGNING.STATUS.eq(CoSigningStatus.OPEN.code))
            .and(CO_SIGNING.REPORT_VERSION.eq(REPORT.VERSION))
            .and(REPORT.SITE_ID.`in`(sites.map { it.value }))
            .orderBy(REPORT.URGENT.desc(), REPORT.UPDATED_AT, REPORT.ID)
            .limit(limit)
            .fetch { ReportId(it.value1()) }

    /**
     * Records [signature], given at [reportVersion] of the report, in [id], whose PDF is now
     * [document]; the co-signing then stands for that row version.
     */
    fun sign(
        id: UUID,
        signature: CoSignature,
        document: ByteArray,
        reportVersion: Int,
    ) {
        val evidence = checkNotNull(signature.evidence) { "A signature given has its evidence" }
        val signed =
            dsl
                .update(CO_SIGNATURE)
                .set(CO_SIGNATURE.CERTIFICATE_ID, signature.certificateId)
                .set(CO_SIGNATURE.SIGNED_AT, checkNotNull(signature.signedAt).atUtc())
                .set(CO_SIGNATURE.HELPER_ID, evidence.helperId.value)
                .set(CO_SIGNATURE.PRESENCE_RULE, evidence.presenceRule.code)
                .set(CO_SIGNATURE.PRESENCE_AGENT_ID, evidence.presence?.agentId?.value)
                .set(CO_SIGNATURE.PRESENCE_ADDRESS, evidence.presence?.address)
                .where(CO_SIGNATURE.CO_SIGNING_ID.eq(id).and(CO_SIGNATURE.POSITION.eq(signature.position)))
                .and(CO_SIGNATURE.SIGNED_AT.isNull)
                .execute()
        check(signed == 1) { "Co-signing $id changed while it was locked" }
        dsl
            .update(CO_SIGNING)
            .set(CO_SIGNING.DOCUMENT, document)
            .set(CO_SIGNING.REPORT_VERSION, reportVersion)
            .where(CO_SIGNING.ID.eq(id).and(CO_SIGNING.STATUS.eq(CoSigningStatus.OPEN.code)))
            .execute()
    }

    /** Closes open [id] as [status] at [at], for [reason] when cancelled, clearing its PDF: the signed version, if any, is the record. */
    fun close(
        id: UUID,
        status: CoSigningStatus,
        at: Instant,
        reason: String? = null,
    ) {
        require(status != CoSigningStatus.OPEN) { "A co-signing closes as completed or cancelled" }
        require((reason != null) == (status == CoSigningStatus.CANCELLED)) { "Only a cancelled co-signing has a reason" }
        val closed =
            dsl
                .update(CO_SIGNING)
                .set(CO_SIGNING.STATUS, status.code)
                .set(CO_SIGNING.CLOSED_AT, at.atUtc())
                .set(CO_SIGNING.REASON, reason)
                .setNull(CO_SIGNING.DOCUMENT)
                .setNull(CO_SIGNING.MODEL)
                .where(CO_SIGNING.ID.eq(id).and(CO_SIGNING.STATUS.eq(CoSigningStatus.OPEN.code)))
                .execute()
        check(closed == 1) { "Co-signing $id changed while it was locked" }
    }

    private fun read(records: List<CoSigningRecord>): List<CoSigning> {
        if (records.isEmpty()) return emptyList()
        val signatures =
            dsl
                .selectFrom(CO_SIGNATURE)
                .where(CO_SIGNATURE.CO_SIGNING_ID.`in`(records.map { it.id }))
                .orderBy(CO_SIGNATURE.POSITION)
                .fetch()
                .groupBy({ it.coSigningId }) { row ->
                    CoSignature(
                        position = row.position,
                        share = SigningShare(UserId(row.signatoryId), row.signatoryName, Departments.read(row.departments)),
                        certificateId = row.certificateId,
                        signedAt = row.signedAt?.toInstant(),
                        evidence =
                            row.helperId?.let { helper ->
                                SigningEvidence(
                                    DeviceId(helper),
                                    checkNotNull(PresenceRule.fromCode(checkNotNull(row.presenceRule))) {
                                        "A signature's presence rule is one we know"
                                    },
                                    row.presenceAgentId?.let { PresenceShown(DeviceId(it), checkNotNull(row.presenceAddress)) },
                                )
                            },
                    )
                }
        return records.map { record ->
            CoSigning(
                id = record.id,
                reportId = ReportId(record.reportId),
                versionId = ReportVersionId(record.versionId),
                reportVersion = record.reportVersion,
                contentHash = record.contentHash,
                document = record.document,
                model = record.model?.data(),
                status = CoSigningStatus.fromCode(record.status),
                signatures = signatures.getValue(record.id),
                startedAt = record.startedAt.toInstant(),
            )
        }
    }
}

/** Departments as a JSON array of their codes, in the order given, and signatories' shares with them. */
internal object Departments {
    private val mapper = JsonMapper.builder().build()

    fun write(departments: Collection<Department>): JSONB = JSONB.valueOf(mapper.writeValueAsString(departments.map { it.code }))

    fun read(json: JSONB): Set<Department> =
        mapper.readTree(json.data()).mapTo(LinkedHashSet()) { node ->
            checkNotNull(Department.fromCode(node.asString())) { "A share names a department of the catalogue" }
        }

    fun writeShares(shares: List<SigningShare>): JSONB {
        val rows =
            shares.map { share ->
                mapOf(
                    "signatory" to share.signatory.value.toString(),
                    "name" to share.name,
                    "departments" to share.departments.map { it.code },
                )
            }
        return JSONB.valueOf(mapper.writeValueAsString(rows))
    }

    fun readShares(json: JSONB): List<SigningShare> =
        mapper.readTree(json.data()).toList().map { node ->
            SigningShare(
                UserId(UUID.fromString(node.get("signatory").asString())),
                node.get("name").asString(),
                node.get("departments").mapTo(LinkedHashSet()) { checkNotNull(Department.fromCode(it.asString())) },
            )
        }
}
