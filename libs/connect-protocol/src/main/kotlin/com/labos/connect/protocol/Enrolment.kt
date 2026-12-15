package com.labos.connect.protocol

import com.fasterxml.jackson.annotation.JsonInclude
import java.util.UUID

/**
 * What the agent sends to `POST /connect/v1/enrolments` to enrol (implementation guide §11.2,
 * ADR-042): the lab's ID and the lab admin's one-time code, as typed into the installer, and a
 * certificate request for the key pair it made.
 */
data class EnrolmentRequest(
    /** The lab's ID: the slug its staff sign in with. */
    val lab: String,
    val code: String,
    /** A PKCS #10 certificate request, in PEM. */
    val csr: String,
)

/** The answer to an [EnrolmentRequest] the cloud accepted. */
data class EnrolmentResponse(
    val deviceId: UUID,
    /** The device's certificate, then the device CA's, in PEM. */
    val certificate: String,
    /** Where the agent opens the channel, such as `wss://connect.example.in/connect/v1/channel`. */
    val channelUrl: String,
    /**
     * The certificate to trust for the channel's TLS, in PEM, when the server ends TLS itself with
     * a certificate of its own CA, as in development. Absent when the channel's certificate is a
     * public one, which the agent checks against the system's trusted CAs.
     */
    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    val channelTrust: String? = null,
)
