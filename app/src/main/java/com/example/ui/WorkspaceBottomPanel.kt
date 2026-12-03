package com.example.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Android
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.R
import com.example.lsp.DiagnosticSeverity
import com.example.lsp.LspDiagnostic
import com.example.terminal.TerminalManager
import com.example.ui.theme.AccentAmber
import com.example.ui.theme.AccentCoralError
import com.example.ui.theme.AccentMintSuccess
import com.example.ui.theme.ObsidianBackground
import com.termux.view.TerminalView
import java.io.File

@Composable
fun WorkspaceBottomPanel(
    workspace: WorkspaceUiState,
    diagnostics: List<LspDiagnostic>,
    terminalManager: TerminalManager,
    onSelectTab: (BottomPanelTab) -> Unit,
    onToggleExpand: () -> Unit,
    onJumpToDiagnostic: (LspDiagnostic) -> Unit,
    onInstallBuiltApk: () -> Unit,
    onDismissApkBanner: () -> Unit,
    modifier: Modifier = Modifier
) {
    val projectDir = workspace.projectDir ?: File("/")
    var ctrlActive by remember { mutableStateOf(false) }
    var altActive by remember { mutableStateOf(false) }

    Surface(
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        modifier = modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // Header Tab Bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surfaceVariant)
                    .padding(horizontal = 8.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                BottomTabChip(
                    label = stringResource(R.string.tab_terminal),
                    selected = workspace.bottomPanelTab == BottomPanelTab.TERMINAL,
                    onClick = { onSelectTab(BottomPanelTab.TERMINAL) },
                    modifier = Modifier.testTag("bottom_tab_terminal")
                )
                Spacer(Modifier.width(4.dp))
                BottomTabChip(
                    label = stringResource(R.string.tab_run_output),
                    selected = workspace.bottomPanelTab == BottomPanelTab.RUN_OUTPUT,
                    onClick = { onSelectTab(BottomPanelTab.RUN_OUTPUT) },
                    modifier = Modifier.testTag("bottom_tab_run_output")
                )
                Spacer(Modifier.width(4.dp))
                BottomTabChip(
                    label = "${stringResource(R.string.tab_problems)} (${diagnostics.size})",
                    selected = workspace.bottomPanelTab == BottomPanelTab.PROBLEMS,
                    badgeColor = if (diagnostics.any { it.severity == DiagnosticSeverity.ERROR }) AccentCoralError else null,
                    onClick = { onSelectTab(BottomPanelTab.PROBLEMS) },
                    modifier = Modifier.testTag("bottom_tab_problems")
                )
                Spacer(Modifier.weight(1f))
                if (workspace.bottomPanelTab == BottomPanelTab.TERMINAL) {
                    IconButton(
                        onClick = {
                            terminalManager.restartSession(
                                workingDirectory = projectDir,
                                onSessionUpdated = {},
                                onSessionEnded = {}
                            )
                        },
                        modifier = Modifier.size(34.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Refresh,
                            contentDescription = "Restart terminal shell",
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
                IconButton(
                    onClick = onToggleExpand,
                    modifier = Modifier
                        .size(34.dp)
                        .testTag("toggle_bottom_panel_button")
                ) {
                    Icon(
                        imageVector = if (workspace.isBottomPanelExpanded) Icons.Default.KeyboardArrowDown
                        else Icons.Default.KeyboardArrowUp,
                        contentDescription = "Toggle bottom panel"
                    )
                }
            }

            if (workspace.isBottomPanelExpanded) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                when (workspace.bottomPanelTab) {
                    BottomPanelTab.TERMINAL -> {
                        Column(modifier = Modifier.fillMaxSize()) {
                            // Extra Keys Strip for mobile terminal productivity
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(MaterialTheme.colorScheme.surface)
                                    .horizontalScroll(rememberScrollState())
                                    .padding(horizontal = 6.dp, vertical = 4.dp),
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                TerminalExtraKey("ESC") { terminalManager.sendRaw("\u001B") }
                                TerminalExtraKey("TAB") { terminalManager.sendRaw("\t") }
                                TerminalExtraKey(
                                    label = "CTRL",
                                    active = ctrlActive
                                ) {
                                    ctrlActive = !ctrlActive
                                    terminalManager.setCtrlArmed(ctrlActive)
                                }
                                TerminalExtraKey(
                                    label = "ALT",
                                    active = altActive
                                ) {
                                    altActive = !altActive
                                    terminalManager.setAltArmed(altActive)
                                }
                                TerminalExtraKey("↑") { terminalManager.sendRaw("\u001B[A") }
                                TerminalExtraKey("↓") { terminalManager.sendRaw("\u001B[B") }
                                TerminalExtraKey("←") { terminalManager.sendRaw("\u001B[D") }
                                TerminalExtraKey("→") { terminalManager.sendRaw("\u001B[C") }
                                TerminalExtraKey("CTRL+C") { terminalManager.sendRaw("\u0003") }
                                TerminalExtraKey("flutter doctor") { terminalManager.sendCommand("flutter doctor") }
                            }

                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .background(ObsidianBackground)
                            ) {
                                AndroidView(
                                    factory = { ctx ->
                                        TerminalView(ctx, null).apply {
                                            setBackgroundColor(android.graphics.Color.parseColor("#0D1117"))
                                            val session = terminalManager.getOrCreateSession(
                                                workingDirectory = projectDir,
                                                onSessionUpdated = {},
                                                onSessionEnded = {}
                                            )
                                            terminalManager.attachToView(this, session)
                                        }
                                    },
                                    modifier = Modifier.fillMaxSize()
                                )
                            }
                        }
                    }

                    BottomPanelTab.RUN_OUTPUT -> {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(ObsidianBackground)
                        ) {
                            if (workspace.builtApkFile != null) {
                                Surface(
                                    color = MaterialTheme.colorScheme.secondaryContainer,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 12.dp, vertical = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Android,
                                            contentDescription = null,
                                            tint = AccentMintSuccess
                                        )
                                        Spacer(Modifier.width(8.dp))
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text("Debug APK Ready", style = MaterialTheme.typography.titleSmall)
                                            Text(
                                                text = "build_outputs/app-debug.apk",
                                                style = MaterialTheme.typography.bodySmall
                                            )
                                        }
                                        Button(
                                            onClick = onInstallBuiltApk,
                                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                                            modifier = Modifier.testTag("install_built_apk_button")
                                        ) {
                                            Text("Install APK")
                                        }
                                        IconButton(onClick = onDismissApkBanner) {
                                            Icon(Icons.Default.Close, contentDescription = "Dismiss APK banner")
                                        }
                                    }
                                }
                            }

                            val listState = rememberLazyListState()
                            LaunchedEffect(workspace.runOutputLogs.size) {
                                if (workspace.runOutputLogs.isNotEmpty()) {
                                    listState.animateScrollToItem(workspace.runOutputLogs.lastIndex)
                                }
                            }

                            LazyColumn(
                                state = listState,
                                modifier = Modifier.fillMaxSize(),
                                contentPadding = PaddingValues(10.dp),
                                verticalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                if (workspace.runOutputLogs.isEmpty()) {
                                    item {
                                        Text(
                                            text = "Run output will stream here when launching `flutter run` or `flutter build apk --debug`.",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                } else {
                                    items(workspace.runOutputLogs) { line ->
                                        val color = when {
                                            line.contains("error", ignoreCase = true) ||
                                                line.contains("failed", ignoreCase = true) -> AccentCoralError
                                            line.contains("warning", ignoreCase = true) -> AccentAmber
                                            line.startsWith(">>") || line.startsWith("$") -> MaterialTheme.colorScheme.primary
                                            else -> MaterialTheme.colorScheme.onBackground
                                        }
                                        Text(
                                            text = line,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = color
                                        )
                                    }
                                }
                            }
                        }
                    }

                    BottomPanelTab.PROBLEMS -> {
                        LazyColumn(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(ObsidianBackground),
                            contentPadding = PaddingValues(8.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            if (diagnostics.isEmpty()) {
                                item {
                                    Text(
                                        text = "No problems detected by Dart Language Server.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = AccentMintSuccess,
                                        modifier = Modifier.padding(8.dp)
                                    )
                                }
                            } else {
                                items(diagnostics) { diag ->
                                    val icon = when (diag.severity) {
                                        DiagnosticSeverity.ERROR -> Icons.Default.ErrorOutline
                                        DiagnosticSeverity.WARNING -> Icons.Default.WarningAmber
                                        DiagnosticSeverity.INFO -> Icons.Default.Info
                                    }
                                    val tint = when (diag.severity) {
                                        DiagnosticSeverity.ERROR -> AccentCoralError
                                        DiagnosticSeverity.WARNING -> AccentAmber
                                        DiagnosticSeverity.INFO -> MaterialTheme.colorScheme.primary
                                    }
                                    Surface(
                                        color = MaterialTheme.colorScheme.surface,
                                        shape = MaterialTheme.shapes.small,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable { onJumpToDiagnostic(diag) }
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(10.dp),
                                            verticalAlignment = Alignment.Top
                                        ) {
                                            Icon(
                                                imageVector = icon,
                                                contentDescription = null,
                                                tint = tint,
                                                modifier = Modifier.size(16.dp)
                                            )
                                            Spacer(Modifier.width(8.dp))
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    text = diag.message,
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = MaterialTheme.colorScheme.onSurface
                                                )
                                                Text(
                                                    text = "${File(diag.filePath).name}:${diag.startLine + 1}:${diag.startColumn + 1}",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun BottomTabChip(
    label: String,
    selected: Boolean,
    badgeColor: Color? = null,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        color = if (selected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent,
        shape = MaterialTheme.shapes.small,
        modifier = modifier.clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (badgeColor != null) {
                Spacer(Modifier.width(5.dp))
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .background(badgeColor, shape = MaterialTheme.shapes.extraLarge)
                )
            }
        }
    }
}

@Composable
private fun TerminalExtraKey(
    label: String,
    active: Boolean = false,
    onClick: () -> Unit
) {
    Surface(
        color = if (active) MaterialTheme.colorScheme.primaryContainer
        else MaterialTheme.colorScheme.surfaceVariant,
        shape = MaterialTheme.shapes.extraSmall,
        border = BorderStroke(
            1.dp,
            if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline
        ),
        modifier = Modifier.clickable(onClick = onClick)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp)
        )
    }
}
