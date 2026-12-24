package com.labos.instruments

import java.time.Instant
import java.util.UUID

/** A quality-control value an analyzer sent, each field the exact text of its record. */
data class QcMeasurement(
    val id: InstrumentResultId,
    /** The record's place in its message. */
    val record: Int,
    /** The sample ID the analyzer gives the control. */
    val sampleId: String,
    /** The analyzer's code for what it measured. */
    val code: String,
    val value: String,
    val units: String,
    /** When the agent received the message. */
    val receivedAt: Instant,
)

/**
 * The quality-control values analyzers sent, for the module that checks them (ADR-123). It checks
 * no permission: the use case calling it has checked its own.
 */
interface QcMeasurements {
    /** Those of the instrument message [messageId], in the order it had them. */
    fun inMessage(messageId: UUID): List<QcMeasurement>
}
