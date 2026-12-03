package com.example.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.MedicalServices
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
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
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.core.EditorThemeOption
import com.example.sdk.InstallPhase
import com.example.sdk.SdkComponentId
import com.example.sdk.SdkComponentState
import com.example.sdk.SdkManagerState
import com.example.ui.theme.AccentAmber
import com.example.ui.theme.AccentCoralError
import com.example.ui.theme.AccentMintSuccess

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SetupWizardScreen(
    sdkState: SdkManagerState,
    isSettingsMode: Boolean,
    hasAllFilesAccess: Boolean,
    editorTheme: EditorThemeOption,
    editorFontSize: Float,
    onInstallAll: () -> Unit,
    onInstallSingle: (SdkComponentId) -> Unit,
    onVerifyDoctor: () -> Unit,
    onSkipOrContinue: () -> Unit,
    onSelectTheme: (EditorThemeOption) -> Unit,
    onChangeFontSize: (Float) -> Unit,
    onBack: (() -> Unit)? = null,
    onDismissError: () -> Unit = {}
) {
    val context = LocalContext.current
    var allFilesGranted by remember(hasAllFilesAccess) { mutableStateOf(hasAllFilesAccess) }

    val legacyPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { result ->
        allFilesGranted = result.values.all { it }
    }

    val allFilesLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            allFilesGranted = android.os.Environment.isExternalStorageManager()
        }
    }

    val notificationLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) {}

    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = if (isSettingsMode) "SDK Manager & IDE Settings" else stringResource(R.string.setup_wizard_title),
                        style = MaterialTheme.typography.headlineMedium
                    )
                },
                navigationIcon = {
                    if (onBack != null) {
                        IconButton(onClick = onBack) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                        }
                    }
                },
                actions = {
                    if (!isSettingsMode) {
                        TextButton(
                            onClick = onSkipOrContinue,
                            modifier = Modifier.testTag("skip_setup_button")
                        ) {
                            Text(if (sdkState.allCoreReady) "Enter IDE" else stringResource(R.string.action_skip_setup))
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface
                )
            )
        }
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (!sdkState.errorMessage.isNullOrBlank()) {
                item {
                    Card(
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.errorContainer
                        ),
                        border = BorderStroke(1.dp, AccentCoralError),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("sdk_error_banner")
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Default.ErrorOutline,
                                contentDescription = null,
                                tint = AccentCoralError
                            )
                            Spacer(Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Download / Setup Error",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = AccentCoralError
                                )
                                Text(
                                    text = sdkState.errorMessage,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onErrorContainer
                                )
                            }
                            IconButton(onClick = onDismissError) {
                                Icon(
                                    imageVector = Icons.Default.Close,
                                    contentDescription = "Dismiss error",
                                    tint = AccentCoralError
                                )
                            }
                        }
                    }
                }
            }

            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text(
                            text = "Self-Contained ARM64 Environment",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = stringResource(R.string.setup_wizard_subtitle),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(Modifier.height(12.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Button(
                                onClick = onInstallAll,
                                enabled = !sdkState.isInstallingAll,
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("install_all_sdk_button")
                            ) {
                                if (sdkState.isInstallingAll) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(18.dp),
                                        strokeWidth = 2.dp,
                                        color = MaterialTheme.colorScheme.onPrimary
                                    )
                                } else {
                                    Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                                }
                                Spacer(Modifier.width(8.dp))
                                Text(if (sdkState.isInstallingAll) "Installing..." else "One-Click Install All")
                            }
                        }
                    }
                }
            }

            // Storage & Permissions Card
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    border = BorderStroke(
                        1.dp,
                        if (allFilesGranted) AccentMintSuccess.copy(alpha = 0.5f) else AccentAmber.copy(alpha = 0.6f)
                    ),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = if (allFilesGranted) Icons.Default.CheckCircle else Icons.Default.Security,
                            contentDescription = null,
                            tint = if (allFilesGranted) AccentMintSuccess else AccentAmber
                        )
                        Spacer(Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text("All Files Storage Access", style = MaterialTheme.typography.titleSmall)
                            Text(
                                text = if (allFilesGranted) {
                                    "Granted — projects can be stored anywhere on /sdcard/"
                                } else {
                                    "Required to create & open Flutter projects on external storage"
                                },
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        if (!allFilesGranted) {
                            OutlinedButton(
                                onClick = {
                                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                                        val intent = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION).apply {
                                            data = Uri.parse("package:${context.packageName}")
                                        }
                                        allFilesLauncher.launch(intent)
                                    } else {
                                        legacyPermissionLauncher.launch(
                                            arrayOf(
                                                Manifest.permission.READ_EXTERNAL_STORAGE,
                                                Manifest.permission.WRITE_EXTERNAL_STORAGE
                                            )
                                        )
                                    }
                                },
                                modifier = Modifier.testTag("grant_storage_permission_button")
                            ) {
                                Icon(Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Grant")
                            }
                        }
                    }
                }
            }

            // 4 Toolchain Component Cards
            items(SdkComponentId.entries) { componentId ->
                val state = sdkState.components[componentId] ?: SdkComponentState(componentId)
                ToolchainComponentCard(
                    state = state,
                    isBusyGlobal = sdkState.isInstallingAll,
                    onInstallClick = { onInstallSingle(componentId) }
                )
            }

            // Verify with flutter doctor
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    imageVector = Icons.Default.MedicalServices,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.secondary
                                )
                                Spacer(Modifier.width(8.dp))
                                Text("Toolchain Diagnostics", style = MaterialTheme.typography.titleMedium)
                            }
                            OutlinedButton(
                                onClick = onVerifyDoctor,
                                enabled = !sdkState.isVerifyingDoctor && !sdkState.isInstallingAll,
                                modifier = Modifier.testTag("verify_flutter_doctor_button")
                            ) {
                                if (sdkState.isVerifyingDoctor) {
                                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                                    Spacer(Modifier.width(6.dp))
                                }
                                Text(stringResource(R.string.action_verify_doctor))
                            }
                        }

                        if (sdkState.doctorChecks.isNotEmpty()) {
                            Spacer(Modifier.height(10.dp))
                            sdkState.doctorChecks.forEach { check ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        imageVector = if (check.passed) Icons.Default.CheckCircle else Icons.Default.ErrorOutline,
                                        contentDescription = null,
                                        tint = if (check.passed) AccentMintSuccess else AccentCoralError,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    Column {
                                        Text(check.label, style = MaterialTheme.typography.titleSmall)
                                        Text(
                                            text = check.detail,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Editor Settings (Theme & Font Size)
            if (isSettingsMode) {
                item {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(14.dp)) {
                            Text("Editor Appearance", style = MaterialTheme.typography.titleMedium)
                            Spacer(Modifier.height(8.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                EditorThemeOption.entries.forEach { option ->
                                    FilterChip(
                                        selected = editorTheme == option,
                                        onClick = { onSelectTheme(option) },
                                        label = { Text(option.displayName) }
                                    )
                                }
                            }
                            Spacer(Modifier.height(10.dp))
                            Text(
                                text = "Editor Font Size: ${editorFontSize.toInt()} sp",
                                style = MaterialTheme.typography.labelMedium
                            )
                            Slider(
                                value = editorFontSize,
                                onValueChange = onChangeFontSize,
                                valueRange = 10f..22f,
                                steps = 11
                            )
                        }
                    }
                }
            }

            // Live Log Console
            if (sdkState.logs.isNotEmpty()) {
                item {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainerLowest,
                        shape = MaterialTheme.shapes.medium,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(12.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    imageVector = Icons.Default.Terminal,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(Modifier.width(6.dp))
                                Text("Installer Console", style = MaterialTheme.typography.labelMedium)
                            }
                            Spacer(Modifier.height(8.dp))
                            sdkState.logs.takeLast(14).forEach { line ->
                                Text(
                                    text = line,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }

            if (!isSettingsMode) {
                item {
                    Button(
                        onClick = onSkipOrContinue,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (sdkState.allCoreReady) AccentMintSuccess else MaterialTheme.colorScheme.secondary
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("continue_to_ide_button")
                    ) {
                        Text(
                            text = if (sdkState.allCoreReady) "Launch Flutter Studio Workspace"
                            else "Continue to IDE Welcome Screen"
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ToolchainComponentCard(
    state: SdkComponentState,
    isBusyGlobal: Boolean,
    onInstallClick: () -> Unit
) {
    val isActive = state.phase == InstallPhase.DOWNLOADING ||
        state.phase == InstallPhase.EXTRACTING ||
        state.phase == InstallPhase.CONFIGURING

    val statusColor = when (state.phase) {
        InstallPhase.INSTALLED -> AccentMintSuccess
        InstallPhase.FAILED -> AccentCoralError
        InstallPhase.DOWNLOADING, InstallPhase.EXTRACTING, InstallPhase.CONFIGURING -> MaterialTheme.colorScheme.primary
        InstallPhase.NOT_INSTALLED -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(state.id.title, style = MaterialTheme.typography.titleSmall)
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = state.id.estimatedSize,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Text(
                        text = state.id.description,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                Spacer(Modifier.width(8.dp))

                when {
                    isActive -> CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.5.dp)
                    state.phase == InstallPhase.INSTALLED -> {
                        IconButton(onClick = onInstallClick, enabled = !isBusyGlobal) {
                            Icon(
                                imageVector = Icons.Default.Refresh,
                                contentDescription = "Reinstall ${state.id.title}",
                                tint = AccentMintSuccess
                            )
                        }
                    }
                    else -> {
                        OutlinedButton(
                            onClick = onInstallClick,
                            enabled = !isBusyGlobal,
                            modifier = Modifier.testTag("install_${state.id.name.lowercase()}_button")
                        ) {
                            Text("Install")
                        }
                    }
                }
            }

            if (isActive) {
                Spacer(Modifier.height(10.dp))
                LinearProgressIndicator(
                    progress = { state.progress },
                    modifier = Modifier.fillMaxWidth()
                )
            }

            Spacer(Modifier.height(6.dp))
            Text(
                text = state.statusDetail,
                style = MaterialTheme.typography.bodySmall,
                color = statusColor
            )
        }
    }
}
