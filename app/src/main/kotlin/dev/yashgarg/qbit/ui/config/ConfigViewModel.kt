package dev.yashgarg.qbit.ui.config

import android.util.Base64
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.github.michaelbull.result.Result
import com.github.michaelbull.result.coroutines.runSuspendCatching
import com.github.michaelbull.result.map
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.yashgarg.qbit.data.daos.ConfigDao
import dev.yashgarg.qbit.data.manager.CertificateProbe
import dev.yashgarg.qbit.data.manager.ClientManager
import dev.yashgarg.qbit.data.manager.CryptoManager
import dev.yashgarg.qbit.data.manager.Socks5Proxy
import dev.yashgarg.qbit.data.manager.Socks5ProxyAuthenticator
import dev.yashgarg.qbit.data.models.ConnectionType
import dev.yashgarg.qbit.data.models.ServerConfig
import dev.yashgarg.qbit.validation.HostValidator
import dev.yashgarg.qbit.validation.PortValidator
import dev.yashgarg.qbit.validation.StringValidator
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import qbittorrent.*

@HiltViewModel
class ConfigViewModel
@Inject
constructor(
    private val configDao: ConfigDao,
    private val clientManager: ClientManager,
    savedStateHandle: SavedStateHandle,
) : ViewModel() {
    // -1 = adding a new server; >= 0 = editing that server id.
    private val serverId: Int = savedStateHandle.get<Int>("serverId") ?: -1

    val editing: Boolean = serverId >= 0

    private val hostValidator = HostValidator()
    private val portValidator = PortValidator()
    private val textValidator = StringValidator()

    private val _uiState = MutableStateFlow(ConfigState())
    val uiState = _uiState.asStateFlow()

    private val _existingConfig = MutableStateFlow<ServerConfig?>(null)
    val existingConfig = _existingConfig.asStateFlow()

    init {
        if (serverId >= 0) {
            viewModelScope.launch(Dispatchers.IO) {
                _existingConfig.value = configDao.getConfigById(serverId)
            }
        }
    }

    private val validationEventChannel = Channel<ValidationEvent>()
    val validationEvents = validationEventChannel.receiveAsFlow()

    enum class FormAction {
        TEST,
        SAVE,
    }

    sealed class ValidationEvent {
        data class Success(val action: FormAction) : ValidationEvent()
    }

    fun validateHostUrl(url: String) {
        if (url.isEmpty()) {
            _uiState.update { state -> state.copy(isServerUrlValid = false, showUrlError = false) }
            return
        }

        val isValid = hostValidator.isValid(url)
        _uiState.update { state -> state.copy(isServerUrlValid = true, showUrlError = !isValid) }
    }

    fun validatePort(port: String) {
        if (port.isEmpty()) {
            _uiState.update { state -> state.copy(isPortValid = false, showPortError = false) }
            return
        }

        val isValid = portValidator.isValid(port)
        _uiState.update { state -> state.copy(isPortValid = true, showPortError = !isValid) }
    }

    // Credentials are optional, so neither of these ever reports an error - flagging one would
    // leave the user an error they cannot clear next to a field the form no longer requires.
    fun validateUsername(user: String) {
        _uiState.update { state ->
            state.copy(isUsernameValid = true, showUsernameError = false)
        }
    }

    fun validatePassword(text: String) {
        _uiState.update { state ->
            state.copy(isPasswordValid = true, showPasswordError = false)
        }
    }

    fun validateName(name: String) {
        if (name.isEmpty()) {
            _uiState.update { state ->
                state.copy(isServerNameValid = false, showServerNameError = false)
            }
            return
        }

        val isValid = textValidator.isValid(name)
        _uiState.update { state ->
            state.copy(isServerNameValid = true, showServerNameError = !isValid)
        }
    }

    fun toggleBasicAuth(enabled: Boolean) {
        _uiState.update { state -> state.copy(useBasicAuth = enabled) }
    }

    fun validateBasicAuthUsername(user: String) {
        if (user.isEmpty()) {
            _uiState.update { state ->
                state.copy(isBasicAuthUsernameValid = false, showBasicAuthUsernameError = false)
            }
            return
        }
        val isValid = textValidator.isValid(user)
        _uiState.update { state ->
            state.copy(isBasicAuthUsernameValid = isValid, showBasicAuthUsernameError = !isValid)
        }
    }

    fun validateBasicAuthPassword(text: String) {
        if (text.isEmpty()) {
            _uiState.update { state ->
                state.copy(isBasicAuthPasswordValid = false, showBasicAuthPasswordError = false)
            }
            return
        }
        val isValid = textValidator.isValid(text)
        _uiState.update { state ->
            state.copy(isBasicAuthPasswordValid = isValid, showBasicAuthPasswordError = !isValid)
        }
    }

    fun validateConnectionType(type: String) {
        if (type.isEmpty()) {
            _uiState.update { state ->
                state.copy(isConnectionTypeValid = false, showConnectionTypeError = false)
            }
            return
        }

        val isValid = textValidator.isValid(type)
        _uiState.update { state ->
            state.copy(isConnectionTypeValid = true, showConnectionTypeError = !isValid)
        }
    }

    fun validateForm(
        serverName: String,
        serverHost: String,
        port: String,
        connectionType: String,
        username: String,
        password: String,
        useBasicAuth: Boolean,
        basicAuthUsername: String,
        basicAuthPassword: String,
        useSocks5Proxy: Boolean,
        proxyHost: String,
        proxyPort: String,
        proxyUsername: String,
        proxyPassword: String,
        action: FormAction,
    ) {
        val serverNameValid = textValidator.isValid(serverName)
        val serverHostValid = hostValidator.isValid(serverHost)
        val portValid = portValidator.isValid(port)
        // Optional: a server fronted by a reverse proxy that authenticates on its behalf has no
        // credentials to enter. There is nothing to send, so there is nothing to require.
        val usernameValid = true
        val passwordValid = true
        val connectionTypeValid = textValidator.isValid(connectionType)
        val basicAuthUsernameValid = !useBasicAuth || textValidator.isValid(basicAuthUsername)
        val basicAuthPasswordValid = !useBasicAuth || textValidator.isValid(basicAuthPassword)
        val proxyHostValid = !useSocks5Proxy || hostValidator.isValid(proxyHost.trim())
        val proxyPortValue = proxyPort.trim().toIntOrNull()
        val proxyPortValid = !useSocks5Proxy || proxyPortValue != null && proxyPortValue in 1..65535
        val proxyCredentialsValid =
            !useSocks5Proxy || proxyUsername.isEmpty() == proxyPassword.isEmpty()

        val hasError =
            listOf(
                    serverNameValid,
                    serverHostValid,
                    portValid,
                    usernameValid,
                    passwordValid,
                    connectionTypeValid,
                    basicAuthUsernameValid,
                    basicAuthPasswordValid,
                    proxyHostValid,
                    proxyPortValid,
                    proxyCredentialsValid,
                )
                .any { !it }

        if (hasError) {
            _uiState.update { state ->
                state.copy(
                    isServerNameValid = serverNameValid,
                    isServerUrlValid = serverHostValid,
                    isPortValid = portValid,
                    isUsernameValid = usernameValid,
                    isPasswordValid = passwordValid,
                    isConnectionTypeValid = connectionTypeValid,
                    showServerNameError = !serverNameValid,
                    showUsernameError = !usernameValid,
                    showPasswordError = !passwordValid,
                    showPortError = !portValid,
                    showUrlError = !serverHostValid,
                    showConnectionTypeError = !connectionTypeValid,
                    showBasicAuthUsernameError = !basicAuthUsernameValid,
                    showBasicAuthPasswordError = !basicAuthPasswordValid,
                    showProxyHostError = useSocks5Proxy && !proxyHostValid,
                    showProxyPortError = useSocks5Proxy && !proxyPortValid,
                    showProxyCredentialsError = useSocks5Proxy && !proxyCredentialsValid,
                )
            }
        } else {
            viewModelScope.launch { validationEventChannel.send(ValidationEvent.Success(action)) }
        }
    }

    internal suspend fun insert(
        serverName: String,
        serverHost: String,
        port: String,
        path: String,
        connectionType: String,
        username: String,
        password: String,
        apiKey: String?,
        basicAuthUsername: String?,
        basicAuthPassword: String?,
        useSocks5Proxy: Boolean,
        proxyHost: String,
        proxyPort: String,
        proxyUsername: String,
        proxyPassword: String,
        approvedCertificate: ConfigCertificateReview? = null,
        clearPinnedCertificate: Boolean = false,
    ): Result<Unit, Throwable> = runSuspendCatching {
        withContext(Dispatchers.IO) {
            val socks5Proxy =
                if (useSocks5Proxy) {
                    Socks5Proxy(
                        host = proxyHost.trim(),
                        port = requireNotNull(proxyPort.trim().toIntOrNull()),
                        username = proxyUsername.takeIf(String::isNotEmpty),
                        password = proxyPassword.takeIf(String::isNotEmpty),
                    )
                } else null
            val editing = serverId >= 0
            val wasEmpty = configDao.maxConfigId() == -1
            val newId = if (editing) serverId else configDao.maxConfigId() + 1
            val position =
                if (editing) configDao.getConfigById(serverId)?.position ?: 0
                else configDao.maxPosition() + 1
            val trimmedHost = serverHost.trim()
            val resolvedPort = if (port.isEmpty()) null else port.trim().toInt()
            val previous = if (editing) configDao.getConfigById(serverId) else null
            // A pin is only meaningful for the address it was approved against, so it does not
            // survive an edit that repoints this server elsewhere - otherwise the old host's
            // certificate would stay a trust anchor for a machine the user never approved.
            val addressUnchanged =
                previous != null &&
                    previous.baseUrl == trimmedHost &&
                    previous.port == resolvedPort &&
                    previous.connectionType ==
                        (if (connectionType.trim() == "http") ConnectionType.HTTP
                        else ConnectionType.HTTPS)
            val existingPin = if (addressUnchanged) previous.pinnedCertificate else null
            val pinnedCertificateDer =
                approvedCertificate?.approvedDerFor(
                    ConfigCertificateEndpoint.from(trimmedHost, port, connectionType.trim()),
                )
            val config =
                ServerConfig(
                    configId = newId,
                    position = position,
                    serverName = serverName.trim(),
                    baseUrl = trimmedHost,
                    port = resolvedPort,
                    path = if (path.isEmpty()) null else "/$path",
                    username = username.trim(),
                    password = CryptoManager.encrypt(password),
                    connectionType =
                        if (connectionType.trim() == "http") ConnectionType.HTTP
                        else ConnectionType.HTTPS,
                    basicAuthUsername = basicAuthUsername?.trim()?.ifEmpty { null },
                    basicAuthPassword =
                        basicAuthPassword?.takeIf { it.isNotEmpty() }?.let(CryptoManager::encrypt),
                    apiKey =
                        apiKey?.trim()?.takeIf { it.isNotEmpty() }?.let(CryptoManager::encrypt),
                    pinnedCertificate =
                        when {
                            pinnedCertificateDer != null ->
                                Base64.encodeToString(pinnedCertificateDer, Base64.NO_WRAP)
                            clearPinnedCertificate -> null
                            else -> existingPin
                        },
                    proxyHost = socks5Proxy?.host,
                    proxyPort = socks5Proxy?.port,
                    proxyUsername = socks5Proxy?.username,
                    proxyPassword = socks5Proxy?.password?.let(CryptoManager::encrypt),
                )
            configDao.addConfig(config)
            // First server ever added becomes the active one.
            if (!editing && wasEmpty) clientManager.setActiveServer(newId)
        }
    }

    /** Fetches the certificate a server presents, for the user to review before trusting it. */
    internal suspend fun probeCertificate(
        endpoint: ConfigCertificateEndpoint,
        socks5Proxy: Socks5Proxy? = null,
    ): Result<ConfigCertificateReview, Throwable> =
        CertificateProbe.fetchPresentedCertificate(endpoint.host, endpoint.port, socks5Proxy).map {
            ConfigCertificateReview(endpoint, it)
        }

    internal suspend fun testConfig(
        baseUrl: String,
        username: String,
        password: String,
        apiKey: String?,
        basicAuthUsername: String?,
        basicAuthPassword: String?,
        pinnedCertificateDer: ByteArray? = null,
        socks5Proxy: Socks5Proxy? = null,
    ): Result<String, Throwable> {
        return runSuspendCatching {
            val basicAuth =
                if (!basicAuthUsername.isNullOrEmpty() && !basicAuthPassword.isNullOrEmpty()) {
                    basicAuthUsername to basicAuthPassword
                } else null
            val client =
                QBittorrentClient(
                    baseUrl,
                    username,
                    password,
                    apiKey = apiKey,
                    httpClient =
                        ClientManager.httpClient(basicAuth, pinnedCertificateDer, socks5Proxy),
                    dispatcher = Dispatchers.Default,
                )
            try {
                Socks5ProxyAuthenticator.withTemporaryProxy(socks5Proxy) {
                    client.getVersion()
                }
            } finally {
                client.close()
            }
        }
    }
}
