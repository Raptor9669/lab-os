package com.labos.instruments

import com.labos.catalog.TestVersionId
import com.labos.orders.OrderItemId
import com.labos.specimen.SpecimenId
import java.time.Instant

/**
 * A result an analyzer sent for a parameter of an ordered test, as received: every field the
 * exact text of the analyzer's record.
 */
data class InstrumentResult(
    val id: InstrumentResultId,
    val analyzerId: AnalyzerId,
    val specimenId: SpecimenId,
    val orderItemId: OrderItemId,
    val testVersionId: TestVersionId,
    /** The parameter's code within the test. */
    val parameterCode: String,
    val value: String,
    val units: String,
    val referenceRange: String,
    val flags: String,
    /** The analyzer's result status, such as F for final or C for a correction. */
    val status: String,
    /** When the agent received the message the result came in. */
    val receivedAt: Instant,
)

/**
 * The results analyzers sent, for the module that records results. It checks no permission: the
 * use case calling it has checked its own.
 */
interface InstrumentResults {
    /** The received result [id], or null when the lab has none: one never announced is never found. */
    fun find(id: InstrumentResultId): InstrumentResult?

    /** Those of [ids] the lab received, by ID, such as the values LIS verification compares (ADR-085). */
    fun find(ids: Collection<InstrumentResultId>): Map<InstrumentResultId, InstrumentResult>
}
