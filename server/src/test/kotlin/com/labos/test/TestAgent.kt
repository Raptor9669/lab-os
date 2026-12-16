package com.labos.test

import com.labos.connect.protocol.Decoded
import com.labos.connect.protocol.Hello
import com.labos.connect.protocol.Message
import com.labos.connect.protocol.Payload
import com.labos.connect.protocol.ProtocolCodec
import com.labos.connect.protocol.ProtocolVersions
import com.labos.connect.protocol.Welcome
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.openssl.jcajce.JcaPEMWriter
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import org.bouncycastle.pkcs.jcajce.JcaPKCS10CertificationRequestBuilder
import java.io.ByteArrayInputStream
import java.io.StringWriter
import java.net.URI
import java.net.URLEncoder
import java.net.http.HttpClient
import java.net.http.WebSocket
import java.nio.charset.StandardCharsets
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.spec.ECGenParameterSpec
import java.time.Duration
import java.time.Instant
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionException
import java.util.concurrent.CompletionStage
import java.util.concurrent.ExecutionException
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManagerFactory

/**
 * A Lab Connect agent for tests: a device's key and certificate, and channels opened with them
 * the way the agent opens them, with the device's certificate for mutual TLS.
 */
class TestAgent(
    val deviceId: UUID,
    val keys: KeyPair,
    /** The device's certificate, then the device CA's. */
    val chain: List<X509Certificate>,
    /** What the server's TLS is trusted with; null behind the load balancer. */
    val trust: X509Certificate?,
    val channelUrl: URI,
) {
    /** This agent with the certificate [chain] for [keys], as after a renewal. */
    fun renewed(
        keys: KeyPair,
        chain: List<X509Certificate>,
    ): TestAgent = TestAgent(deviceId, keys, chain, trust, channelUrl)

    /** Opens the channel at [url] with the device's certificate; throws when the server refuses it. */
    fun connect(url: URI = channelUrl): TestChannel = TestChannel.open(url, client(), emptyMap())

    /**
     * Opens the channel at [url] over plain HTTP, sending [certificate] in the load balancer's header,
     * and [forwardedFor] as the addresses it says the connection came through, the last its own peer.
     */
    fun connectWithHeader(
        url: URI,
        certificate: String = URLEncoder.encode(pem(chain.first()), StandardCharsets.UTF_8),
        forwardedFor: String? = null,
    ): TestChannel =
        TestChannel.open(
            url,
            HttpClient.newHttpClient(),
            listOfNotNull(CERTIFICATE_HEADER to certificate, forwardedFor?.let { FORWARDED_FOR to it }).toMap(),
        )

    /** An HTTP client that presents the device's certificate and trusts the channel's. */
    fun client(): HttpClient = HttpClient.newBuilder().sslContext(sslContext()).connectTimeout(TIMEOUT).build()

    private fun sslContext(): SSLContext {
        val keyStore =
            KeyStore.getInstance("PKCS12").apply {
                load(null, null)
                setKeyEntry("device", keys.private, PASSWORD, chain.toTypedArray())
            }
        val keyManagers =
            KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply {
                init(keyStore, PASSWORD)
            }.keyManagers
        val trustStore =
            KeyStore.getInstance("PKCS12").apply {
                load(null, null)
                setCertificateEntry("channel", checkNotNull(trust) { "No channel trust: the server isn't ending TLS itself" })
            }
        val trustManagers =
            TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply {
                init(trustStore)
            }.trustManagers
        return SSLContext.getInstance("TLSv1.3").apply { init(keyManagers, trustManagers, null) }
    }

    companion object {
        const val CERTIFICATE_HEADER = "X-Amzn-Mtls-Clientcert-Leaf"
        const val FORWARDED_FOR = "X-Forwarded-For"
        val TIMEOUT: Duration = Duration.ofSeconds(10)
        private val PASSWORD = "test".toCharArray()

        fun newKeys(): KeyPair = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()

        /** A certificate request for [keys], in PEM, as the agent makes it. */
        fun certificateRequest(keys: KeyPair): String {
            val signer = JcaContentSignerBuilder("SHA256withECDSA").build(keys.private)
            val request = JcaPKCS10CertificationRequestBuilder(X500Name("CN=Lab Connect agent"), keys.public).build(signer)
            return StringWriter().also { out -> JcaPEMWriter(out).use { it.writeObject(request) } }.toString()
        }

        fun certificates(pem: String): List<X509Certificate> =
            CertificateFactory
                .getInstance("X.509")
                .generateCertificates(ByteArrayInputStream(pem.toByteArray()))
                .map { it as X509Certificate }

        fun pem(certificate: X509Certificate): String =
            StringWriter().also { out ->
                JcaPEMWriter(out).use { it.writeObject(certificate) }
            }.toString()
    }
}

