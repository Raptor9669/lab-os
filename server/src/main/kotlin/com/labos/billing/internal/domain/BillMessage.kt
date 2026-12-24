package com.labos.billing.internal.domain

import com.labos.billing.BillId
import com.labos.integration.MessageChannel
import com.labos.platform.UserId
import java.time.Instant
import java.util.UUID

/** A message that told a patient what their bill came to (ADR-159). */
internal data class BillMessage(
    val id: UUID,
    val billId: BillId,
    val channel: MessageChannel,
    val messageId: UUID,
    val at: Instant,
    val by: UserId,
)
