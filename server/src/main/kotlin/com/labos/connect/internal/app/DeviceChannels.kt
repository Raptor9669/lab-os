package com.labos.connect.internal.app

import com.labos.platform.DeviceId

/** The channels open on this server, for use cases that change what a connected device should do. */
internal interface DeviceChannels {
    /** Sends [device] its waiting jobs now, if its channel is open on this server. */
    fun wake(device: DeviceId)

    /** Closes [device]'s channel, if it is open on this server, with [code] from the protocol. */
    fun disconnect(
        device: DeviceId,
        code: Int,
        reason: String,
    )
}
