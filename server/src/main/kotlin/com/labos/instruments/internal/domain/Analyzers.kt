package com.labos.instruments.internal.domain

import com.labos.astm.Dialects
import com.labos.catalog.TestId
import com.labos.instruments.AnalyzerId
import com.labos.platform.DeviceId
import com.labos.platform.FieldError
import com.labos.platform.InvalidInput
import com.labos.platform.SiteId
import java.time.Instant
import java.util.UUID

/** Where an analyzer is in its life (ADR-043). */
enum class AnalyzerStatus(
    val code: String,
) {
    /** Its interface is being validated: what it sends is kept, and its results held. */
    VALIDATING("validating"),

    /** A signatory approved its interface validation: its results reach patients. */
    LIVE("live"),

    /** No longer used. Its device no longer reaches it, and it no longer counts against the plan. */
    RETIRED("retired"),
    ;

    companion object {
        fun fromCode(code: String): AnalyzerStatus = entries.first { it.code == code }
    }
}

/** Which side opens an analyzer's TCP connection. */
enum class LinkMode(
    val code: String,
) {
    /** The device connects to the analyzer. */
    CONNECT("connect"),

    /** The analyzer connects to the device, which accepts it from the analyzer's address only. */
    LISTEN("listen"),
    ;

    companion object {
        fun fromCode(code: String): LinkMode? = entries.firstOrNull { it.code == code }
    }
}

/** How the lab admin set up an analyzer: what it is, the device that reaches it, how, and its dialect. */
data class AnalyzerSettings(
    val name: String,
    val make: String,
    val model: String,
    val deviceId: DeviceId,
    val mode: LinkMode,
    val host: String,
    val port: Int,
    val dialect: String,
) {
    /** These settings tidied, or [InvalidInput] naming every field that is wrong. */
    fun validated(): AnalyzerSettings {
        val tidy = copy(name = name.trim(), make = make.trim(), model = model.trim(), host = host.trim())
        val wrong =
            listOfNotNull(
                "name".takeUnless { tidy.name.length in 1..MAX_TEXT },
                "make".takeUnless { tidy.make.length in 1..MAX_TEXT },
                "model".takeUnless { tidy.model.length in 1..MAX_TEXT },
                "host".takeUnless { HOST.matches(tidy.host) },
                "port".takeUnless { port in 1..MAX_PORT },
                "dialect".takeUnless { dialect in Dialects.codes },
            )
        if (wrong.isNotEmpty()) {
            throw InvalidInput(
                "INSTRUMENTS_ANALYZER_INVALID",
                "The analyzer's settings are invalid",
                wrong.map {
                    FieldError(it, "Format")
                },
            )
        }
        return tidy
    }

    private companion object {
        const val MAX_TEXT = 80
        const val MAX_PORT = 65535

        /** A host name or an IPv4 address on the lab's network. */
        val HOST = Regex("^(?=.{1,253}$)[A-Za-z0-9]([A-Za-z0-9-]{0,61}[A-Za-z0-9])?(\\.[A-Za-z0-9]([A-Za-z0-9-]{0,61}[A-Za-z0-9])?)*$")
    }
}

/** An analyzer of the lab, at its device's site. */
data class Analyzer(
    val id: AnalyzerId,
    val siteId: SiteId,
    val settings: AnalyzerSettings,
    val status: AnalyzerStatus,
    /** When its interface validation was approved; null while it is validated. */
    val liveSince: Instant?,
    val version: Int,
) {
    /** Whether a result the analyzer sent [at] reaches patients: only once its validation was approved. */
    fun liveAt(at: Instant): Boolean = liveSince != null && !at.isBefore(liveSince)

    /**
     * The analyzer with [settings], at [site]: a new dialect sends a live analyzer back to
     * validation, since its interface is no longer the one validated.
     */
    fun change(
        settings: AnalyzerSettings,
        site: SiteId,
    ): Analyzer {
        val revalidate = status == AnalyzerStatus.LIVE && settings.dialect != this.settings.dialect
        return copy(
            siteId = site,
            settings = settings,
            status = if (revalidate) AnalyzerStatus.VALIDATING else status,
            liveSince = if (revalidate) null else liveSince,
        )
    }
}

/** Where a mapping is in its life (REQ-INST-006). */
enum class MappingStatus(
    val code: String,
) {
    DRAFT("draft"),
    APPROVED("approved"),
    RETIRED("retired"),
    ;

    companion object {
        fun fromCode(code: String): MappingStatus = entries.first { it.code == code }
    }
}

/** An analyzer's code for one parameter of one of the lab's tests. Once approved, only retiring it changes it. */
data class TestMapping(
    val id: UUID,
    val analyzerId: AnalyzerId,
    val code: String,
    val testId: TestId,
    /** The parameter's code within the test. */
    val parameterCode: String,
    val status: MappingStatus,
    val createdAt: Instant,
    val approvedAt: Instant?,
    val retiredAt: Instant?,
    val version: Int,
) {
    companion object {
        /** The longest code an analyzer sends for a test. */
        const val MAX_CODE = 40
    }
}

/** An analyzer's approved code for a parameter of a test. */
data class MappedCode(
    val mappingId: UUID,
    val code: String,
    val testId: TestId,
    val parameterCode: String,
)
