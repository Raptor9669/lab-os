package com.labos.platform.internal.web

import com.labos.platform.Purpose
import com.labos.platform.Requires
import com.labos.platform.atUtc
import com.labos.platform.internal.PlatformPermissions
import com.labos.platform.internal.events.UndeliveredEvents
import com.labos.platform.internal.web.api.OpsUndeliveredEventsApi
import com.labos.platform.internal.web.api.model.UndeliveredEvent
import com.labos.platform.internal.web.api.model.UndeliveredEventList
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.RestController
import java.util.UUID

/** Events given up on, for our own team (contract: contracts/openapi/platform/platform.yaml, ADR-150). */
@RestController
internal class UndeliveredEventController(
    private val events: UndeliveredEvents,
) : OpsUndeliveredEventsApi {
    @Requires(PlatformPermissions.RECOVER_EVENTS, Purpose.SUPPORT)
    override fun listUndeliveredEvents(): ResponseEntity<UndeliveredEventList> =
        events.oldest().let { listed ->
            ResponseEntity.ok(
                UndeliveredEventList(
                    listed.items.map { UndeliveredEvent(it.id, it.lab.value, it.event, it.listener, it.publishedAt.atUtc(), it.labName) },
                    listed.more,
                ),
            )
        }

    @Requires(PlatformPermissions.RECOVER_EVENTS, Purpose.SUPPORT)
    override fun retryUndeliveredEvent(eventId: UUID): ResponseEntity<Unit> {
        events.retry(eventId)
        return ResponseEntity.noContent().build()
    }
}
