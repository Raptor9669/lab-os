package com.labos.connect.protocol

import com.labos.astm.Dialects
import com.labos.astm.ResultLine
import java.time.Instant
import java.util.UUID

/** One message of every type, as each side sends it. The certificates are placeholders, not real ones. */
internal object Examples {
    val sentAt: Instant = Instant.parse("2026-12-15T05:30:00Z")
    private val requestId: UUID = UUID.fromString("01972b4e-6b1d-7c4e-9a10-3f2b1c0d9e8a")
    private val analyzer: UUID = UUID.fromString("01972b4e-0000-7000-8000-0000000000a1")
    private val certificate = pem("CERTIFICATE")
    private val csr = pem("CERTIFICATE REQUEST")

    val payloads: List<Payload> =
        listOf(
            Hello(agentVersion = "2027.05.1", protocolVersions = listOf(1)),
            Welcome(
                protocolVersion = 1,
                deviceId = UUID.fromString("01972b4e-0000-7000-8000-000000000001"),
                serverTime = sentAt,
                heartbeatSeconds = 30,
            ),
            Heartbeat,
            Ack.done(requestId),
            Ack.failed(requestId, "Printer 192.0.2.10:9100 refused the connection"),
            Print.of(PrinterAddress("192.0.2.10", 9100), "^XA^FDLabel^FS^XZ".toByteArray()),
            PrintDocument.of("Reception laser", "Tray 2", 2, "%PDF-1.7 report".toByteArray()),
            PrintDocument.of("Reception laser", null, 1, "%PDF-1.7 report".toByteArray()),
            CertificateRequest(csr),
            CertificateIssued(requestId, certificate + certificate),
            Analyzers(
                listOf(
                    AnalyzerSetup(
                        analyzer,
                        "Haematology 1",
                        AnalyzerLink(LinkMode.LISTEN, "192.0.2.20", 5100),
                        checkNotNull(Dialects.find("lis02-a2")),
                    ),
                    AnalyzerSetup(
                        requestId,
                        "Haematology 2",
                        AnalyzerLink(LinkMode.CONNECT, "192.0.2.21", 5100),
                        checkNotNull(Dialects.find("lis02-a2")),
                    ),
                    AnalyzerSetup.of(
                        requestId,
                        "Chemistry 1",
                        AnalyzerLink(LinkMode.SERIAL, serial = SerialSettings("COM3", 9600, 8, Parity.NONE, 1, FlowControl.RTS_CTS)),
                        "hl7-v2-obr",
                    ),
                    AnalyzerSetup.of(requestId, "Chemistry 2", AnalyzerLink(LinkMode.LISTEN, "192.0.2.22", 5101), "hl7-v2-spm"),
                    AnalyzerSetup.of(
                        requestId,
                        "Chemistry 3",
                        AnalyzerLink(LinkMode.LISTEN, "192.0.2.23", 5102, ordersPort = 6100),
                        "ihe-law",
                    ),
                ),
            ),
            Analyzers(emptyList()),
            OrderCache(listOf(OrderEntry(analyzer, "2612150001", listOf("WBC", "RBC"), sentAt.plusSeconds(259_200)))),
            AnalyzerMessage.of(
                analyzer,
                sentAt,
                "\u0002synthetic frames\u0003".toByteArray(),
                listOf(
                    ResultLine(4, "2612150001", "WBC", "7.50", "10*3/uL", "4.00-11.00", "N", "F", "20261215092812", "SYN-1", qc = false),
                ),
                listOf(HostQuery(2, "2612150002", emptyList())),
            ),
            AnalyzerMessage.of(
                analyzer,
                sentAt,
                "\u0002cut short".toByteArray(),
                emptyList(),
                emptyList(),
                "The analyzer stopped mid-message",
            ),
            SigningCertificate(certificate + certificate),
            SignRequest(
                batchId = requestId,
                signatory = "Dr Asha Verma",
                certificate = "0f".repeat(32),
                expiresAt = sentAt.plusSeconds(600),
                items = listOf(SignRequest.ToSign.of(analyzer, byteArrayOf(1, 2, 3)), SignRequest.ToSign.of(requestId, byteArrayOf(4, 5))),
            ),
            SignResponse(
                batchId = requestId,
                certificate = certificate,
                signatures = listOf(SignResponse.Signed.of(analyzer, byteArrayOf(9, 8, 7))),
            ),
            SignDeclined(requestId, DeclineReason.DECLINED),
            SignDeclined(requestId, DeclineReason.PIN_REFUSED, "CKR_PIN_INCORRECT"),
        )

    val messages: List<Message> =
        payloads.mapIndexed { index, payload ->
            Message(UUID.fromString("01972b4e-6b1d-7c4e-9a10-%012d".format(index)), ProtocolVersions.CURRENT, sentAt, payload)
        }

    private fun pem(label: String): String =
        listOf(
            "-----BEGIN $label-----",
            "MIIBplaceholder",
            "-----END $label-----",
            "",
        ).joinToString("\n")

    val enrolmentRequest = EnrolmentRequest(lab = "demo-diagnostics", code = "7KQM-3XPD-W9TA", csr = csr)

    val pairingRequest = PairingRequest(lab = "demo-diagnostics", csr = csr)

    val pairingStarted = PairingStarted(requestId, "7KQM-3XPD-W9TA", sentAt.plusSeconds(600))

    val pairingResults =
        listOf(
            PairingResult(PairingStatus.WAITING),
            PairingResult(PairingStatus.EXPIRED),
            PairingResult(PairingStatus.PAIRED, requestId, certificate + certificate, "wss://connect.example.invalid/connect/v1/channel"),
            PairingResult(
                PairingStatus.PAIRED,
                requestId,
                certificate + certificate,
                "wss://localhost:8443/connect/v1/channel",
                channelTrust = certificate,
            ),
        )

    val enrolmentResponses =
        listOf(
            EnrolmentResponse(requestId, certificate + certificate, "wss://connect.example.invalid/connect/v1/channel"),
            EnrolmentResponse(requestId, certificate + certificate, "wss://localhost:8443/connect/v1/channel", channelTrust = certificate),
        )
}
