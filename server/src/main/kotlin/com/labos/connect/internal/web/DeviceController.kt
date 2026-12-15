package com.labos.connect.internal.web

import com.labos.connect.internal.ConnectPermissions
import com.labos.connect.internal.app.FindDevices
import com.labos.connect.internal.app.MakeEnrolmentCode
import com.labos.connect.internal.app.RevokeDevice
import com.labos.connect.internal.web.api.DevicesApi
import com.labos.connect.internal.web.api.model.Device
import com.labos.connect.internal.web.api.model.DeviceList
import com.labos.connect.internal.web.api.model.EnrolmentCode
import com.labos.connect.internal.web.api.model.NewEnrolmentCode
import com.labos.platform.DeviceId
import com.labos.platform.Idempotency
import com.labos.platform.IdempotentResponse
import com.labos.platform.Requires
import com.labos.platform.SiteId
import com.labos.platform.execute
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.RestController
import java.util.UUID

/** The lab's devices and the codes they enrol with (contract: contracts/openapi/connect/connect.yaml, ADR-042). */
@RestController
internal class DeviceController(
    private val makeEnrolmentCode: MakeEnrolmentCode,
    private val revokeDevice: RevokeDevice,
    private val findDevices: FindDevices,
    private val idempotency: Idempotency,
) : DevicesApi {
    @Requires(ConnectPermissions.VIEW_DEVICES)
    override fun listDevices(): ResponseEntity<DeviceList> = ResponseEntity.ok(DeviceList(findDevices.devices().map { it.toView() }))

    /**
     * Makes the code once for the idempotency key. The code is the device's credential, so the
     * stored response leaves it out, and only the response that made it shows it.
     */
    @Requires(ConnectPermissions.ENROL_DEVICES)
    override fun createEnrolmentCode(
        idempotencyKey: UUID,
        newEnrolmentCode: NewEnrolmentCode,
    ): ResponseEntity<EnrolmentCode> {
        var shown: String? = null
        val response =
            idempotency.execute(idempotencyKey, CREATE_CODE, newEnrolmentCode) {
                val issued = makeEnrolmentCode.make(SiteId(newEnrolmentCode.siteId), newEnrolmentCode.deviceName)
                shown = issued.code.display
                IdempotentResponse.created(issued.toView(shown = false))
            }
        val code = shown?.takeUnless { response.replayed }
        return (code?.let { response.copy(body = response.body.copy(code = it)) } ?: response).toResponseEntity()
    }

    @Requires(ConnectPermissions.REVOKE_DEVICES)
    override fun revokeDevice(deviceId: UUID): ResponseEntity<Device> {
        val id = DeviceId(deviceId)
        revokeDevice.revoke(id)
        return ResponseEntity.ok(findDevices.device(id).toView())
    }

    private companion object {
        const val CREATE_CODE = "connect.enrolment-codes.create"
    }
}
