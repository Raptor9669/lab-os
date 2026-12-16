package com.labos.connect.internal.web

import com.labos.connect.internal.ConnectPermissions
import com.labos.connect.internal.app.HelperState
import com.labos.connect.internal.app.ManageSigningHelpers
import com.labos.connect.internal.app.PairSigningHelper
import com.labos.connect.internal.domain.Presence
import com.labos.connect.internal.web.api.SigningHelpersApi
import com.labos.connect.internal.web.api.model.DeviceStatus
import com.labos.connect.internal.web.api.model.MySigningHelpers
import com.labos.connect.internal.web.api.model.NewSigningHelper
import com.labos.connect.internal.web.api.model.Signatory
import com.labos.connect.internal.web.api.model.SigningHelper
import com.labos.connect.internal.web.api.model.SigningHelperList
import com.labos.platform.DeviceId
import com.labos.platform.Idempotency
import com.labos.platform.IdempotentResponse
import com.labos.platform.Requires
import com.labos.platform.StaffNames
import com.labos.platform.atUtc
import com.labos.platform.execute
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.RestController
import java.util.UUID

/** Signatories' signing helpers (contract: contracts/openapi/connect/connect.yaml, ADR-049). */
@RestController
internal class SigningHelperController(
    private val pairSigningHelper: PairSigningHelper,
    private val manage: ManageSigningHelpers,
    private val staffNames: StaffNames,
    private val idempotency: Idempotency,
) : SigningHelpersApi {
    @Requires(ConnectPermissions.PAIR_SIGNING_HELPERS)
    override fun listMySigningHelpers(): ResponseEntity<MySigningHelpers> =
        manage.mine().let { mine -> ResponseEntity.ok(MySigningHelpers(mine.lab, views(mine.helpers))) }

    @Requires(ConnectPermissions.VIEW_DEVICES)
    override fun listSigningHelpers(): ResponseEntity<SigningHelperList> = ResponseEntity.ok(SigningHelperList(views(manage.all())))

    @Requires(ConnectPermissions.PAIR_SIGNING_HELPERS)
    override fun pairSigningHelper(
        idempotencyKey: UUID,
        newSigningHelper: NewSigningHelper,
    ): ResponseEntity<SigningHelper> =
        idempotency
            .execute(idempotencyKey, PAIR, newSigningHelper) {
                val helper = pairSigningHelper.pair(newSigningHelper.code, newSigningHelper.name)
                IdempotentResponse.created(views(listOf(HelperState(helper, Presence.OFFLINE))).single())
            }.toResponseEntity()

    @Requires(ConnectPermissions.PAIR_SIGNING_HELPERS)
    override fun revokeMySigningHelper(deviceId: UUID): ResponseEntity<SigningHelper> =
        ResponseEntity.ok(views(listOf(manage.revokeOwn(DeviceId(deviceId)))).single())

    @Requires(ConnectPermissions.REVOKE_DEVICES)
    override fun revokeSigningHelper(deviceId: UUID): ResponseEntity<SigningHelper> =
        ResponseEntity.ok(views(listOf(manage.revokeAny(DeviceId(deviceId)))).single())

    private fun views(states: List<HelperState>): List<SigningHelper> {
        val names = staffNames.of(states.map { it.helper.userId }.toSet())
        return states.map { (helper, presence) ->
            SigningHelper(
                id = helper.id.value,
                name = helper.name,
                signatory = Signatory(helper.userId.value, names[helper.userId].orEmpty()),
                status =
                    when (presence) {
                        Presence.ONLINE -> DeviceStatus.ONLINE
                        Presence.OFFLINE -> DeviceStatus.OFFLINE
                        Presence.REVOKED -> DeviceStatus.REVOKED
                    },
                pairedAt = helper.pairedAt.atUtc(),
                helperVersion = helper.helperVersion,
                lastSeenAt = helper.lastSeenAt?.atUtc(),
                revokedAt = helper.revokedAt?.atUtc(),
            )
        }
    }

    private companion object {
        const val PAIR = "connect.signing-helpers.pair"
    }
}
