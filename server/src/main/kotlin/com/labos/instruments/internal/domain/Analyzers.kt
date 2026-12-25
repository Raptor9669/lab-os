package com.labos.instruments.internal.domain

import com.labos.catalog.TestId
import com.labos.connect.protocol.AnalyzerSetup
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

/** How a device reaches an analyzer. */
enum class LinkMode(
    val code: String,
) {
    /** The device connects to the analyzer. */
    CONNECT("connect"),

    /** The analyzer connects to the device, which accepts it from the analyzer's address only. */
    LISTEN("listen"),

    /** The analyzer is on a serial port of the device's PC (ADR-124). */
    SERIAL("serial"),
    ;

    companion object {
        fun fromCode(code: String): LinkMode? = entries.firstOrNull { it.code == code }
    }
}

/** A serial line's parity bit. */
enum class Parity(
    val code: String,
) {
    NONE("none"),
    ODD("odd"),
    EVEN("even"),
    ;

    companion object {
        fun fromCode(code: String): Parity = entries.first { it.code == code }
    }
}

/** How each end of a serial line tells the other to wait. */
enum class FlowControl(
    val code: String,
) {
    NONE("none"),
    RTS_CTS("rts-cts"),
    XON_XOFF("xon-xoff"),
    ;

    companion object {
        fun fromCode(code: String): FlowControl = entries.first { it.code == code }
    }
}

/** Where an analyzer is, for the device that reaches it. */
sealed interface Link {
    val mode: LinkMode

    /**
     * On the lab's network; [listens] when the analyzer connects to the device rather than the device
     * to it. [ordersPort] is where it takes the tests it is told, on a connection of their own (ADR-134).
     */
    data class Network(
        val listens: Boolean,
        val host: String,
        val port: Int,
        val ordersPort: Int? = null,
    ) : Link {
        override val mode: LinkMode get() = if (listens) LinkMode.LISTEN else LinkMode.CONNECT
    }

    /** On a serial port of the device's PC, with the line as the analyzer is set. */
    data class Serial(
        val port: String,
        val baudRate: Int,
        val dataBits: Int,
        val parity: Parity,
        val stopBits: Int,
        val flowControl: FlowControl,
    ) : Link {
        override val mode: LinkMode get() = LinkMode.SERIAL
    }
}

/** How the lab admin set up an analyzer: what it is, the device that reaches it, how, and its dialect. */
data class AnalyzerSettings(
    val name: String,
    val make: String,
    val model: String,
    val deviceId: DeviceId,
    val link: Link,
    val dialect: String,
) {
    /** These settings tidied, or [InvalidInput] naming every field that is wrong. */
    fun validated(): AnalyzerSettings {
        val tidy = copy(name = name.trim(), make = make.trim(), model = model.trim(), link = link.tidy())
        val wrong =
            listOfNotNull(
                "name".takeUnless { tidy.name.length in 1..MAX_TEXT },
                "make".takeUnless { tidy.make.length in 1..MAX_TEXT },
                "model".takeUnless { tidy.model.length in 1..MAX_TEXT },
                "dialect".takeUnless { dialect in AnalyzerSetup.dialects },
            ) + wrong(tidy.link) + wrongForOrders(tidy.link)
        if (wrong.isNotEmpty()) throw invalid(wrong)
        return tidy
    }

    private fun Link.tidy(): Link =
        when (this) {
            is Link.Network -> copy(host = host.trim())

            // Windows takes com3 for COM3, so they are one port.
            is Link.Serial -> copy(port = port.trim().let { if (it.startsWith("com", ignoreCase = true)) it.uppercase() else it })
        }

    private fun wrong(link: Link): List<String> =
        when (link) {
            is Link.Network -> {
                listOfNotNull("host".takeUnless { isHost(link.host) }, "port".takeUnless { link.port in 1..MAX_PORT })
            }

            is Link.Serial -> {
                listOfNotNull(
                    "serialPort".takeUnless { SERIAL_PORT.matches(link.port) },
                    "baudRate".takeUnless { link.baudRate in BAUD_RATES },
                    "dataBits".takeUnless { link.dataBits in DATA_BITS },
                    "stopBits".takeUnless { link.stopBits in STOP_BITS },
                )
            }
        }

    /** An analyzer whose dialect tells it its tests connects to the device, and has a port for them; no other has (ADR-134). */
    private fun wrongForOrders(link: Link): List<String> {
        val port = (link as? Link.Network)?.ordersPort
        if (!AnalyzerSetup.takesOrders(dialect)) return listOfNotNull("ordersPort".takeIf { port != null })
        return listOfNotNull(
            "mode".takeUnless { link.mode == LinkMode.LISTEN },
            "ordersPort".takeUnless { port != null && port in 1..MAX_PORT },
        )
    }

    /** Numbers and dots alone are an address, never a name, so they must be one an analyzer can have. */
    private fun isHost(text: String): Boolean = HOST.matches(text) && (!NUMERIC.matches(text) || IPV4.matches(text))

    companion object {
        /** The refusal of settings whose [fields] are wrong. */
        fun invalid(fields: List<String>): InvalidInput =
            InvalidInput("INSTRUMENTS_ANALYZER_INVALID", "The analyzer's settings are invalid", fields.map { FieldError(it, "Format") })

        private const val MAX_TEXT = 80
        private const val MAX_PORT = 65535
        private val BAUD_RATES = setOf(300, 600, 1200, 2400, 4800, 9600, 19200, 38400, 57600, 115200)
        private val DATA_BITS = 7..8
        private val STOP_BITS = 1..2

        /** A host name or an IPv4 address on the lab's network. */
        private val HOST =
            Regex("^(?=.{1,253}$)[A-Za-z0-9]([A-Za-z0-9-]{0,61}[A-Za-z0-9])?(\\.[A-Za-z0-9]([A-Za-z0-9-]{0,61}[A-Za-z0-9])?)*$")

        private val NUMERIC = Regex("^[0-9.]+$")
        private val IPV4 = Regex("^(25[0-5]|2[0-4][0-9]|1?[0-9]?[0-9])(\\.(25[0-5]|2[0-4][0-9]|1?[0-9]?[0-9])){3}$")

        /** A serial port as Windows names it, or a terminal device of Linux or macOS and nothing else under /dev. */
        private val SERIAL_PORT =
            Regex("^(COM[1-9][0-9]{0,2}|/dev/(tty|cu\\.)[A-Za-z0-9._-]{1,80}|/dev/serial/by-id/[A-Za-z0-9._:-]{1,200})$")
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
    /** The unit its values are in when the analyzer sends none, as the lab found it set; null when nobody said (ADR-127). */
    val unitWhenNone: String?,
    /** The parameter's unit when the mapping was drafted; null for one without. */
    val unit: String?,
    /** How the analyzer writes [unit], where it isn't as the lab does, such as `m[IU]/L` for `mIU/L` (ADR-144). */
    val unitSpellings: List<String>,
    val status: MappingStatus,
    val createdAt: Instant,
    val approvedAt: Instant?,
    val retiredAt: Instant?,
    val version: Int,
) {
    companion object {
        /** The longest code an analyzer sends for a test. */
        const val MAX_CODE = 40

        /** The most spellings of a unit, and the longest. */
        const val MAX_SPELLINGS = 5
        const val MAX_SPELLING = 40
    }
}

/** An analyzer's approved code for a parameter of a test. */
data class MappedCode(
    val mappingId: UUID,
    val code: String,
    val testId: TestId,
    val parameterCode: String,
    /** The parameter's unit, and the analyzer's approved spellings of it. */
    val unit: String? = null,
    val unitSpellings: List<String> = emptyList(),
)
