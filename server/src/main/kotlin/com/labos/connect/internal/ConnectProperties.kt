package com.labos.connect.internal

import org.springframework.boot.context.properties.ConfigurationProperties
import java.net.URI
import java.nio.file.Path
import java.time.Duration

/** How Lab Connect devices enrol, connect and print (implementation guide §11, ADR-042). */
@ConfigurationProperties("labos.connect")
data class ConnectProperties(
    val enrolment: Enrolment = Enrolment(),
    val pairing: Pairing = Pairing(),
    val certificates: Certificates,
    val channel: Channel,
    val printJobs: PrintJobs = PrintJobs(),
) {
    data class Enrolment(
        /** How long a one-time code is valid. */
        val codeLifetime: Duration = Duration.ofMinutes(DEFAULT_CODE_MINUTES),
        /** How many enrolment attempts one lab may make in [attemptPeriod]. */
        val attemptsPerLab: Long = DEFAULT_ATTEMPTS,
        val attemptPeriod: Duration = Duration.ofMinutes(DEFAULT_ATTEMPT_MINUTES),
    ) {
        init {
            require(codeLifetime.isPositive) { "labos.connect.enrolment.code-lifetime must be positive" }
            require(attemptsPerLab > 0 && attemptPeriod.isPositive) { "labos.connect.enrolment needs a positive rate limit" }
        }
    }

    /** How signing helpers pair with their signatories (ADR-049). */
    data class Pairing(
        /** How long the code a helper shows may be entered. */
        val codeLifetime: Duration = Duration.ofMinutes(DEFAULT_PAIRING_MINUTES),
        /** How many pairings one lab's helpers may start from one address in [attemptPeriod]. */
        val attemptsPerLab: Long = DEFAULT_ATTEMPTS,
        /** How often a helper may ask where its pairing stands in [attemptPeriod]. */
        val checksPerPairing: Long = DEFAULT_PAIRING_CHECKS,
        val attemptPeriod: Duration = Duration.ofMinutes(DEFAULT_ATTEMPT_MINUTES),
    ) {
        init {
            require(codeLifetime.isPositive) { "labos.connect.pairing.code-lifetime must be positive" }
            require(attemptsPerLab > 0 && checksPerPairing > 0 && attemptPeriod.isPositive) {
                "labos.connect.pairing needs a positive rate limit"
            }
        }
    }

    data class Certificates(
        /**
         * Who signs device certificates. Deliberately without a default: production must name the
         * KMS-backed CA, and starting without one fails.
         */
        val authority: Authority,
        /** How long a device's certificate is valid. */
        val lifetime: Duration = Duration.ofDays(DEFAULT_LIFETIME_DAYS),
        /** How long before it expires the agent asks for a new one. */
        val renewBefore: Duration = Duration.ofDays(DEFAULT_RENEW_DAYS),
    ) {
        init {
            require(lifetime.isPositive && renewBefore.isPositive && renewBefore < lifetime) {
                "labos.connect.certificates.renew-before must be positive and shorter than the lifetime"
            }
        }
    }

    data class Authority(
        val type: AuthorityType,
        /** For [AuthorityType.LOCAL]: the folder the CA's key and certificate are kept in. */
        val directory: Path? = null,
    ) {
        init {
            require(type != AuthorityType.LOCAL || directory != null) {
                "labos.connect.certificates.authority.directory is required for the local CA"
            }
        }
    }

    enum class AuthorityType {
        /**
         * A CA whose key is in a local file. For development and tests only: production signs
         * through AWS KMS, in an adapter added with the AWS infrastructure (guide §11.2).
         */
        LOCAL,
    }

    data class Channel(
        /** The port only the channel is served on; 0 picks a free one, for tests. */
        val port: Int,
        /** Where the device's certificate comes from: the server's own TLS, or the load balancer's header. */
        val clientCertificate: ClientCertificate,
        /**
         * Where agents open the channel, such as `wss://connect.example.in/connect/v1/channel`.
         * Required behind the load balancer; with the server's own TLS, by default the first of
         * [hostNames] on the channel's port.
         */
        val publicUrl: URI? = null,
        /** For [ClientCertificate.TLS]: the names the server's own certificate holds. */
        val hostNames: List<String> = listOf("localhost", "127.0.0.1"),
        val heartbeat: Duration = Duration.ofSeconds(DEFAULT_HEARTBEAT_SECONDS),
        /** A device is offline once no heartbeat has come for this long. */
        val offlineAfter: Duration = Duration.ofSeconds(DEFAULT_OFFLINE_SECONDS),
        /** The lab hears of a device offline for this long while its site is open (ADR-121). */
        val alertAfter: Duration = Duration.ofMinutes(DEFAULT_ALERT_MINUTES),
        /** How far a device's clock may be from the server's before the staff web shows it. */
        val clockTolerance: Duration = Duration.ofSeconds(DEFAULT_CLOCK_TOLERANCE_SECONDS),
        /** How long a new connection has to say hello. */
        val helloWithin: Duration = Duration.ofSeconds(DEFAULT_HELLO_SECONDS),
    ) {
        init {
            require(port in 0..MAX_PORT) { "labos.connect.channel.port must be a port" }
            require(heartbeat.isPositive && offlineAfter > heartbeat) { "labos.connect.channel.offline-after must exceed the heartbeat" }
            require(alertAfter > offlineAfter) { "labos.connect.channel.alert-after must exceed offline-after" }
            require(hostNames.isNotEmpty()) { "labos.connect.channel.host-names needs a name" }
            require(clientCertificate != ClientCertificate.HEADER || publicUrl != null) {
                "labos.connect.channel.public-url is required behind the load balancer"
            }
        }
    }

    enum class ClientCertificate {
        /** The server ends TLS on the channel port itself and asks for the client's certificate: development and tests. */
        TLS,

        /** The mutual-TLS load balancer ends TLS and passes the client's certificate in a header: production. */
        HEADER,
    }

    data class PrintJobs(
        /** A job not delivered within this long expires. */
        val expireAfter: Duration = Duration.ofMinutes(DEFAULT_EXPIRY_MINUTES),
        /** A job sent but not acknowledged is sent again after this long. */
        val resendAfter: Duration = Duration.ofSeconds(DEFAULT_RESEND_SECONDS),
        /** How often each connected device's waiting jobs are looked at. */
        val sweepInterval: Duration = Duration.ofSeconds(DEFAULT_SWEEP_SECONDS),
    ) {
        init {
            require(expireAfter.isPositive && resendAfter.isPositive && sweepInterval.isPositive) {
                "labos.connect.print-jobs durations must be positive"
            }
        }
    }

    private companion object {
        const val DEFAULT_CODE_MINUTES = 30L
        const val DEFAULT_PAIRING_MINUTES = 10L
        const val DEFAULT_PAIRING_CHECKS = 400L
        const val DEFAULT_ATTEMPTS = 10L
        const val DEFAULT_ATTEMPT_MINUTES = 10L
        const val DEFAULT_LIFETIME_DAYS = 90L
        const val DEFAULT_RENEW_DAYS = 30L
        const val DEFAULT_HEARTBEAT_SECONDS = 30L
        const val DEFAULT_OFFLINE_SECONDS = 90L
        const val DEFAULT_ALERT_MINUTES = 10L
        const val DEFAULT_CLOCK_TOLERANCE_SECONDS = 30L
        const val DEFAULT_HELLO_SECONDS = 30L
        const val DEFAULT_EXPIRY_MINUTES = 10L
        const val DEFAULT_RESEND_SECONDS = 30L
        const val DEFAULT_SWEEP_SECONDS = 5L
        const val MAX_PORT = 65_535
    }
}
