package dev.yashgarg.qbit.data.manager

import java.net.Authenticator
import java.net.InetAddress
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class Socks5ProxyTest {
    @Test
    fun `proxy address remains unresolved so target DNS can be handled by the proxy`() {
        val proxy = Socks5Proxy("proxy.example", 1080)

        assertEquals(java.net.Proxy.Type.SOCKS, proxy.asProxy().type())
        assertTrue((proxy.asProxy().address() as java.net.InetSocketAddress).isUnresolved)
    }

    @Test
    fun `SOCKS credentials are returned only for the matching proxy request`() {
        val proxy = Socks5Proxy("proxy.example", 1080, "proxy-user", "proxy-password")
        Socks5ProxyAuthenticator.installIfNeeded()
        Socks5ProxyAuthenticator.replaceCredentials(listOf(proxy))
        val matching =
            Authenticator.requestPasswordAuthentication(
                proxy.host,
                null,
                proxy.port,
                "SOCKS5",
                "SOCKS authentication",
                null,
            )
        assertEquals("proxy-user", matching?.userName)
        assertArrayEquals("proxy-password".toCharArray(), matching?.password)

        val unrelated =
            Authenticator.requestPasswordAuthentication(
                proxy.host,
                InetAddress.getLoopbackAddress(),
                proxy.port + 1,
                "SOCKS5",
                "SOCKS authentication",
                null,
            )
        assertEquals(null, unrelated)
    }

    @Test
    fun `proxy requires either both credentials or neither`() {
        assertTrue(runCatching { Socks5Proxy("proxy.example", 1080, "user", null) }.isFailure)
        assertTrue(runCatching { Socks5Proxy("proxy.example", 1080, null, "password") }.isFailure)
        assertTrue(runCatching { Socks5Proxy("proxy.example", 0) }.isFailure)
    }
}
