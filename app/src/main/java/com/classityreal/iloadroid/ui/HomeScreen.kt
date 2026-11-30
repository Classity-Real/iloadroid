package com.classityreal.iloadroid.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Dns
import androidx.compose.material.icons.outlined.Error
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.PersonOutline
import androidx.compose.material.icons.outlined.PhoneAndroid
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.classityreal.iloadroid.R
import com.classityreal.iloadroid.core.AnisetteUiState
import com.classityreal.iloadroid.core.AuthUiState
import com.classityreal.iloadroid.core.DeviceUiState
import com.classityreal.iloadroid.core.InstallUiState
import com.classityreal.iloadroid.core.IosCoreViewModel
import com.classityreal.iloadroid.ui.settings.AppStyle
import com.classityreal.iloadroid.ui.settings.UsbMethod
import com.topjohnwu.superuser.Shell
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private enum class RootState { CHECKING, GRANTED, DENIED }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    viewModel: IosCoreViewModel = viewModel(),
    appStyle: AppStyle = AppStyle.PICSART_UI,
    onAppStyleChange: (AppStyle) -> Unit = {},
    usbMethod: UsbMethod = UsbMethod.ROOT,
    onUsbMethodChange: (UsbMethod) -> Unit = {},
) {
    val authState by viewModel.authState.collectAsState()
    val deviceState by viewModel.deviceState.collectAsState()
    val installState by viewModel.installState.collectAsState()
    val anisetteState by viewModel.anisetteState.collectAsState()
    var showSettings by remember { mutableStateOf(false) }
    var currentUsb by remember { mutableStateOf(usbMethod) }
    var currentStyle by remember { mutableStateOf(appStyle) }

    LaunchedEffect(usbMethod) { currentUsb = usbMethod }
    LaunchedEffect(appStyle) { currentStyle = appStyle }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.surface,
    ) { _ ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .systemBarsPadding(),
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            item {
                HeaderSection(onOpenSettings = { showSettings = true })
            }
            item {
                SignInCard(
                    state = authState,
                    onSignIn = viewModel::signIn,
                    onSubmitCode = viewModel::submitCode,
                    onSignOut = viewModel::signOut,
                )
            }
            item {
                AnisetteSection(
                    anisetteState = anisetteState,
                    onSetAnisetteUrl = viewModel::setAnisetteUrl,
                    onResetAnisette = viewModel::resetAnisetteState,
                    onTestAnisette = viewModel::testAnisetteServer,
                )
            }
            item {
                DeviceSection(
                    deviceState = deviceState,
                    onSelectDevice = viewModel::selectDevice,
                )
            }
            item {
                InstallationSection(
                    deviceState = deviceState,
                    installState = installState,
                    signedIn = authState is AuthUiState.SignedIn,
                    usbMethod = currentUsb,
                    onInstall = viewModel::install,
                )
            }
        }
    }

    if (showSettings) {
        SettingsDialog(
            usbMethod = currentUsb,
            appStyle = currentStyle,
            onUsbMethodChange = {
                currentUsb = it
                onUsbMethodChange(it)
            },
            onAppStyleChange = {
                currentStyle = it
                onAppStyleChange(it)
            },
            onDismiss = { showSettings = false },
        )
    }
}

@Composable
private fun HeaderSection(onOpenSettings: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.Top,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = stringResource(R.string.app_name),
                style = MaterialTheme.typography.headlineLarge,
                color = MaterialTheme.colorScheme.onSurface,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = stringResource(R.string.app_tagline),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        IconButton(onClick = onOpenSettings) {
            Icon(
                imageVector = Icons.Outlined.Settings,
                contentDescription = stringResource(R.string.settings_title),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun SettingsDialog(
    usbMethod: UsbMethod,
    appStyle: AppStyle,
    onUsbMethodChange: (UsbMethod) -> Unit,
    onAppStyleChange: (AppStyle) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.settings_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = stringResource(R.string.settings_usb_method),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        FilterChip(
                            selected = usbMethod == UsbMethod.ROOT,
                            onClick = { onUsbMethodChange(UsbMethod.ROOT) },
                            label = { Text(stringResource(R.string.settings_usb_root)) },
                        )
                        FilterChip(
                            selected = usbMethod == UsbMethod.OTG,
                            onClick = { onUsbMethodChange(UsbMethod.OTG) },
                            label = { Text(stringResource(R.string.settings_usb_otg)) },
                        )
                    }
                }
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = stringResource(R.string.settings_style),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        FilterChip(
                            selected = appStyle == AppStyle.ILOADER,
                            onClick = { onAppStyleChange(AppStyle.ILOADER) },
                            label = { Text(stringResource(R.string.settings_style_iloader)) },
                        )
                        FilterChip(
                            selected = appStyle == AppStyle.PICSART_UI,
                            onClick = { onAppStyleChange(AppStyle.PICSART_UI) },
                            label = { Text(stringResource(R.string.settings_style_picsart)) },
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.settings_done))
            }
        },
    )
}

