package dev.yashgarg.qbit.data.manager

import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.Authenticator
import java.net.ServerSocket
import java.nio.charset.StandardCharsets
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class Socks5HttpClientTest {
    @Test
    fun `HTTP requests use SOCKS5 without authentication and leave target DNS to proxy`() {
        verifyRequest(authenticated = false)
    }

    @Test
    fun `HTTP requests use SOCKS5 username and password authentication`() {
        verifyRequest(authenticated = true)
    }

    private fun verifyRequest(authenticated: Boolean) {
        val proxy = Socks5TestServer(authenticated)
        val client =
            ClientManager.httpClient(
                socks5Proxy =
                    Socks5Proxy(
                        proxy.host,
                        proxy.port,
                        if (authenticated) "proxy-user" else null,
                        if (authenticated) "proxy-password" else null,
                    ),
            )
        try {
            assertEquals(
                "ok",
                kotlinx.coroutines.runBlocking {
                    Socks5ProxyAuthenticator.withTemporaryProxy(
                        Socks5Proxy(
                            proxy.host,
                            proxy.port,
                            if (authenticated) "proxy-user" else null,
                            if (authenticated) "proxy-password" else null,
                        ),
                    ) {
                        client.get("http://qbit.example:8080/api/v2/app/version").bodyAsText()
                    }
                },
            )
            proxy.assertRequest(authenticated)
            if (authenticated) {
                assertNull(
                    Authenticator.requestPasswordAuthentication(
                        proxy.host,
                        null,
                        proxy.port,
                        "SOCKS5",
                        "SOCKS authentication",
                        null,
                    ),
                )
            }
        } finally {
            client.close()
            proxy.close()
        }
    }
}

private class Socks5TestServer(private val authenticated: Boolean) : AutoCloseable {
    private val listener = ServerSocket(0)
    private val executor = Executors.newSingleThreadExecutor()
    private val result = executor.submit {
        listener.accept().use { socket ->
            val input = DataInputStream(socket.getInputStream())
            val output = DataOutputStream(socket.getOutputStream())
            require(input.readUnsignedByte() == 5)
            val methodCount = input.readUnsignedByte()
            val methods = ByteArray(methodCount)
            input.readFully(methods)
            val selectedMethod = if (authenticated) 2 else 0
            require(methods.any { (it.toInt() and 0xff) == selectedMethod })
            output.write(byteArrayOf(5, selectedMethod.toByte()))
            output.flush()

            if (authenticated) {
                require(input.readUnsignedByte() == 1)
                val username = readString(input)
                val password = readString(input)
                require(username == "proxy-user")
                require(password == "proxy-password")
                output.write(byteArrayOf(1, 0))
                output.flush()
            }

            require(input.readUnsignedByte() == 5)
            require(input.readUnsignedByte() == 1)
            input.readUnsignedByte()
            val targetHost =
                when (val addressType = input.readUnsignedByte()) {
                    1 ->
                        ByteArray(4).also(input::readFully).joinToString(".") {
                            (it.toInt() and 0xff).toString()
                        }
                    3 -> readString(input)
                    4 ->
                        ByteArray(16).also(input::readFully).joinToString(":") { "%02x".format(it) }
                    else -> error("Unsupported SOCKS address type $addressType")
                }
            val targetPort = input.readUnsignedShort()
            require(targetHost == "qbit.example")
            require(targetPort == 8080)
            output.write(byteArrayOf(5, 0, 0, 1, 127, 0, 0, 1, 0, 0))
            output.flush()

            val request = readHttpRequest(input)
            require(request.startsWith("GET /api/v2/app/version "))
            output.write(
                "HTTP/1.1 200 OK\r\nContent-Length: 2\r\nConnection: close\r\n\r\nok"
                    .toByteArray(StandardCharsets.US_ASCII),
            )
            output.flush()
        }
    }

    val host = "127.0.0.1"
    val port = listener.localPort

    fun assertRequest(authenticated: Boolean) {
        require(this.authenticated == authenticated)
        result.get(10, TimeUnit.SECONDS)
    }

    override fun close() {
        listener.close()
        executor.shutdownNow()
    }

    private fun readString(input: DataInputStream): String {
        val size = input.readUnsignedByte()
        val bytes = ByteArray(size)
        input.readFully(bytes)
        return bytes.toString(StandardCharsets.UTF_8)
    }

    private fun readHttpRequest(input: DataInputStream): String {
        val bytes = ArrayList<Byte>()
        var ending = 0
        while (bytes.size < 16 * 1024) {
            val byte = input.readByte()
            bytes.add(byte)
            ending =
                when {
                    ending == 0 && byte == '\r'.code.toByte() -> 1
                    ending == 1 && byte == '\n'.code.toByte() -> 2
                    ending == 2 && byte == '\r'.code.toByte() -> 3
                    ending == 3 && byte == '\n'.code.toByte() -> 4
                    else -> 0
                }
            if (ending == 4) return bytes.toByteArray().toString(StandardCharsets.US_ASCII)
        }
        error("HTTP request headers exceeded the test limit")
    }
}
