package com.labos.connect.internal.web

import com.labos.connect.internal.app.EnrolDevice
import com.labos.connect.internal.ca.Pem
import com.labos.connect.internal.channel.ChannelConnector
import com.labos.connect.protocol.Channel
import com.labos.connect.protocol.EnrolmentRequest
import com.labos.connect.protocol.EnrolmentResponse
import com.labos.connect.protocol.ProtocolCodec
import com.labos.connect.protocol.ProtocolViolation
import com.labos.platform.InvalidInput
import com.labos.platform.NoPermissionRequired
import jakarta.servlet.http.HttpServletRequest
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RestController

/**
 * Where a Lab Connect agent enrols (REQ-CONN-001, guide §11.2): the lab's ID, the lab admin's
 * one-time code and a certificate request in, the device's certificate and where to connect out.
 * The bodies are the protocol's (contracts/lab-connect/v1), read and written by the codec the
 * agent shares, not the staff API's.
 */
@RestController
internal class EnrolmentController(
    private val enrolDevice: EnrolDevice,
    private val connector: ChannelConnector,
) {
    private val codec = ProtocolCodec()

    @NoPermissionRequired("No staff member calls it: the one-time code is the credential, which the use case checks")
    @PostMapping(Channel.ENROLMENT_PATH, consumes = [MediaType.APPLICATION_JSON_VALUE], produces = [MediaType.APPLICATION_JSON_VALUE])
    fun enrol(
        @RequestBody body: String,
        request: HttpServletRequest,
    ): ResponseEntity<String> {
        val enrolment =
            try {
                codec.read(body, EnrolmentRequest::class.java)
            } catch (_: ProtocolViolation) {
                // Not echoed: Jackson's message can quote what was sent.
                throw InvalidInput("CONNECT_ENROLMENT_INVALID", "Not an enrolment request")
            }
        val enrolled = enrolDevice.enrol(enrolment.lab, enrolment.code, enrolment.csr, request.remoteAddr)
        val response =
            EnrolmentResponse(
                deviceId = enrolled.deviceId.value,
                certificate = enrolled.certificate,
                channelUrl = connector.url().toString(),
                channelTrust = connector.trust()?.let { Pem.write(it) },
            )
        return ResponseEntity.status(HttpStatus.CREATED).contentType(MediaType.APPLICATION_JSON).body(codec.write(response))
    }
}
