package com.labos.specimen.internal.domain

import com.labos.catalog.Tube
import com.labos.orders.OrderItemId
import com.labos.orders.VisitId
import com.labos.platform.SiteId
import com.labos.platform.UserId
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
    val received: Step? = null,
    val accepted: Step? = null,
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
    /** Whether it was recorded as it happened, or entered after an outage with its real times (ADR-092). */
    val entryMode: EntryMode = EntryMode.LIVE,
    /** When a back-entered sample was entered; null for one recorded live. */
    val recordedAt: Instant? = null,
) {
    init {
        require((entryMode == EntryMode.BACK_ENTRY) == (recordedAt != null)) { "A back-entered sample has when it was entered" }
    }

    /** This sample once [step] is [recorded] for it. */
    fun after(
        step: SpecimenStep,
        recorded: Step,
    ): Specimen =
        when (step) {
            SpecimenStep.COLLECTION -> copy(status = step.reaches, collected = recorded)
            SpecimenStep.RECEIPT -> copy(status = step.reaches, received = recorded)
            SpecimenStep.ACCEPTANCE -> copy(status = step.reaches, accepted = recorded)
        }
}

/** A step staff record for a sample, which it must have reached [follows] to take. */
internal enum class SpecimenStep(
    val follows: SpecimenStatus,
    val reaches: SpecimenStatus,
    /** The audit action that records it. */
    val action: String,
) {
    COLLECTION(SpecimenStatus.LABELLED, SpecimenStatus.COLLECTED, "specimen.sample.collected"),
    RECEIPT(SpecimenStatus.COLLECTED, SpecimenStatus.RECEIVED, "specimen.sample.received"),
    ACCEPTANCE(SpecimenStatus.RECEIVED, SpecimenStatus.ACCEPTED, "specimen.sample.accepted"),
}

/**
 * How a visit's tests go into tubes (plan §3.3, ADR-041): one tube for each tube type, in the CLSI
 * GP41 order of draw, then the urine and stool containers; a test whose tube is other has its own.
 */
internal object OrderOfDraw {
    private val ORDER = listOf(Tube.CITRATE, Tube.SERUM, Tube.HEPARIN, Tube.EDTA, Tube.FLUORIDE, Tube.URINE, Tube.STOOL, Tube.OTHER)

    /** A tube to label, with the items it carries. */
    data class PlannedTube(
        val tube: Tube,
        val items: List<OrderItemId>,
    )

    /** The tubes for [items], each with its tube, in the visit's order. */
    fun plan(items: List<Pair<OrderItemId, Tube>>): List<PlannedTube> =
        items
            .groupBy({ it.second }, { it.first })
            .toSortedMap(compareBy(ORDER::indexOf))
            .flatMap { (tube, carried) ->
                if (tube == Tube.OTHER) carried.map { PlannedTube(tube, listOf(it)) } else listOf(PlannedTube(tube, carried))
            }
}
