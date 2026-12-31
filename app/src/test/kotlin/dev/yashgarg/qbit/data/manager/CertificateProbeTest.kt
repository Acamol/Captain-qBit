package dev.yashgarg.qbit.data.manager

import com.github.michaelbull.result.get
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.ServerSocket
import java.nio.charset.StandardCharsets
import java.util.concurrent.CompletableFuture
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockWebServer
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Before
import org.junit.Test

class CertificateProbeTest {
    private lateinit var server: MockWebServer
    private lateinit var heldCertificate: HeldCertificate

    @Before
    fun setUp() {
        heldCertificate =
            HeldCertificate.Builder()
                .commonName("localhost")
                .addSubjectAlternativeName("localhost")
                .build()
        val serverCertificates =
            HandshakeCertificates.Builder().heldCertificate(heldCertificate).build()
        server = MockWebServer()
        server.useHttps(serverCertificates.sslSocketFactory())
        server.start()
    }

    @After
    fun tearDown() {
        server.close()
    }

    @Test
    fun `fetches the presented certificate without sending any request`() = runTest {
        val cert = CertificateProbe.fetchPresentedCertificate("localhost", server.port).get()

        assertNotNull(cert)
        assertEquals(heldCertificate.certificate, cert)
        // Proves the probe never talks to the server for real - only the TLS handshake happens.
        assertEquals(0, server.requestCount)
    }

    @Test
    fun `SOCKS certificate probe leaves server hostname resolution to proxy`() = runTest {
        Socks5ConnectServer().use { proxy ->
            CertificateProbe.fetchPresentedCertificate(
                "qbit.example",
                443,
                Socks5Proxy(proxy.host, proxy.port),
            )

            assertEquals("qbit.example", proxy.targetHost.get(5, TimeUnit.SECONDS))
        }
    }
}

private class Socks5ConnectServer : AutoCloseable {
    private val listener = ServerSocket(0)
    private val executor = Executors.newSingleThreadExecutor()
    val host = "127.0.0.1"
    val port = listener.localPort
    val targetHost = CompletableFuture<String>()

    init {
        executor.submit {
            listener.accept().use { socket ->
                val input = DataInputStream(socket.getInputStream())
                val output = DataOutputStream(socket.getOutputStream())

                require(input.readUnsignedByte() == 5)
                val methods = ByteArray(input.readUnsignedByte())
                input.readFully(methods)
                require(methods.any { it.toInt() == 0 })
                output.write(byteArrayOf(5, 0))
                output.flush()

                require(input.readUnsignedByte() == 5)
                require(input.readUnsignedByte() == 1)
                input.readUnsignedByte()
                val addressType = input.readUnsignedByte()
                require(addressType == 3) {
                    "Expected hostname address type but was $addressType"
                }
                val hostBytes = ByteArray(input.readUnsignedByte())
                input.readFully(hostBytes)
                targetHost.complete(hostBytes.toString(StandardCharsets.UTF_8))
                input.readUnsignedShort()

                output.write(byteArrayOf(5, 0, 0, 1, 127, 0, 0, 1, 0, 0))
                output.flush()
                socket.soTimeout = 3000
                input.read()
            }
        }
    }

    override fun close() {
        listener.close()
        executor.shutdownNow()
    }
}