@Composable
private fun SignInCard(
    state: AuthUiState,
    onSignIn: (String, String) -> Unit,
    onSubmitCode: (String) -> Unit,
    onSignOut: () -> Unit,
) {
    var appleId by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant,
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
    ) {
        Column(
            modifier = Modifier.padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Outlined.PersonOutline,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Column(modifier = Modifier.padding(start = 10.dp)) {
                    Text(
                        text = stringResource(R.string.sign_in_title),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = stringResource(R.string.sign_in_subtitle),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            when (state) {
                is AuthUiState.SignedOut, is AuthUiState.Failed -> {
                    OutlinedTextField(
                        value = appleId,
                        onValueChange = { appleId = it },
                        label = { Text(stringResource(R.string.apple_id_label)) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = password,
                        onValueChange = { password = it },
                        label = { Text(stringResource(R.string.password_label)) },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (state is AuthUiState.Failed) {
                        Text(
                            text = stringResource(R.string.sign_in_failed, state.message),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                    Button(
                        onClick = { onSignIn(appleId, password) },
                        enabled = appleId.isNotBlank() && password.isNotBlank(),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(stringResource(R.string.sign_in_action))
                    }
                }

                is AuthUiState.SigningIn -> Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = stringResource(R.string.sign_in_action),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = 10.dp),
                    )
                }

                is AuthUiState.NeedsCode -> {
                    Text(
                        text = if (state.smsCandidates.isNotEmpty()) {
                            stringResource(R.string.two_factor_sms_title)
                        } else {
                            stringResource(R.string.two_factor_title)
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    OutlinedTextField(
                        value = code,
                        onValueChange = { code = it },
                        label = { Text(stringResource(R.string.code_label)) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Button(
                        onClick = { onSubmitCode(code) },
                        enabled = code.isNotBlank(),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(stringResource(R.string.submit_code_action))
                    }
                }

                is AuthUiState.SignedIn -> {
                    Text(
                        text = stringResource(R.string.signed_in_as, state.email),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    TextButton(onClick = {
                        appleId = ""
                        password = ""
                        code = ""
                        onSignOut()
                    }) {
                        Text(stringResource(R.string.sign_out_action))
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AnisetteSection(
    anisetteState: AnisetteUiState,
    onSetAnisetteUrl: (String) -> Unit,
    onResetAnisette: () -> Unit,
    onTestAnisette: () -> Unit,
) {
    var customUrl by remember { mutableStateOf(anisetteState.currentUrl) }

    LaunchedEffect(anisetteState.currentUrl) {
        customUrl = anisetteState.currentUrl
    }

    Column(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = stringResource(R.string.anisette_title),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Text(
            text = stringResource(R.string.anisette_subtitle),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        Spacer(modifier = Modifier.size(12.dp))

        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = MaterialTheme.shapes.large,
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceVariant,
            ),
            elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
        ) {
            Column(
                modifier = Modifier.padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Outlined.Dns,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp),
                    )
                    Column(modifier = Modifier.padding(start = 10.dp)) {
                        Text(
                            text = stringResource(R.string.anisette_current),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            text = anisetteState.currentUrl,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            text = anisetteState.statusLabel,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (anisetteState.isProvisioned) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                        )
                    }
                }

                Text(
                    text = stringResource(R.string.anisette_select_server),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    anisetteState.knownServers.forEach { server ->
                        FilterChip(
                            selected = server.url == anisetteState.currentUrl,
                            onClick = { onSetAnisetteUrl(server.url) },
                            label = { Text(server.name) },
                        )
                    }
                }

                OutlinedTextField(
                    value = customUrl,
                    onValueChange = { customUrl = it },
                    label = { Text(stringResource(R.string.anisette_custom_url)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedButton(
                        onClick = { onSetAnisetteUrl(customUrl) },
                        enabled = !anisetteState.isBusy && customUrl.isNotBlank(),
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(stringResource(R.string.anisette_apply))
                    }
                    OutlinedButton(
                        onClick = onTestAnisette,
                        enabled = !anisetteState.isBusy,
                        modifier = Modifier.weight(1f),
                    ) {
                        if (anisetteState.isBusy) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                            )
                        } else {
                            Text(stringResource(R.string.anisette_test))
                        }
                    }
                }

                TextButton(
                    onClick = onResetAnisette,
                    enabled = !anisetteState.isBusy,
                ) {
                    Text(stringResource(R.string.anisette_reset))
                }

                anisetteState.lastMessage?.let { msg ->
                    Text(
                        text = msg,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (msg.startsWith("Test failed") || msg.startsWith("Error")) {
                            MaterialTheme.colorScheme.error
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun DeviceSection(
    deviceState: DeviceUiState,
    onSelectDevice: (String) -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = stringResource(R.string.device_card_title),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Text(
            text = stringResource(R.string.device_card_subtitle),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        Spacer(modifier = Modifier.size(12.dp))

        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = MaterialTheme.shapes.large,
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceVariant,
            ),
            elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
        ) {
            Column(
                modifier = Modifier.padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                when {
                    deviceState.isScanning && deviceState.devices.isEmpty() -> {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Text(
                                text = stringResource(R.string.device_scanning),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(start = 10.dp),
                            )
                        }
                    }
                    deviceState.devices.isEmpty() -> {
                        StatusRow(
                            icon = Icons.Outlined.PhoneAndroid,
                            label = deviceState.statusMessage
                                ?: stringResource(R.string.no_device_detected),
                        )
                        Text(
                            text = stringResource(R.string.device_usbmuxd_hint),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    else -> {
                        Text(
                            text = stringResource(R.string.device_select_label),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        deviceState.devices.forEach { device ->
                            val selected = device.udid == deviceState.selectedUdid
                            FilterChip(
                                selected = selected,
                                onClick = { onSelectDevice(device.udid) },
                                label = {
                                    Column {
                                        Text(device.udid)
                                        Text(
                                            text = device.connection,
                                            style = MaterialTheme.typography.bodySmall,
                                        )
                                    }
                                },
                                leadingIcon = if (selected) {
                                    {
                                        Icon(
                                            imageVector = Icons.Outlined.CheckCircle,
                                            contentDescription = null,
                                            modifier = Modifier.size(18.dp),
                                        )
                                    }
                                } else {
                                    null
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}

private enum class SideStorePreset {
    STABLE,
    NIGHTLY,
    LIVECONTAINER_STABLE,
    LIVECONTAINER_NIGHTLY,
}

@Composable
private fun InstallationSection(
    deviceState: DeviceUiState,
    installState: InstallUiState,
    signedIn: Boolean,
    usbMethod: UsbMethod,
    onInstall: (ipaPath: String) -> Unit,
) {
    var rootState by remember { mutableStateOf(RootState.CHECKING) }
    var selectedFileName by remember { mutableStateOf<String?>(null) }
    var selectedFilePath by remember { mutableStateOf<String?>(null) }
    var selectedPreset by remember { mutableStateOf<SideStorePreset?>(null) }

    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    suspend fun checkRoot() {
        rootState = RootState.CHECKING
        rootState = withContext(Dispatchers.IO) {
            runCatching { Shell.getShell().isRoot }.getOrDefault(false).let {
                if (it) RootState.GRANTED else RootState.DENIED
            }
        }
    }

    LaunchedEffect(usbMethod) {
        if (usbMethod == UsbMethod.ROOT) {
            checkRoot()
        } else {
            rootState = RootState.GRANTED
        }
    }

    val pickIpa = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val dest = File(context.cacheDir, "selected.ipa")
            context.contentResolver.openInputStream(uri)?.use { input ->
                dest.outputStream().use { output -> input.copyTo(output) }
            }
            selectedFileName = uri.lastPathSegment ?: dest.name
            selectedFilePath = dest.absolutePath
            selectedPreset = null
        }
    }

    Column(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = stringResource(R.string.installation_title),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Text(
            text = stringResource(R.string.installation_subtitle),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        Spacer(modifier = Modifier.size(12.dp))

        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = MaterialTheme.shapes.large,
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceVariant,
            ),
            elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
        ) {
            Column(
                modifier = Modifier.padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                if (usbMethod == UsbMethod.OTG) {
                    StatusRow(
                        icon = Icons.Outlined.CheckCircle,
                        label = stringResource(R.string.settings_usb_otg_active),
                    )
                } else {
                    when (rootState) {
                        RootState.CHECKING -> Row(verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Text(
                                text = stringResource(R.string.root_required),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(start = 10.dp),
                            )
                        }
                        RootState.DENIED -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            StatusRow(
                                icon = Icons.Outlined.Error,
                                label = stringResource(R.string.root_required),
                            )
                            OutlinedButton(
                                onClick = { scope.launch { checkRoot() } },
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(stringResource(R.string.grant_root_action))
                            }
                        }
                        RootState.GRANTED -> StatusRow(
                            icon = Icons.Outlined.CheckCircle,
                            label = stringResource(R.string.root_granted),
                        )
                    }
                }

                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = stringResource(R.string.sidestore_section_title),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = stringResource(R.string.sidestore_section_subtitle),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        FilterChip(
                            selected = selectedPreset == SideStorePreset.STABLE,
                            onClick = {
                                selectedPreset = SideStorePreset.STABLE
                                selectedFileName = "SideStore (Stable)"
                                selectedFilePath = null
                            },
                            label = { Text(stringResource(R.string.sidestore_stable)) },
                        )
                        FilterChip(
                            selected = selectedPreset == SideStorePreset.NIGHTLY,
                            onClick = {
                                selectedPreset = SideStorePreset.NIGHTLY
                                selectedFileName = "SideStore (Nightly)"
                                selectedFilePath = null
                            },
                            label = { Text(stringResource(R.string.sidestore_nightly)) },
                        )
                        FilterChip(
                            selected = selectedPreset == SideStorePreset.LIVECONTAINER_STABLE,
                            onClick = {
                                selectedPreset = SideStorePreset.LIVECONTAINER_STABLE
                                selectedFileName = "LiveContainer + SideStore (Stable)"
                                selectedFilePath = null
                            },
                            label = { Text(stringResource(R.string.sidestore_livecontainer_stable)) },
                        )
                        FilterChip(
                            selected = selectedPreset == SideStorePreset.LIVECONTAINER_NIGHTLY,
                            onClick = {
                                selectedPreset = SideStorePreset.LIVECONTAINER_NIGHTLY
                                selectedFileName = "LiveContainer + SideStore (Nightly)"
                                selectedFilePath = null
                            },
                            label = { Text(stringResource(R.string.sidestore_livecontainer_nightly)) },
                        )
                    }
                }

                OutlinedButton(
                    onClick = { pickIpa.launch(arrayOf("application/octet-stream", "*/*")) },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.FolderOpen,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Text(
                        text = when {
                            selectedFilePath != null -> selectedFileName ?: stringResource(R.string.select_ipa_action)
                            selectedPreset != null -> selectedFileName ?: stringResource(R.string.select_ipa_action)
                            else -> stringResource(R.string.select_ipa_action)
                        },
                        modifier = Modifier.padding(start = 8.dp),
                    )
                }

                when (installState) {
                    is InstallUiState.InProgress -> LinearProgressIndicator(
                        progress = { installState.fraction },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    is InstallUiState.Done -> Text(
                        text = stringResource(R.string.install_done),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    is InstallUiState.Failed -> Text(
                        text = stringResource(R.string.install_failed, installState.message),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                    InstallUiState.Idle -> {}
                }

                val canInstall = signedIn &&
                    rootState == RootState.GRANTED &&
                    selectedFilePath != null &&
                    deviceState.hasSelection &&
                    installState !is InstallUiState.InProgress

                val blockedReason = when {
                    !signedIn -> stringResource(R.string.install_need_signin)
                    rootState != RootState.GRANTED && usbMethod == UsbMethod.ROOT ->
                        stringResource(R.string.install_need_root)
                    selectedFilePath == null -> stringResource(R.string.install_need_ipa)
                    !deviceState.hasSelection -> stringResource(R.string.install_need_device)
                    else -> null
                }

                if (!canInstall && blockedReason != null && installState is InstallUiState.Idle) {
                    Text(
                        text = blockedReason,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                Button(
                    onClick = {
                        val path = selectedFilePath ?: return@Button
                        onInstall(path)
                    },
                    enabled = canInstall,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(stringResource(R.string.install_action))
                }
            }
        }
    }
}

@Composable
private fun StatusRow(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(18.dp),
        )
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 10.dp),
        )
    }
}
