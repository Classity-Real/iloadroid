package com.classityreal.iloadroid.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material.icons.outlined.Error
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.PersonOutline
import androidx.compose.material.icons.outlined.PhoneAndroid
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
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
import com.classityreal.iloadroid.core.AuthUiState
import com.classityreal.iloadroid.core.DeviceUiState
import com.classityreal.iloadroid.core.InstallUiState
import com.classityreal.iloadroid.core.IosCoreViewModel
import com.topjohnwu.superuser.Shell
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private enum class RootState { CHECKING, GRANTED, DENIED }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(viewModel: IosCoreViewModel = viewModel()) {
    val authState by viewModel.authState.collectAsState()
    val deviceState by viewModel.deviceState.collectAsState()
    val installState by viewModel.installState.collectAsState()

    Scaffold(
        containerColor = MaterialTheme.colorScheme.surface,
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .systemBarsPadding(),
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            item { HeaderSection() }
            item {
                SignInCard(
                    state = authState,
                    onSignIn = viewModel::signIn,
                    onSubmitCode = viewModel::submitCode,
                    onSignOut = viewModel::signOut,
                )
            }
            item {
                InstallationSection(
                    deviceState = deviceState,
                    installState = installState,
                    enabled = authState is AuthUiState.SignedIn,
                    onInstall = viewModel::install,
                )
            }
        }
    }
    // innerPadding intentionally unused: LazyColumn applies its own padding
    // and the scaffold here has no app/nav bars yet.
}

@Composable
private fun HeaderSection() {
    Column(modifier = Modifier.fillMaxWidth()) {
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

@Composable
private fun InstallationSection(
    deviceState: DeviceUiState,
    installState: InstallUiState,
    enabled: Boolean,
    onInstall: (ipaPath: String) -> Unit,
) {
    var rootState by remember { mutableStateOf(RootState.CHECKING) }
    var selectedFileName by remember { mutableStateOf<String?>(null) }
    var selectedFilePath by remember { mutableStateOf<String?>(null) }

    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    // Shell.getShell() blocks (it's what actually shows the root prompt and
    // waits on it), so this always runs off the main thread.
    suspend fun checkRoot() {
        rootState = RootState.CHECKING
        rootState = withContext(Dispatchers.IO) {
            runCatching { Shell.getShell().isRoot }.getOrDefault(false).let {
                if (it) RootState.GRANTED else RootState.DENIED
            }
        }
    }

    LaunchedEffect(Unit) { checkRoot() }
    val pickIpa = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            // isideload needs a real filesystem path, not a content:// uri,
            // so copy the picked file into our cache dir first.
            val dest = File(context.cacheDir, "selected.ipa")
            context.contentResolver.openInputStream(uri)?.use { input ->
                dest.outputStream().use { output -> input.copyTo(output) }
            }
            selectedFileName = uri.lastPathSegment ?: dest.name
            selectedFilePath = dest.absolutePath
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
                when (deviceState) {
                    is DeviceUiState.NoDevice -> StatusRow(
                        icon = Icons.Outlined.PhoneAndroid,
                        label = stringResource(R.string.no_device_detected),
                    )
                    is DeviceUiState.Detected -> StatusRow(
                        icon = Icons.Outlined.CheckCircle,
                        label = stringResource(R.string.device_detected, deviceState.udid),
                    )
                    is DeviceUiState.Error -> StatusRow(
                        icon = Icons.Outlined.Error,
                        label = stringResource(R.string.device_detection_failed, deviceState.message),
                    )
                }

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
                        text = selectedFileName ?: stringResource(R.string.select_ipa_action),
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

                Button(
                    onClick = {
                        val path = selectedFilePath ?: return@Button
                        onInstall(path)
                    },
                    enabled = enabled &&
                        rootState == RootState.GRANTED &&
                        selectedFilePath != null &&
                        deviceState is DeviceUiState.Detected &&
                        installState !is InstallUiState.InProgress,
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
