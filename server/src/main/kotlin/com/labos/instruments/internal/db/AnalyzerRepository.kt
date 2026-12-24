package com.labos.instruments.internal.db

import com.labos.catalog.TestId
import com.labos.instruments.AnalyzerId
import com.labos.instruments.internal.db.jooq.Tables.ANALYZER
import com.labos.instruments.internal.db.jooq.Tables.INTERFACE_VALIDATION
import com.labos.instruments.internal.db.jooq.Tables.TEST_MAPPING
import com.labos.instruments.internal.db.jooq.tables.records.AnalyzerRecord
import com.labos.instruments.internal.db.jooq.tables.records.TestMappingRecord
import com.labos.instruments.internal.domain.Analyzer
import com.labos.instruments.internal.domain.AnalyzerSettings
import com.labos.instruments.internal.domain.AnalyzerStatus
import com.labos.instruments.internal.domain.FlowControl
import com.labos.instruments.internal.domain.Link
import com.labos.instruments.internal.domain.LinkMode
import com.labos.instruments.internal.domain.MappedCode
import com.labos.instruments.internal.domain.MappingStatus
import com.labos.instruments.internal.domain.Parity
import com.labos.instruments.internal.domain.TestMapping
import com.labos.platform.DeviceId
import com.labos.platform.SiteId
import com.labos.platform.TenantContext
import com.labos.platform.UserId
import com.labos.platform.atUtc
import org.jooq.Condition
import org.jooq.DSLContext
import org.jooq.impl.DSL
import org.springframework.stereotype.Repository
import java.time.Instant
import java.util.UUID

