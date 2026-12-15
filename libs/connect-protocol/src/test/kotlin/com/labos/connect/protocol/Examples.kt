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

    val enrolmentResponses =
        listOf(
            EnrolmentResponse(requestId, certificate + certificate, "wss://connect.example.invalid/connect/v1/channel"),
            EnrolmentResponse(requestId, certificate + certificate, "wss://localhost:8443/connect/v1/channel", channelTrust = certificate),
        )
}
