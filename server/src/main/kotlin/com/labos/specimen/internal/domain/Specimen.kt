package com.labos.specimen.internal.domain

import com.labos.catalog.CollectionTiming
import com.labos.catalog.SampleTemperature
import com.labos.catalog.Tube
import com.labos.orders.OrderItemId
import com.labos.orders.VisitId
import com.labos.platform.SiteId
import com.labos.platform.UserId
import com.labos.specimen.SampleRemark
import com.labos.specimen.SpecimenId
import java.time.Instant

/**
 * The last step recorded for a sample (guide §22.13), in the order they come: a received sample is
 * accepted or rejected (ADR-063), and an accepted one stored; either is disposed of (ADR-064).
 */
internal enum class SpecimenStatus(
    val code: String,
) {
    LABELLED("labelled"),
    COLLECTED("collected"),

    /** Sent to the lab, which hasn't received it yet; a sample taken where it is tested skips it (ADR-111). */
    IN_TRANSIT("in-transit"),
    RECEIVED("received"),
    ACCEPTED("accepted"),
    REJECTED("rejected"),
    STORED("stored"),
    DISPOSED("disposed"),
    ;

    companion object {
        fun fromCode(code: String): SpecimenStatus = entries.first { it.code == code }
    }
}

/** How a sample's steps were recorded (guide §6.2). */
internal enum class EntryMode(
    val code: String,
) {
    /** As they happened. */
    LIVE("live"),

    /** After an outage, from the paper form, with their real times (ADR-092). */
    BACK_ENTRY("back_entry"),
    ;

    companion object {
        fun fromCode(code: String): EntryMode = entries.first { it.code == code }
    }
}

/** When a step was recorded, and by whom. */
internal data class Step(
    val at: Instant,
    val by: UserId?,
)

/** When and by whom a sample was sent to the lab, and what it was kept at on the way (ADR-111). */
internal data class Sending(
    val sent: Step,
    val temperature: SampleTemperature,
)

/** A tube, from its label on: where and for which visit, what it is collected in, and the tests it carries. */
internal data class Specimen(
    val id: SpecimenId,
    val siteId: SiteId,
    val sampleId: SampleId,
    val visitId: VisitId,
    /** Its place among the visit's samples, from 1, in the order of draw. */
    val position: Int,
    val tube: Tube,
    val items: List<OrderItemId>,
    val status: SpecimenStatus,
    val labelled: Step,
    val collected: Step? = null,
    /** Its sending to the lab, if it was sent. */
    val sending: Sending? = null,
    val received: Step? = null,
    val accepted: Step? = null,
    /** What was wrong with it when it was accepted, which its aliquots share (ADR-145). */
    val remarks: List<SampleRemark> = emptyList(),
    /** Why and when it was rejected, and its recollection task, once rejected. */
    val rejection: Rejection? = null,
    /** The rejected sample it was labelled to recollect, if it was. */
    val recollectionOf: SampleRef? = null,
    /** Where it is stored, while it is (ADR-064). */
    val storage: Storage? = null,
    /** Its disposal, once disposed of. */
    val disposal: Disposal? = null,
    /** The sample it was poured from, if it is an aliquot (ADR-065). */
    val aliquotOf: SampleRef? = null,
    /** The aliquots poured from it, in the order poured. */
    val aliquots: List<SampleRef> = emptyList(),
    /** When it is to be taken, for tests where it matters, such as fasting (ADR-130); null when any time will do. */
    val timing: CollectionTiming? = null,
    /** Whether it was recorded as it happened, or entered after an outage with its real times (ADR-092). */
    val entryMode: EntryMode = EntryMode.LIVE,
    /** When a back-entered sample was entered; null for one recorded live. */
    val recordedAt: Instant? = null,
) {
    init {
        require(remarks.isEmpty() || accepted != null) { "Remarks are made as a sample is accepted" }
        require((entryMode == EntryMode.BACK_ENTRY) == (recordedAt != null)) { "A back-entered sample has when it was entered" }
    }

    /** This sample once [step] is [recorded] for it, with [remarks] when it is accepted with any. */
    fun after(
        step: SpecimenStep,
        recorded: Step,
        remarks: Set<SampleRemark> = emptySet(),
    ): Specimen =
        when (step) {
            SpecimenStep.COLLECTION -> copy(status = step.reaches, collected = recorded)
            SpecimenStep.RECEIPT -> copy(status = step.reaches, received = recorded)
            SpecimenStep.ACCEPTANCE -> copy(status = step.reaches, accepted = recorded, remarks = remarks.sorted())
        }
}

/** A step staff record for a sample, which must have one of the statuses [follows] to take it. */
internal enum class SpecimenStep(
    val follows: Set<SpecimenStatus>,
    val reaches: SpecimenStatus,
    /** The audit action that records it. */
    val action: String,
) {
    COLLECTION(setOf(SpecimenStatus.LABELLED), SpecimenStatus.COLLECTED, "specimen.sample.collected"),
    RECEIPT(setOf(SpecimenStatus.COLLECTED, SpecimenStatus.IN_TRANSIT), SpecimenStatus.RECEIVED, "specimen.sample.received"),
    ACCEPTANCE(setOf(SpecimenStatus.RECEIVED), SpecimenStatus.ACCEPTED, "specimen.sample.accepted"),
}

/**
 * How a visit's tests go into tubes (plan §3.3, ADR-041): one tube for each tube type, in the CLSI
 * GP41 order of draw, then the urine and stool containers; a test whose tube is other has its own.
 * Tests at different timings never share a tube (ADR-130): each timing is a draw of its own, in the
 * order they come. A test at any time goes in the first draw's tubes, so nobody is pricked for it
 * again.
 */
internal object OrderOfDraw {
    private val ORDER = listOf(Tube.CITRATE, Tube.SERUM, Tube.HEPARIN, Tube.EDTA, Tube.FLUORIDE, Tube.URINE, Tube.STOOL, Tube.OTHER)

    /** A tube to label, with the items it carries. */
    data class PlannedTube(
        val tube: Tube,
        val items: List<OrderItemId>,
        val timing: CollectionTiming? = null,
    )

    /** A test to collect for: the tube it needs, and when, if it matters. */
    data class ToCollect(
        val item: OrderItemId,
        val tube: Tube,
        val timing: CollectionTiming? = null,
    )

    /** The tubes for [items], which come in the visit's order. */
    fun plan(items: List<ToCollect>): List<PlannedTube> {
        val firstDraw = items.mapNotNull { it.timing }.minOrNull()
        // The earliest timed tube of each type, which a test of that tube at any time shares.
        val shared =
            items
                .filter { it.tube != Tube.OTHER }
                .groupBy({ it.tube }, { it.timing })
                .mapValues { (_, timings) -> timings.filterNotNull().minOrNull() }
        val order = compareBy<Draw, CollectionTiming?>(nullsFirst()) { it.timing ?: firstDraw }.thenBy { ORDER.indexOf(it.tube) }
        return items
            .groupBy({ Draw(it.tube, it.timing ?: shared[it.tube]) }, { it.item })
            .entries
            .sortedWith(compareBy(order) { it.key })
            .flatMap { (draw, carried) ->
                val together = if (draw.tube == Tube.OTHER) carried.map(::listOf) else listOf(carried)
                together.map { PlannedTube(draw.tube, it, draw.timing) }
            }
    }

    /** One tube type at one time. */
    private data class Draw(
        val tube: Tube,
        val timing: CollectionTiming?,
    )
}
