package dev.yashgarg.qbit.ui.config

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenu
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MediumTopAppBar
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.github.michaelbull.result.onErr
import com.github.michaelbull.result.onOk
import dev.yashgarg.qbit.common.R as CommonR
import dev.yashgarg.qbit.data.manager.CryptoManager
import dev.yashgarg.qbit.data.manager.Socks5Proxy
import dev.yashgarg.qbit.ui.compose.AlertDialog
import dev.yashgarg.qbit.ui.compose.FormSection
import dev.yashgarg.qbit.ui.compose.FormSwitch
import dev.yashgarg.qbit.ui.navigation.AppNavigator
import dev.yashgarg.qbit.ui.navigation.NavCommand
import dev.yashgarg.qbit.utils.friendlyMessage
import dev.yashgarg.qbit.utils.hasExpired
import dev.yashgarg.qbit.utils.isAuthenticationError
import dev.yashgarg.qbit.utils.isNotYetValid
import dev.yashgarg.qbit.utils.isUntrustedCertificateError
import dev.yashgarg.qbit.utils.rememberFriendlyMessageResolver
import dev.yashgarg.qbit.utils.sha256Fingerprint
import dev.yashgarg.qbit.utils.validFromText
import dev.yashgarg.qbit.utils.validUntilText
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch

