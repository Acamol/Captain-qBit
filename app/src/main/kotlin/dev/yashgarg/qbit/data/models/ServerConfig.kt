package dev.yashgarg.qbit.data.models

import androidx.annotation.Keep
import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey
import kotlinx.serialization.Serializable

@Keep
@Serializable
@Entity(tableName = "configs")
data class ServerConfig(
    @PrimaryKey @ColumnInfo("config_id") val configId: Int,
    val serverName: String,
    val baseUrl: String,
    val port: Int? = null,
    val path: String? = null,
    val username: String,
    val password: String,
    val connectionType: ConnectionType,
    val basicAuthUsername: String? = null,
    val basicAuthPassword: String? = null,
    // qBittorrent >= 5.2 API key, sent as "Authorization: Bearer". An alternative to
    // username/password rather than an addition: a key cannot use the auth endpoints at all, so a
    // server configured with one never logs in.
    val apiKey: String? = null,
    val position: Int = 0,
    // Base64-encoded DER of a self-signed certificate the user has explicitly approved for this
    // server only (see ClientManager.buildOkHttpClient). Not a hash: HandshakeCertificates needs
    // an actual certificate object to add as a trust anchor.
    val pinnedCertificate: String? = null,
    val proxyHost: String? = null,
    val proxyPort: Int? = null,
    val proxyUsername: String? = null,
    val proxyPassword: String? = null,
)

/**
 * The server the app connects to: the one whose id is [activeServerId], or else the first one. The
 * fallback covers single-server setups from before servers could be switched (no id stored, -1) and
 * deleting the active server. Null when there are no servers.
 */
fun List<ServerConfig>.activeServer(activeServerId: Int): ServerConfig? =
    find { it.configId == activeServerId } ?: firstOrNull()
