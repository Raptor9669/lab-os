package com.labos.connect.internal.web

import com.labos.connect.internal.ConnectPermissions
import com.labos.connect.internal.app.FindDevices
import com.labos.connect.internal.web.api.OpsDevicesApi
import com.labos.connect.internal.web.api.model.DeviceList
import com.labos.platform.Purpose
import com.labos.platform.Requires
import com.labos.platform.TenantId
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.RestController
import java.util.UUID

/** Each lab's devices, for our own team in the ops console (contract: contracts/openapi/connect/connect.yaml, ADR-035). */
@RestController
internal class OpsDeviceController(
    private val findDevices: FindDevices,
) : OpsDevicesApi {
    @Requires(ConnectPermissions.OVERSEE_DEVICES, Purpose.SUPPORT)
    override fun listLabDevices(labId: UUID): ResponseEntity<DeviceList> =
        ResponseEntity.ok(DeviceList(findDevices.devicesOfLab(TenantId(labId)).map { it.toView() }))
}
