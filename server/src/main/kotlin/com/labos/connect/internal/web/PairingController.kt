package com.labos.connect.internal.web

import com.labos.connect.internal.app.PairSigningHelper
import com.labos.connect.internal.ca.Pem
import com.labos.connect.internal.channel.ChannelConnector
import com.labos.connect.internal.domain.PairingRefused
import com.labos.connect.protocol.Channel
import com.labos.connect.protocol.PairingRequest
import com.labos.connect.protocol.PairingResult
import com.labos.connect.protocol.PairingStatus
import com.labos.connect.protocol.ProtocolCodec
import com.labos.connect.protocol.ProtocolViolation
import com.labos.platform.InvalidInput
import com.labos.platform.NoPermissionRequired
import com.labos.platform.ResourceNotFound
import jakarta.servlet.http.HttpServletRequest
import org.springframework.http.CacheControl
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RestController
import java.util.UUID

/**
 * Where a signing helper pairs (REQ-CONN-008, ADR-049): it starts a pairing for its lab with a
 * certificate request, shows the code it gets, and asks where the pairing stands until a signatory
 * has entered the code, when it gets its certificate and where to connect. The bodies are the
 * protocol's (contracts/lab-connect/v1), read and written by the codec the helper shares.
 */
@RestController
internal class PairingController(
    private val pairSigningHelper: PairSigningHelper,
    private val connector: ChannelConnector,
) {
    private val codec = ProtocolCodec()

    @NoPermissionRequired("No staff member calls it: the helper starts a pairing, which a signatory completes in the staff web")
    @PostMapping(Channel.PAIRING_PATH, consumes = [MediaType.APPLICATION_JSON_VALUE], produces = [MediaType.APPLICATION_JSON_VALUE])
    fun start(
        @RequestBody body: String,
        request: HttpServletRequest,
    ): ResponseEntity<String> {
        val pairing =
            try {
                codec.read(body, PairingRequest::class.java)
            } catch (_: ProtocolViolation) {
                // Not echoed: Jackson's message can quote what was sent.
                throw InvalidInput("CONNECT_PAIRING_INVALID", "Not a pairing request")
            }
        val started = pairSigningHelper.start(pairing.lab, pairing.csr, request.remoteAddr) ?: throw PairingRefused()
        return ResponseEntity.status(HttpStatus.CREATED).contentType(MediaType.APPLICATION_JSON).body(codec.write(started))
    }

    @NoPermissionRequired("No staff member calls it: the pairing's ID is the helper's, and the certificate is of use only with its key")
    @GetMapping("${Channel.PAIRING_PATH}/{lab}/{pairingId}", produces = [MediaType.APPLICATION_JSON_VALUE])
    fun check(
        @PathVariable lab: String,
        @PathVariable pairingId: UUID,
        request: HttpServletRequest,
    ): ResponseEntity<String> {
        val state = pairSigningHelper.check(lab, pairingId, request.remoteAddr) ?: throw ResourceNotFound("pairing")
        val result =
            if (state.status == PairingStatus.PAIRED) {
                PairingResult(
                    status = state.status,
                    deviceId = state.deviceId?.value,
                    certificate = state.certificate,
                    channelUrl = connector.url().toString(),
                    channelTrust = connector.trust()?.let { Pem.write(it) },
                )
            } else {
                PairingResult(state.status)
            }
        return ResponseEntity
            .ok()
            .cacheControl(CacheControl.noStore())
            .contentType(MediaType.APPLICATION_JSON)
            .body(codec.write(result))
    }
}
