package com.labos.platform.internal.web

import com.labos.platform.Actor
import com.labos.platform.ActorContext
import com.labos.platform.Idempotency
import com.labos.platform.IdempotentResponse
import com.labos.platform.NoPermissionRequired
import com.labos.platform.Purpose
import com.labos.platform.Requires
import com.labos.platform.SiteId
import com.labos.platform.TenantToken
import com.labos.platform.atUtc
import com.labos.platform.execute
import com.labos.platform.internal.PlatformPermissions
import com.labos.platform.internal.app.DeviceNotEnrolled
import com.labos.platform.internal.app.DeviceShifts
import com.labos.platform.internal.app.SharedDeviceDetails
import com.labos.platform.internal.app.SharedDeviceForm
import com.labos.platform.internal.app.SharedDevices
import com.labos.platform.internal.app.ShiftOwner
import com.labos.platform.internal.policy.PolicyService
import com.labos.platform.internal.security.SharedDeviceCookies
import com.labos.platform.internal.security.SignInProperties
import com.labos.platform.internal.security.StaffAuthentications
import com.labos.platform.internal.security.StaffPrincipal
import com.labos.platform.internal.web.api.SharedPcsApi
import com.labos.platform.internal.web.api.model.NewSharedDevice
import com.labos.platform.internal.web.api.model.SharedDevice
import com.labos.platform.internal.web.api.model.SharedDeviceList
import com.labos.platform.internal.web.api.model.ShiftHolder
import com.labos.platform.internal.web.api.model.ShiftPin
import com.labos.platform.internal.web.api.model.ShiftUnlock
import com.labos.platform.internal.web.api.model.StaffSession
import com.labos.platform.internal.web.api.model.ThisDevice
import com.labos.platform.internal.web.api.model.YourShift
import org.springframework.http.ResponseEntity
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.web.bind.annotation.RestController
import java.util.UUID
import com.labos.platform.internal.app.ThisDevice as ThisDeviceDetails
import com.labos.platform.internal.app.YourShift as YourShiftDetails

/** Shared PCs, which the lab admin enrols, and the PIN shifts on them (ADR-060, guide §8.3). */
@RestController
internal class SharedDeviceController(
    private val devices: SharedDevices,
    private val shifts: DeviceShifts,
    private val idempotency: Idempotency,
    private val cookies: SharedDeviceCookies,
    private val authentications: StaffAuthentications,
    private val policy: PolicyService,
    private val signIn: SignInProperties,
) : SharedPcsApi {
    @Requires(PlatformPermissions.MANAGE_DEVICES, Purpose.STATUTORY)
    override fun listSharedDevices(): ResponseEntity<SharedDeviceList> =
        ResponseEntity.ok(
            SharedDeviceList(
                devices.inUse().map {
                    it.toView()
                },
            ),
        )

    @Requires(PlatformPermissions.MANAGE_DEVICES, Purpose.STATUTORY)
    override fun enrolSharedDevice(
        idempotencyKey: UUID,
        newSharedDevice: NewSharedDevice,
    ): ResponseEntity<SharedDevice> {
        var issued: TenantToken? = null
        val response =
            idempotency.execute(idempotencyKey, ENROL_OPERATION, newSharedDevice) {
                val enrolled = devices.enrol(SharedDeviceForm(newSharedDevice.name, SiteId(newSharedDevice.siteId)))
                issued = enrolled.token
                IdempotentResponse.created(enrolled.device.toView())
            }
        // A stored response can't carry the cookie again, so a retry gives the same PC a fresh token.
        cookies.give(issued ?: devices.reissue(response.body.id))
        return response.toResponseEntity()
    }

    @Requires(PlatformPermissions.MANAGE_DEVICES, Purpose.STATUTORY)
    override fun retireSharedDevice(deviceId: UUID): ResponseEntity<SharedDevice> = ResponseEntity.ok(devices.retire(deviceId).toView())

    @SharedDeviceCredential("The lock screen has no session: the PC's cookie is the credential, which the use case checks")
    override fun getThisDevice(): ResponseEntity<ThisDevice> {
        val owner = if (signedIn()) owner() else null
        return ResponseEntity.ok(shifts.thisDevice(token(), owner).toView())
    }

    @NoPermissionRequired("Every signed-in staff member may set their own PIN on a shared PC after a full sign-in")
    override fun startShift(
        shiftPin: ShiftPin,
    ): ResponseEntity<YourShift> = ResponseEntity.ok(shifts.start(token(), owner(), shiftPin.pin).toView())

    @NoPermissionRequired("Every signed-in staff member may end their own shift on a shared PC")
    override fun endShift(): ResponseEntity<Unit> {
        shifts.end(token(), owner())
        return ResponseEntity.noContent().build()
    }

    @SharedDeviceCredential("Switching back has no session yet: the PC's cookie and the person's PIN are the credentials")
    override fun unlockShift(shiftUnlock: ShiftUnlock): ResponseEntity<StaffSession> {
        val unlocked = shifts.unlock(token(), shiftUnlock.shiftId, shiftUnlock.pin)
        authentications.startShiftSession(unlocked)
        val membership = checkNotNull(unlocked.identity.current)
        val permissions = ActorContext.runAs(Actor.user(membership.userId)) { policy.permissionsOfCurrentActor() }
        return ResponseEntity.ok(unlocked.identity.toSessionView(permissions))
    }

    private fun token(): TenantToken = cookies.current() ?: throw DeviceNotEnrolled()

    private fun signedIn(): Boolean = SecurityContextHolder.getContext().authentication?.principal is StaffPrincipal

    /** The signed-in person; their session works for a lab, or the request has no tenant and the PC opens nothing. */
    private fun owner(): ShiftOwner {
        val staff = authentications.current()
        val membership = staff.current ?: throw DeviceNotEnrolled()
        return ShiftOwner(
            membership.userId,
            staff.signedInAt,
            staff.signedInAt.plus(signIn.maxSessionLifetime),
            authentications.isFullSignIn(),
        )
    }

    private fun SharedDeviceDetails.toView() =
        SharedDevice(
            id = id,
            name = name,
            siteId = siteId.value,
            enrolledAt = enrolledAt.atUtc(),
            openShifts = openShifts,
            retiredAt = retiredAt?.atUtc(),
        )

    private fun ThisDeviceDetails.toView() =
        ThisDevice(
            id = id,
            name = name,
            shifts = shifts.map { ShiftHolder(shiftId = it.shiftId, displayName = it.displayName, triesLeft = it.triesLeft) },
            yourShift = yourShift?.toView(),
            pinSession = pinSession,
        )

    private fun YourShiftDetails.toView() = YourShift(shiftId = shiftId, endsAt = endsAt.atUtc(), fromThisSignIn = fromThisSignIn)

    private companion object {
        const val ENROL_OPERATION = "platform.device.enrol"
    }
}