private val CONNECTION_TYPES = listOf("HTTP", "HTTPS")

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConfigScreen(appNavigator: AppNavigator, viewModel: ConfigViewModel = hiltViewModel()) {
    val context = LocalContext.current
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val existing by viewModel.existingConfig.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val genericError = stringResource(CommonR.string.error)
    val apiKeyRejectedMessage = stringResource(CommonR.string.error_api_key_rejected)
    val checkingConnectionMessage = stringResource(CommonR.string.status_checking_connection)
    val clientVersionTemplate = stringResource(CommonR.string.status_client_version)
    val testFailedTemplate = stringResource(CommonR.string.status_test_failed)
    val saveFailedMessage = stringResource(CommonR.string.status_config_save_failure)
    val friendlyMessageResolver = rememberFriendlyMessageResolver()

    var name by remember { mutableStateOf("") }
    var host by remember { mutableStateOf("") }
    var port by remember { mutableStateOf("") }
    var path by remember { mutableStateOf("") }
    var username by remember { mutableStateOf("") }
    val passwordState = remember { TextFieldState() }
    var connectionType by remember { mutableStateOf(CONNECTION_TYPES.first()) }
    val apiKeyState = remember { TextFieldState() }
    var apiKeyVisible by remember { mutableStateOf(false) }
    var useBasicAuth by remember { mutableStateOf(false) }
    var basicAuthUser by remember { mutableStateOf("") }
    val basicAuthPassState = remember { TextFieldState() }
    val proxyPasswordState = remember { TextFieldState() }
    var useSocks5Proxy by remember { mutableStateOf(false) }
    var proxyHost by remember { mutableStateOf("") }
    var proxyPort by remember { mutableStateOf("") }
    var proxyUsername by remember { mutableStateOf("") }
    var typeExpanded by remember { mutableStateOf(false) }
    var passwordVisible by remember { mutableStateOf(false) }
    var basicPassVisible by remember { mutableStateOf(false) }
    var proxyPasswordVisible by remember { mutableStateOf(false) }
    var checking by remember { mutableStateOf(false) }
    var prefilled by remember { mutableStateOf(false) }
    val coroutineScope = rememberCoroutineScope()
    var pendingCertReview by remember { mutableStateOf<ConfigCertificateReview?>(null) }
    var approvedCertificate by remember { mutableStateOf<ConfigCertificateReview?>(null) }
    var pinCleared by remember { mutableStateOf(false) }
    var showClearPinConfirm by remember { mutableStateOf(false) }

    fun password() = passwordState.text.toString()

    fun apiKey() = apiKeyState.text.toString()

    fun basicAuthPass() = basicAuthPassState.text.toString()

    fun proxyPassword() = proxyPasswordState.text.toString()

    fun socks5Proxy(): Socks5Proxy? =
        if (useSocks5Proxy) {
            Socks5Proxy(
                host = proxyHost.trim(),
                port = proxyPort.trim().toInt(),
                username = proxyUsername.takeIf(String::isNotEmpty),
                password = proxyPassword().takeIf(String::isNotEmpty),
            )
        } else null

    LaunchedEffect(passwordState, viewModel) {
        snapshotFlow { passwordState.text.toString() }.drop(1).collect(viewModel::validatePassword)
    }
    LaunchedEffect(basicAuthPassState, viewModel) {
        snapshotFlow { basicAuthPassState.text.toString() }
            .drop(1)
            .collect(viewModel::validateBasicAuthPassword)
    }

    fun certificateEndpoint() = ConfigCertificateEndpoint.from(host, port, connectionType)

    fun buildBaseUrl(): String {
        val portPart = if (port.isNotEmpty()) ":$port" else ""
        val pathPart = if (path.isNotEmpty()) "/$path" else ""
        return "${connectionType.lowercase()}://$host$portPart$pathPart"
    }

    // A rejected key and a wrong password both surface as the same 401/403, but the causes differ
    // enough to be worth separating: a server older than 5.2 ignores the key entirely, and the
    // version can't be checked up front because every version endpoint needs authentication.
    fun connectionFailure(error: Throwable): String =
        if (apiKey().isNotBlank() && error.isAuthenticationError()) apiKeyRejectedMessage
        else error.friendlyMessage(friendlyMessageResolver, genericError)

    LaunchedEffect(existing) {
        val config = existing ?: return@LaunchedEffect
        if (prefilled) return@LaunchedEffect
        prefilled = true
        name = config.serverName
        host = config.baseUrl
        port = config.port?.toString().orEmpty()
        path = config.path?.removePrefix("/").orEmpty()
        username = config.username
        passwordState.setTextAndPlaceCursorAtEnd(CryptoManager.decrypt(config.password).orEmpty())
        apiKeyState.setTextAndPlaceCursorAtEnd(CryptoManager.decrypt(config.apiKey).orEmpty())
        useSocks5Proxy = config.proxyHost != null || config.proxyPort != null
        proxyHost = config.proxyHost.orEmpty()
        proxyPort = config.proxyPort?.toString().orEmpty()
        proxyUsername = config.proxyUsername.orEmpty()
        proxyPasswordState.setTextAndPlaceCursorAtEnd(
            CryptoManager.decrypt(config.proxyPassword).orEmpty(),
        )
        connectionType = config.connectionType.name
        if (!config.basicAuthUsername.isNullOrEmpty()) {
            useBasicAuth = true
            basicAuthUser = config.basicAuthUsername
            basicAuthPassState.setTextAndPlaceCursorAtEnd(
                CryptoManager.decrypt(config.basicAuthPassword).orEmpty(),
            )
        }
    }

    // validateForm passing → either test the connection or save, depending on which button was
    // pressed.
    LaunchedEffect(Unit) {
        viewModel.validationEvents.collect { event ->
            val type = connectionType.lowercase()
            val basicUser = if (useBasicAuth) basicAuthUser.ifEmpty { null } else null
            val basicPass = if (useBasicAuth) basicAuthPass().ifEmpty { null } else null
            val key = apiKey().trim().ifEmpty { null }
            when ((event as ConfigViewModel.ValidationEvent.Success).action) {
                ConfigViewModel.FormAction.TEST -> {
                    checking = true
                    snackbarHostState.showSnackbar(checkingConnectionMessage)
                    val endpoint = certificateEndpoint()
                    viewModel
                        .testConfig(
                            buildBaseUrl(),
                            username,
                            password(),
                            key,
                            basicUser,
                            basicPass,
                            approvedCertificate?.approvedDerFor(endpoint),
                            socks5Proxy(),
                        )
                        .onOk { version ->
                            Toast.makeText(
                                    context,
                                    clientVersionTemplate.format(version),
                                    Toast.LENGTH_LONG,
                                )
                                .show()
                        }
                        .onErr { error ->
                            if (endpoint != null && error.isUntrustedCertificateError()) {
                                viewModel
                                    .probeCertificate(endpoint, socks5Proxy())
                                    .onOk { review -> pendingCertReview = review }
                                    .onErr {
                                        snackbarHostState.showSnackbar(
                                            testFailedTemplate.format(connectionFailure(error)),
                                        )
                                    }
                            } else {
                                snackbarHostState.showSnackbar(
                                    testFailedTemplate.format(connectionFailure(error)),
                                )
                            }
                        }
                    checking = false
                }
                ConfigViewModel.FormAction.SAVE -> {
                    checking = true
                    val saved =
                        viewModel.insert(
                            name,
                            host,
                            port,
                            path,
                            type,
                            username,
                            password(),
                            key,
                            basicUser,
                            basicPass,
                            useSocks5Proxy,
                            proxyHost,
                            proxyPort,
                            proxyUsername,
                            proxyPassword(),
                            approvedCertificate,
                            pinCleared,
                        )
                    checking = false
                    saved
                        .onOk { appNavigator.navigate(NavCommand.OpenServerAsRoot) }
                        .onErr { snackbarHostState.showSnackbar(saveFailedMessage) }
                }
            }
        }
    }

    val title =
        if (viewModel.editing) stringResource(CommonR.string.server_settings)
        else stringResource(CommonR.string.add_server)

    fun validate(action: ConfigViewModel.FormAction) {
        viewModel.validateForm(
            name,
            host,
            port,
            connectionType,
            username,
            password(),
            useBasicAuth,
            basicAuthUser,
            basicAuthPass(),
            useSocks5Proxy,
            proxyHost,
            proxyPort,
            proxyUsername,
            proxyPassword(),
            action,
        )
    }

    Scaffold(
        topBar = {
            MediumTopAppBar(
                title = { Text(title) },
                navigationIcon = {
                    IconButton(onClick = { appNavigator.navigate(NavCommand.Back) }) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription =
                                stringResource(CommonR.string.content_description_back),
                        )
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
        bottomBar = {
            Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
                Row(
                    modifier = Modifier.fillMaxWidth().navigationBarsPadding().padding(16.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    OutlinedButton(
                        onClick = { validate(ConfigViewModel.FormAction.TEST) },
                        enabled = !checking,
                        modifier = Modifier.weight(1f),
                    ) {
                        if (checking) {
                            CircularProgressIndicator(Modifier.size(20.dp))
                        } else {
                            Text(stringResource(CommonR.string.test_cfg))
                        }
                    }
                    Button(
                        onClick = { validate(ConfigViewModel.FormAction.SAVE) },
                        enabled = !checking,
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(stringResource(CommonR.string.save_cfg))
                    }
                }
            }
        },
    ) { padding ->
        Column(
            modifier =
                Modifier.fillMaxSize()
                    .padding(padding)
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            FormSection(
                title = stringResource(CommonR.string.connection_section_title),
                icon = Icons.Filled.Dns,
            ) {
                Field(
                    value = name,
                    onChange = {
                        name = it
                        viewModel.validateName(it)
                    },
                    label = stringResource(CommonR.string.server_name),
                    placeholder = "e.g. homeserver 01",
                    isError = state.showServerNameError,
                    errorText = stringResource(CommonR.string.invalid_name),
                    enabled = !checking,
                )

                // Type + Host on one row (dropdown left, host right), matching the original layout.
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.Top,
                ) {
                    ExposedDropdownMenuBox(
                        expanded = typeExpanded,
                        onExpandedChange = { if (!checking) typeExpanded = it },
                        modifier = Modifier.weight(0.42f),
                    ) {
                        OutlinedTextField(
                            value = connectionType,
                            onValueChange = {},
                            readOnly = true,
                            label = { Text(stringResource(CommonR.string.type)) },
                            trailingIcon = {
                                ExposedDropdownMenuDefaults.TrailingIcon(expanded = typeExpanded)
                            },
                            modifier =
                                Modifier.fillMaxWidth()
                                    .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable),
                        )
                        ExposedDropdownMenu(
                            expanded = typeExpanded,
                            onDismissRequest = { typeExpanded = false },
                        ) {
                            CONNECTION_TYPES.forEach { option ->
                                DropdownMenuItem(
                                    text = { Text(option) },
                                    onClick = {
                                        connectionType = option
                                        viewModel.validateConnectionType(option)
                                        typeExpanded = false
                                    },
                                )
                            }
                        }
                    }
                    Field(
                        value = host,
                        onChange = {
                            host = it
                            viewModel.validateHostUrl(it)
                        },
                        label = stringResource(CommonR.string.host_or_ip),
                        placeholder = "example.com",
                        isError = state.showUrlError,
                        errorText = stringResource(CommonR.string.invalid_url),
                        enabled = !checking,
                        modifier = Modifier.weight(0.58f),
                    )
                }

                Field(
                    value = port,
                    onChange = {
                        port = it
                        viewModel.validatePort(it)
                    },
                    label = stringResource(CommonR.string.port),
                    placeholder = "0 - 65535",
                    prefix = ":",
                    isError = state.showPortError,
                    errorText = stringResource(CommonR.string.invalid_port),
                    keyboardType = KeyboardType.Number,
                    enabled = !checking,
                )
                Field(
                    value = path,
                    onChange = { path = it },
                    label = stringResource(CommonR.string.path),
                    placeholder = "your/path",
                    prefix = "/",
                    enabled = !checking,
                )
                FormSwitch(
                    label = stringResource(CommonR.string.use_socks5_proxy),
                    subtitle = stringResource(CommonR.string.socks5_proxy_hint),
                    checked = useSocks5Proxy,
                    onCheckedChange = { useSocks5Proxy = it },
                    enabled = !checking,
                )
                if (useSocks5Proxy) {
                    Field(
                        value = proxyHost,
                        onChange = { proxyHost = it },
                        label = stringResource(CommonR.string.socks5_proxy_host),
                        placeholder = "proxy.example.com",
                        isError = state.showProxyHostError,
                        errorText = stringResource(CommonR.string.invalid_proxy_host),
                        enabled = !checking,
                    )
                    Field(
                        value = proxyPort,
                        onChange = { proxyPort = it },
                        label = stringResource(CommonR.string.socks5_proxy_port),
                        placeholder = "1080",
                        isError = state.showProxyPortError,
                        errorText = stringResource(CommonR.string.invalid_proxy_port),
                        keyboardType = KeyboardType.Number,
                        enabled = !checking,
                    )
                    Field(
                        value = proxyUsername,
                        onChange = { proxyUsername = it },
                        label = stringResource(CommonR.string.socks5_proxy_username),
                        enabled = !checking,
                    )
                    PasswordField(
                        state = proxyPasswordState,
                        label = stringResource(CommonR.string.socks5_proxy_password),
                        visible = proxyPasswordVisible,
                        onToggleVisible = { proxyPasswordVisible = !proxyPasswordVisible },
                        enabled = !checking,
                    )
                    if (state.showProxyCredentialsError) {
                        Text(
                            stringResource(CommonR.string.socks5_proxy_credentials_pair),
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            }
            FormSection(
                title = stringResource(CommonR.string.authentication_section_title),
                icon = Icons.Filled.Lock,
            ) {
                // An API key replaces a username and password rather than supplementing them, so
                // only
                // one of the two can be filled in at a time.
                val usingApiKey = apiKey().isNotBlank()
                val usingCredentials = username.isNotEmpty() || password().isNotEmpty()

                Field(
                    value = username,
                    onChange = {
                        username = it
                        viewModel.validateUsername(it)
                    },
                    label = stringResource(CommonR.string.username),
                    placeholder = "e.g. admin",
                    isError = state.showUsernameError,
                    errorText = stringResource(CommonR.string.invalid_username),
                    enabled = !checking && !usingApiKey,
                )
                PasswordField(
                    state = passwordState,
                    label = stringResource(CommonR.string.password),
                    isError = state.showPasswordError,
                    errorText = stringResource(CommonR.string.invalid_password),
                    visible = passwordVisible,
                    onToggleVisible = { passwordVisible = !passwordVisible },
                    enabled = !checking && !usingApiKey,
                )
                if (usingApiKey) {
                    Text(
                        stringResource(CommonR.string.api_key_replaces_credentials),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                PasswordField(
                    state = apiKeyState,
                    label = stringResource(CommonR.string.api_key),
                    visible = apiKeyVisible,
                    onToggleVisible = { apiKeyVisible = !apiKeyVisible },
                    enabled = !checking && !usingCredentials && !useBasicAuth,
                )
                Text(
                    // Servers saved before API keys existed always have credentials, so say how to
                    // free the field rather than leaving it greyed out with no explanation.
                    stringResource(
                        if (usingCredentials) CommonR.string.api_key_needs_empty_credentials
                        else CommonR.string.api_key_hint,
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                FormSwitch(
                    label = stringResource(CommonR.string.use_basic_auth),
                    subtitle =
                        if (usingApiKey) stringResource(CommonR.string.api_key_blocks_basic_auth)
                        else null,
                    checked = useBasicAuth,
                    onCheckedChange = {
                        useBasicAuth = it
                        viewModel.toggleBasicAuth(it)
                        // Prefill basic-auth credentials from the client ones when turning it on,
                        // without clobbering anything the user already typed. They can still edit.
                        if (it) {
                            if (basicAuthUser.isEmpty() && username.isNotEmpty()) {
                                basicAuthUser = username
                                viewModel.validateBasicAuthUsername(username)
                            }
                            if (basicAuthPass().isEmpty() && password().isNotEmpty()) {
                                basicAuthPassState.setTextAndPlaceCursorAtEnd(password())
                                viewModel.validateBasicAuthPassword(password())
                            }
                        }
                    },
                    enabled = !checking && !usingApiKey,
                )

                if (useBasicAuth) {
                    Field(
                        value = basicAuthUser,
                        onChange = {
                            basicAuthUser = it
                            viewModel.validateBasicAuthUsername(it)
                        },
                        label = stringResource(CommonR.string.basic_auth_username),
                        isError = state.showBasicAuthUsernameError,
                        errorText = stringResource(CommonR.string.invalid_username),
                        enabled = !checking,
                    )
                    PasswordField(
                        state = basicAuthPassState,
                        label = stringResource(CommonR.string.basic_auth_password),
                        isError = state.showBasicAuthPasswordError,
                        errorText = stringResource(CommonR.string.invalid_password),
                        visible = basicPassVisible,
                        onToggleVisible = { basicPassVisible = !basicPassVisible },
                        enabled = !checking,
                    )
                }

                if (viewModel.editing && existing?.pinnedCertificate != null && !pinCleared) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            stringResource(CommonR.string.pinned_certificate_active_label),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        TextButton(onClick = { showClearPinConfirm = true }, enabled = !checking) {
                            Text(stringResource(CommonR.string.clear_pinned_certificate_action))
                        }
                    }
                }
            }
        }
    }

    pendingCertReview?.let { review ->
        val cert = review.certificate
        val fingerprint = remember(cert) { cert.sha256Fingerprint() }
        val expired = remember(cert) { cert.hasExpired() }
        val notYetValid = remember(cert) { cert.isNotYetValid() }
        AlertDialog(
            onDismissRequest = { pendingCertReview = null },
            title = { Text(stringResource(CommonR.string.untrusted_certificate_title)) },
            text = {
                Column {
                    Text(stringResource(CommonR.string.untrusted_certificate_message))
                    Spacer(Modifier.size(8.dp))
                    Text(
                        "${stringResource(CommonR.string.certificate_subject_label)}: " +
                            cert.subjectX500Principal.name,
                    )
                    Text(
                        "${stringResource(CommonR.string.certificate_issuer_label)}: " +
                            cert.issuerX500Principal.name,
                    )
                    Text(
                        "${stringResource(CommonR.string.certificate_fingerprint_label)}: " +
                            fingerprint,
                    )
                    Text(
                        "${stringResource(CommonR.string.certificate_validity_label)}: " +
                            cert.validUntilText(),
                    )
                    if (expired || notYetValid) {
                        Spacer(Modifier.size(8.dp))
                        Text(
                            if (expired)
                                stringResource(
                                    CommonR.string.certificate_expired_warning,
                                    cert.validUntilText(),
                                )
                            else
                                stringResource(
                                    CommonR.string.certificate_not_yet_valid_warning,
                                    cert.validFromText(),
                                ),
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingCertReview = null
                        val der = review.approvedDerFor(certificateEndpoint()) ?: return@TextButton
                        approvedCertificate = review
                        pinCleared = false
                        coroutineScope.launch {
                            checking = true
                            val basicUser =
                                if (useBasicAuth) basicAuthUser.ifEmpty { null } else null
                            val basicPass =
                                if (useBasicAuth) basicAuthPass().ifEmpty { null } else null
                            viewModel
                                .testConfig(
                                    buildBaseUrl(),
                                    username,
                                    password(),
                                    apiKey().trim().ifEmpty { null },
                                    basicUser,
                                    basicPass,
                                    der,
                                    socks5Proxy(),
                                )
                                .onOk { version ->
                                    Toast.makeText(
                                            context,
                                            clientVersionTemplate.format(version),
                                            Toast.LENGTH_LONG,
                                        )
                                        .show()
                                }
                                .onErr { error ->
                                    snackbarHostState.showSnackbar(
                                        testFailedTemplate.format(connectionFailure(error)),
                                    )
                                }
                            checking = false
                        }
                    },
                ) {
                    Text(stringResource(CommonR.string.trust_and_retry_action))
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingCertReview = null }) {
                    Text(stringResource(CommonR.string.cancel))
                }
            },
        )
    }

    if (showClearPinConfirm) {
        AlertDialog(
            onDismissRequest = { showClearPinConfirm = false },
            title = { Text(stringResource(CommonR.string.clear_pinned_certificate_title)) },
            text = { Text(stringResource(CommonR.string.clear_pinned_certificate_message)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        showClearPinConfirm = false
                        pinCleared = true
                        approvedCertificate = null
                    },
                ) {
                    Text(stringResource(CommonR.string.clear_pinned_certificate_action))
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearPinConfirm = false }) {
                    Text(stringResource(CommonR.string.cancel))
                }
            },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Field(
    value: String,
    onChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    isError: Boolean = false,
    errorText: String? = null,
    placeholder: String? = null,
    prefix: String? = null,
    keyboardType: KeyboardType = KeyboardType.Text,
    enabled: Boolean = true,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label) },
        placeholder = if (placeholder != null) ({ Text(placeholder) }) else null,
        prefix = if (prefix != null) ({ Text(prefix) }) else null,
        isError = isError,
        supportingText = if (isError && errorText != null) ({ Text(errorText) }) else null,
        singleLine = true,
        enabled = enabled,
        keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
        modifier = modifier.fillMaxWidth(),
    )
}

@Composable
private fun PasswordField(
    state: TextFieldState,
    label: String,
    visible: Boolean,
    onToggleVisible: () -> Unit,
    enabled: Boolean,
    // The API key has no format we enforce, so it never reports an error.
    isError: Boolean = false,
    errorText: String = "",
) {
    OutlinedSecureTextField(
        state = state,
        label = { Text(label) },
        isError = isError,
        supportingText = if (isError) ({ Text(errorText) }) else null,
        enabled = enabled,
        textObfuscationMode =
            if (visible) TextObfuscationMode.Visible else TextObfuscationMode.Hidden,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
        trailingIcon = {
            IconButton(onClick = onToggleVisible) {
                Icon(
                    if (visible) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                    contentDescription =
                        stringResource(
                            if (visible) CommonR.string.content_description_hide_password
                            else CommonR.string.content_description_show_password,
                        ),
                )
            }
        },
        modifier = Modifier.fillMaxWidth(),
    )
}