/** The lab's analyzers and their interface validations (ADR-043). */
@Repository
internal class AnalyzerRepository(
    private val dsl: DSLContext,
) {
    /**
     * Holds the lab's analyzers still until the transaction ends, so two changes at once can't
     * both pass a check that only one of them may, such as the plan's limit or a unique name.
     */
    fun lockAnalyzers() {
        dsl
            .select(
                DSL.field(
                    "pg_advisory_xact_lock(hashtextextended({0}, 0))",
                    Any::class.java,
                    "instruments.analyzer:${TenantContext.current()}",
                ),
            ).fetch()
    }

    fun insert(
        analyzer: Analyzer,
        at: Instant,
        by: UserId,
    ) {
        val record = dsl.newRecord(ANALYZER)
        record.id = analyzer.id.value
        record.tenantId = TenantContext.current().value
        record.write(analyzer)
        record.createdAt = at.atUtc()
        record.createdBy = by.value
        record.updatedAt = at.atUtc()
        record.updatedBy = by.value
        record.insert()
    }

    /** Saves [analyzer] as its next version. */
    fun update(
        analyzer: Analyzer,
        at: Instant,
        by: UserId,
    ) {
        val record = checkNotNull(dsl.fetchOne(ANALYZER, ANALYZER.ID.eq(analyzer.id.value))) { "Analyzer ${analyzer.id}" }
        record.write(analyzer.copy(version = analyzer.version + 1))
        record.updatedAt = at.atUtc()
        record.updatedBy = by.value
        record.update()
    }

    fun find(id: AnalyzerId): Analyzer? = dsl.selectFrom(ANALYZER).where(ANALYZER.ID.eq(id.value)).fetchOne(::toAnalyzer)

    /** Each of [ids] the lab has. */
    fun findAll(ids: Collection<AnalyzerId>): List<Analyzer> =
        dsl.selectFrom(ANALYZER).where(ANALYZER.ID.`in`(ids.map { it.value })).fetch(::toAnalyzer)

    fun lockAndFind(id: AnalyzerId): Analyzer? =
        dsl.selectFrom(ANALYZER).where(ANALYZER.ID.eq(id.value)).forUpdate().fetchOne(::toAnalyzer)

    /** Every analyzer of the lab, retired ones last, by name. */
    fun all(): List<Analyzer> =
        dsl
            .selectFrom(ANALYZER)
            .orderBy(ANALYZER.STATUS.eq(AnalyzerStatus.RETIRED.code), DSL.lower(ANALYZER.NAME), ANALYZER.ID)
            .fetch(::toAnalyzer)

    /** The analyzers that aren't retired, which count against the plan's limit. */
    fun countInUse(): Long = dsl.fetchCount(ANALYZER, inUse()).toLong()

    /** The analyzers [device] reaches, by name. */
    fun reachedBy(device: DeviceId): List<Analyzer> =
        dsl
            .selectFrom(ANALYZER)
            .where(inUse(), ANALYZER.DEVICE_ID.eq(device.value))
            .orderBy(DSL.lower(ANALYZER.NAME), ANALYZER.ID)
            .fetch(::toAnalyzer)

    /** The analyzers at [site]. */
    fun at(site: SiteId): List<Analyzer> =
        dsl.selectFrom(ANALYZER).where(inUse(), ANALYZER.SITE_ID.eq(site.value)).orderBy(ANALYZER.ID).fetch(::toAnalyzer)

    fun nameTaken(
        name: String,
        except: AnalyzerId? = null,
    ): Boolean = dsl.fetchExists(ANALYZER, inUse(), DSL.lower(ANALYZER.NAME).eq(name.lowercase()), other(except))

    /** Whether another analyzer listens on [port] of [device]. */
    fun listenPortTaken(
        device: DeviceId,
        port: Int,
        except: AnalyzerId? = null,
    ): Boolean =
        dsl.fetchExists(
            ANALYZER,
            inUse(),
            ANALYZER.DEVICE_ID.eq(device.value),
            ANALYZER.PORT.eq(port),
            ANALYZER.LINK_MODE.eq(LinkMode.LISTEN.code),
            other(except),
        )

    /** Whether another analyzer is on [device]'s serial [port]. */
    fun serialPortTaken(
        device: DeviceId,
        port: String,
        except: AnalyzerId? = null,
    ): Boolean = dsl.fetchExists(ANALYZER, inUse(), ANALYZER.DEVICE_ID.eq(device.value), ANALYZER.SERIAL_PORT.eq(port), other(except))

    /** Records a signatory's approval of [analyzer]'s interface validation, with its evidence. */
    fun insertValidation(
        id: UUID,
        analyzer: AnalyzerId,
        evidence: String,
        at: Instant,
        by: UserId,
    ) {
        dsl
            .insertInto(INTERFACE_VALIDATION)
            .set(INTERFACE_VALIDATION.ID, id)
            .set(INTERFACE_VALIDATION.TENANT_ID, TenantContext.current().value)
            .set(INTERFACE_VALIDATION.ANALYZER_ID, analyzer.value)
            .set(INTERFACE_VALIDATION.APPROVED_AT, at.atUtc())
            .set(INTERFACE_VALIDATION.APPROVED_BY, by.value)
            .set(INTERFACE_VALIDATION.EVIDENCE, evidence)
            .execute()
    }

    private fun inUse(): Condition = ANALYZER.STATUS.ne(AnalyzerStatus.RETIRED.code)

    private fun other(except: AnalyzerId?): Condition = if (except == null) DSL.noCondition() else ANALYZER.ID.ne(except.value)

    private fun AnalyzerRecord.write(analyzer: Analyzer) {
        val settings = analyzer.settings
        siteId = analyzer.siteId.value
        deviceId = settings.deviceId.value
        name = settings.name
        make = settings.make
        model = settings.model
        val network = settings.link as? Link.Network
        val serial = settings.link as? Link.Serial
        linkMode = settings.link.mode.code
        host = network?.host
        port = network?.port
        ordersPort = network?.ordersPort
        serialPort = serial?.port
        baudRate = serial?.baudRate
        dataBits = serial?.dataBits
        parity = serial?.parity?.code
        stopBits = serial?.stopBits
        flowControl = serial?.flowControl?.code
        dialect = settings.dialect
        status = analyzer.status.code
        liveSince = analyzer.liveSince?.atUtc()
        version = analyzer.version
    }

    private fun toAnalyzer(record: AnalyzerRecord): Analyzer =
        Analyzer(
            id = AnalyzerId(record.id),
            siteId = SiteId(record.siteId),
            settings =
                AnalyzerSettings(
                    name = record.name,
                    make = record.make,
                    model = record.model,
                    deviceId = DeviceId(record.deviceId),
                    link = toLink(record),
                    dialect = record.dialect,
                ),
            status = AnalyzerStatus.fromCode(record.status),
            liveSince = record.liveSince?.toInstant(),
            version = record.version,
        )

    private fun toLink(record: AnalyzerRecord): Link =
        when (checkNotNull(LinkMode.fromCode(record.linkMode)) { "Link mode ${record.linkMode}" }) {
            LinkMode.CONNECT -> {
                Link.Network(listens = false, record.host.present(), record.port.present())
            }

            LinkMode.LISTEN -> {
                Link.Network(listens = true, record.host.present(), record.port.present(), record.ordersPort)
            }

            LinkMode.SERIAL -> {
                Link.Serial(
                    record.serialPort.present(),
                    record.baudRate.present(),
                    record.dataBits.present(),
                    Parity.fromCode(record.parity.present()),
                    record.stopBits.present(),
                    FlowControl.fromCode(record.flowControl.present()),
                )
            }
        }

    /** A column its link has, as the table's constraint makes sure. */
    private fun <T : Any> T?.present(): T = checkNotNull(this) { "An analyzer's link is incomplete" }
}