/** An open channel: what the cloud sent, in order, and how the channel closed. */
class TestChannel private constructor(
    private val client: HttpClient,
) : WebSocket.Listener,
    AutoCloseable {
    private val codec = ProtocolCodec()
    private val received = LinkedBlockingQueue<Decoded>()
    private val text = StringBuilder()
    private val closed = CompletableFuture<Int>()

    @Volatile
    private var webSocket: WebSocket? = null

    private val socket: WebSocket get() = checkNotNull(webSocket) { "The channel isn't open" }

    override fun onText(
        webSocket: WebSocket,
        data: CharSequence,
        last: Boolean,
    ): CompletionStage<*>? {
        text.append(data)
        if (last) {
            received.add(codec.decode(text.toString()))
            text.setLength(0)
        }
        webSocket.request(1)
        return null
    }

    override fun onClose(
        webSocket: WebSocket,
        statusCode: Int,
        reason: String,
    ): CompletionStage<*>? {
        closed.complete(statusCode)
        return null
    }

    override fun onError(
        webSocket: WebSocket,
        error: Throwable,
    ) {
        closed.completeExceptionally(error)
    }

    /** Sends [payload] as a message of its own, with [id], stamped [sentAt] by the agent's clock. */
    fun send(
        payload: Payload,
        id: UUID = UUID.randomUUID(),
        sentAt: Instant = Instant.now(),
        version: Int = ProtocolVersions.CURRENT,
    ): UUID {
        sendText(codec.encode(Message(id, version, sentAt, payload)))
        return id
    }

    fun sendText(message: String) {
        socket.sendText(message, true).get(WAIT_SECONDS, TimeUnit.SECONDS)
    }

    /** Says hello, as the agent does first, and gives the cloud's welcome. */
    fun hello(
        sentAt: Instant = Instant.now(),
        versions: List<Int> = ProtocolVersions.SUPPORTED,
    ): Welcome {
        send(Hello("0.1.0-test", versions), sentAt = sentAt)
        return next<Welcome>().second
    }

    /** The next message the cloud sends, which must carry a [T]. */
    inline fun <reified T : Payload> next(): Pair<Message, T> {
        val message = nextMessage()
        val payload = message.payload
        check(payload is T) { "Expected ${T::class.simpleName}, got ${message.type}" }
        return message to payload
    }

    /** The next message the cloud sends; fails when none comes in time. */
    fun nextMessage(timeout: Duration = TestAgent.TIMEOUT): Message =
        checkNotNull(received.poll(timeout.toMillis(), TimeUnit.MILLISECONDS)) { "No message within $timeout" } as Message

    /** The next message, or null when none comes within [timeout]. */
    fun messageWithin(timeout: Duration): Decoded? = received.poll(timeout.toMillis(), TimeUnit.MILLISECONDS)

    /** The code the cloud closed the channel with. */
    fun closeCode(timeout: Duration = TestAgent.TIMEOUT): Int = closed.get(timeout.toMillis(), TimeUnit.MILLISECONDS)

    override fun close() {
        if (!closed.isDone) {
            try {
                socket.sendClose(WebSocket.NORMAL_CLOSURE, "").get(WAIT_SECONDS, TimeUnit.SECONDS)
                closed.get(WAIT_SECONDS, TimeUnit.SECONDS)
            } catch (_: ExecutionException) {
                socket.abort()
            } catch (_: TimeoutException) {
                socket.abort()
            }
        }
        client.close()
    }

    companion object {
        private const val WAIT_SECONDS = 10L

        fun open(
            url: URI,
            client: HttpClient,
            headers: Map<String, String>,
        ): TestChannel {
            val channel = TestChannel(client)
            val builder = client.newWebSocketBuilder().connectTimeout(TestAgent.TIMEOUT)
            headers.forEach { (name, value) -> builder.header(name, value) }
            channel.webSocket =
                try {
                    builder.buildAsync(url, channel).join()
                } catch (failure: CompletionException) {
                    client.close()
                    throw failure.cause ?: failure
                }
            return channel
        }
    }
}
