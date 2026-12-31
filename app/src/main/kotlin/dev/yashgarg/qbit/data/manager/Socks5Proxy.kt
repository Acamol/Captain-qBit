package dev.yashgarg.qbit.data.manager

import java.net.Authenticator
import java.net.PasswordAuthentication
import java.net.Proxy
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

internal data class Socks5Proxy(
    val host: String,
    val port: Int,
    val username: String? = null,
    val password: String? = null,
) {
    init {
        require(host.isNotBlank())
        require(port in 1..65535)
        require((username == null) == (password == null))
        require(username == null || username.isNotEmpty())
        require(password == null || password.isNotEmpty())
    }

    val authenticated: Boolean
        get() = username != null

    fun asProxy(): Proxy =
        Proxy(Proxy.Type.SOCKS, java.net.InetSocketAddress.createUnresolved(host, port))
}

/**
 * The JDK SOCKS implementation requests credentials through its process-wide Authenticator. Keep
 * credentials scoped to their SOCKS endpoint; different credentials for one endpoint are rejected
 * rather than risking sending one server's credentials to another.
 */
internal object Socks5ProxyAuthenticator {
    private val installed = AtomicBoolean(false)

    private data class Endpoint(val host: String, val port: Int)

    @Volatile private var credentials: Map<Endpoint, Pair<String, String>> = emptyMap()
    @Volatile private var conflictingEndpoints: Set<Endpoint> = emptySet()
    private val temporaryCredentials =
        mutableMapOf<Endpoint, MutableMap<Pair<String, String>, Int>>()

    private val authenticator =
        object : Authenticator() {
            override fun getPasswordAuthentication(): PasswordAuthentication? {
                if (!requestingProtocol.equals("SOCKS5", ignoreCase = true)) {
                    return null
                }
                val endpoint = Endpoint(requestingHost.lowercase(Locale.ROOT), requestingPort)
                if (endpoint in conflictingEndpoints) return null
                val candidates = buildList {
                    credentials[endpoint]?.let(::add)
                    synchronized(this@Socks5ProxyAuthenticator) {
                        temporaryCredentials[endpoint]?.keys?.let(::addAll)
                    }
                }
                    .distinct()
                if (candidates.size != 1) return null
                val (username, password) = candidates.single()
                return PasswordAuthentication(username, password.toCharArray())
            }
        }

    fun installIfNeeded() {
        synchronized(this) {
            if (!installed.get()) {
                Authenticator.setDefault(authenticator)
                installed.set(true)
            }
        }
    }

    @Synchronized
    fun replaceCredentials(proxies: Collection<Socks5Proxy>) {
        val grouped =
            proxies
                .filter(Socks5Proxy::authenticated)
                .groupBy { endpoint(it.host, it.port) }
                .mapValues { (_, entries) ->
                    entries.map { it.username!! to it.password!! }.distinct()
                }
        conflictingEndpoints = grouped.filterValues { it.size > 1 }.keys
        credentials =
            grouped.filterValues { it.size == 1 }.mapValues { (_, entries) -> entries.single() }
    }

    suspend fun <T> withTemporaryProxy(proxy: Socks5Proxy?, block: suspend () -> T): T {
        if (proxy?.authenticated != true) return block()
        installIfNeeded()
        val endpoint = endpoint(proxy.host, proxy.port)
        val credential = proxy.username!! to proxy.password!!
        synchronized(this) {
            check(
                endpoint !in conflictingEndpoints &&
                    credentials[endpoint]?.let { it == credential } != false,
            ) {
                "Different SOCKS5 credentials are already configured for this proxy endpoint"
            }
            val entries = temporaryCredentials.getOrPut(endpoint, ::mutableMapOf)
            entries[credential] = (entries[credential] ?: 0) + 1
        }
        return try {
            block()
        } finally {
            synchronized(this) {
                val entries = temporaryCredentials[endpoint] ?: return@synchronized
                val count = entries[credential] ?: return@synchronized
                if (count == 1) entries.remove(credential) else entries[credential] = count - 1
                if (entries.isEmpty()) temporaryCredentials.remove(endpoint)
            }
        }
    }

    private fun endpoint(host: String, port: Int) = Endpoint(host.lowercase(Locale.ROOT), port)
}
