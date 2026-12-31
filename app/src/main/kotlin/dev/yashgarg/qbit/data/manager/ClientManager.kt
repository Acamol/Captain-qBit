package dev.yashgarg.qbit.data.manager

import android.util.Base64
import android.util.Log
import dev.yashgarg.qbit.data.models.ConfigStatus
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.defaultRequest
import io.ktor.client.plugins.logging.LogLevel
import io.ktor.client.plugins.logging.Logger
import io.ktor.client.plugins.logging.Logging
import io.ktor.client.request.header
import io.ktor.http.HttpHeaders
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import kotlinx.coroutines.flow.SharedFlow
import okhttp3.OkHttpClient
import okhttp3.tls.HandshakeCertificates
import qbittorrent.QBittorrentClient

interface ClientManager {
    /**
     * Replays current status and signals each installed client replacement, even EXISTS → EXISTS.
     */
    val configStatus: SharedFlow<ConfigStatus>

    suspend fun checkAndGetClient(): QBittorrentClient?

    /** Creates an independently owned client for a specific saved server. */
    suspend fun createClientForServer(id: Int): QBittorrentClient?

    /** Persist the active server id; the client is rebuilt for it on the next request. */
    suspend fun setActiveServer(id: Int)

    /**
     * Deletes the server [id], unless it is the only one: the app needs a server to show anything.
     * Deleting the active server makes the first one left active. Returns false when it was the
     * only server, so nothing was deleted.
     */
    suspend fun deleteServer(id: Int): Boolean

    companion object {
        const val tag = "ClientManager"

        internal fun httpClient(
            basicAuthCredentials: Pair<String, String>? = null,
            pinnedCertificateDer: ByteArray? = null,
            socks5Proxy: Socks5Proxy? = null,
        ): HttpClient {
            if (socks5Proxy?.authenticated == true) {
                Socks5ProxyAuthenticator.installIfNeeded()
            }
            return HttpClient(OkHttp) {
                engine { preconfigured = buildOkHttpClient(pinnedCertificateDer, socks5Proxy) }
                install(HttpTimeout) {
                    connectTimeoutMillis = 3000
                    // Without a socket timeout, a request reusing a keep-alive connection that died
                    // during a network handoff (Wi-Fi<->mobile) hangs on the read instead of the
                    // connect, stalling polling. Failing fast lets OkHttp retry on a fresh
                    // connection; requestTimeout caps the whole call as a backstop.
                    socketTimeoutMillis = 10_000
                    requestTimeoutMillis = 20_000
                }
                install(Logging) {
                    logger =
                        object : Logger {
                            override fun log(message: String) {
                                Log.i(tag, message)
                            }
                        }
                    level = LogLevel.NONE
                }
                if (basicAuthCredentials != null) {
                    val encoded =
                        Base64.encodeToString(
                            "${basicAuthCredentials.first}:${basicAuthCredentials.second}"
                                .toByteArray(),
                            Base64.NO_WRAP,
                        )
                    defaultRequest { header(HttpHeaders.Authorization, "Basic $encoded") }
                }
            }
        }

        /**
         * Builds the OkHttp client actually used for qBittorrent API traffic. Certificate trust is
         * always full chain validation against the platform's system CAs; a per-server pinned
         * certificate (approved once by the user via the "untrusted certificate" dialog, see
         * CertificateProbe) is a single additional trust anchor scoped to that request, never a
         * replacement for normal validation - there is no trust-all/bypass TrustManager here.
         *
         * With a pin present, the server's identity is established by the certificate itself rather
         * than by matching a hostname against it: the connection is accepted only if the server
         * presents byte-for-byte the certificate the user approved. That is what makes pinning
         * usable for the certificates people actually generate for a home server - one with only a
         * Common Name and no subjectAltName, which OkHttp's hostname verifier rejects outright -
         * and it simultaneously prevents a pinned certificate that happens to carry CA:TRUE
         * (openssl's default for `req -x509`) from vouching for any *other* certificate.
         */
        private fun buildOkHttpClient(
            pinnedCertificateDer: ByteArray?,
            socks5Proxy: Socks5Proxy?,
        ): OkHttpClient {
            val pinnedCertificate = pinnedCertificateDer?.let(::parseCertificate)
            val handshakeCertificates =
                HandshakeCertificates.Builder()
                    .addPlatformTrustedCertificates()
                    .apply { pinnedCertificate?.let { addTrustedCertificate(it) } }
                    .build()
            return OkHttpClient.Builder()
                .apply { socks5Proxy?.let { proxy(it.asProxy()) } }
                .sslSocketFactory(
                    handshakeCertificates.sslSocketFactory(),
                    handshakeCertificates.trustManager,
                )
                .apply {
                    if (pinnedCertificate != null) {
                        hostnameVerifier { _, session ->
                            session.peerCertificates.firstOrNull() == pinnedCertificate
                        }
                    }
                }
                .build()
        }

        private fun parseCertificate(der: ByteArray): X509Certificate =
            CertificateFactory.getInstance("X.509").generateCertificate(der.inputStream())
                as X509Certificate
    }
}
