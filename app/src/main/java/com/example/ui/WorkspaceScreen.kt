package com.example.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoFixHigh
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Devices
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.ElectricBolt
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.adb.AdbUiState
import com.example.core.EditorThemeOption
import com.example.lsp.DartLspClient
import com.example.lsp.LspDiagnostic
import com.example.lsp.SoraEditorBridge
import com.example.terminal.TerminalManager
import com.example.ui.theme.AccentAmber
import com.example.ui.theme.AccentCoralError
import com.example.ui.theme.AccentMintSuccess
import com.example.ui.theme.ObsidianBackground
import io.github.rosemoe.sora.event.ContentChangeEvent
import io.github.rosemoe.sora.widget.CodeEditor
import java.io.File

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WorkspaceScreen(
    workspace: WorkspaceUiState,
    adbState: AdbUiState,
    diagnosticsByFile: Map<String, List<LspDiagnostic>>,
    allDiagnostics: List<LspDiagnostic>,
    isLspConnected: Boolean,
    editorTheme: EditorThemeOption,
    editorFontSize: Float,
    lspClient: DartLspClient,
    terminalManager: TerminalManager,
    onSelectDrawerTab: (LeftDrawerTab) -> Unit,
    onToggleFolder: (String) -> Unit,
    onOpenFile: (File) -> Unit,
    onRefreshTree: () -> Unit,
    onCreateFile: (File, String) -> Unit,
    onCreateFolder: (File, String) -> Unit,
    onRenameEntry: (File, String) -> Unit,
    onDeleteEntry: (File) -> Unit,
    onPubQueryChange: (String) -> Unit,
    onPubSearch: () -> Unit,
    onPubAddPackage: (String) -> Unit,
    onSelectTab: (String) -> Unit,
    onCloseTab: (String) -> Unit,
    onContentChanged: (String, String) -> Unit,
    onSaveActiveFile: () -> Unit,
    onFormatActiveFile: () -> Unit,
    onRunFlutter: () -> Unit,
    onHotReload: () -> Unit,
    onHotRestart: () -> Unit,
    onStopFlutter: () -> Unit,
    onBuildDebugApk: () -> Unit,
    onRunPubGet: () -> Unit,
    onInstallBuiltApk: () -> Unit,
    onDismissApkBanner: () -> Unit,
    onSelectBottomTab: (BottomPanelTab) -> Unit,
    onToggleBottomPanel: () -> Unit,
    onJumpToDiagnostic: (LspDiagnostic) -> Unit,
    onOpenWirelessAdb: () -> Unit,
    onOpenSdkSettings: () -> Unit,
    onNavigateHome: () -> Unit,
    onClearPendingJump: () -> Unit,
    onClearToast: () -> Unit
) {
    val context = LocalContext.current
    var isDrawerOpen by remember { mutableStateOf(false) }
    val snackbarHostState = remember { SnackbarHostState() }
    var showOverflowMenu by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        SoraEditorBridge.ensureInitialized(context)
    }

    LaunchedEffect(workspace.toastMessage) {
        val msg = workspace.toastMessage
        if (!msg.isNullOrBlank()) {
            snackbarHostState.showSnackbar(msg)
            onClearToast()
        }
    }

    BackHandler {
        if (isDrawerOpen) {
            isDrawerOpen = false
        } else {
            onNavigateHome()
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        // Layer 1: Full-screen Code Editor + Bottom Terminal (100% screen width)
        Scaffold(
            snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
            topBar = {
                TopAppBar(
                    navigationIcon = {
                        IconButton(
                            onClick = { isDrawerOpen = !isDrawerOpen },
                            modifier = Modifier.testTag("toggle_drawer_button")
                        ) {
                            Icon(Icons.Default.Menu, contentDescription = "Toggle File Explorer Drawer")
                        }
                    },
                        title = {
                            Column {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        text = workspace.projectDir?.name ?: "Workspace",
                                        style = MaterialTheme.typography.titleMedium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    Box(
                                        modifier = Modifier
                                            .size(8.dp)
                                            .background(
                                                color = if (isLspConnected) AccentMintSuccess else AccentAmber,
                                                shape = MaterialTheme.shapes.extraLarge
                                            )
                                    )
                                }
                                val selectedDevice = adbState.devices.firstOrNull {
                                    it.serial == adbState.selectedDeviceSerial
                                }
                                Text(
                                    text = selectedDevice?.displayLabel ?: "No ADB device",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.clickable(onClick = onOpenWirelessAdb)
                                )
                            }
                        },
                        actions = {
                            IconButton(
                                onClick = onOpenWirelessAdb,
                                modifier = Modifier.testTag("workspace_adb_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Devices,
                                    contentDescription = "Devices and Wireless ADB",
                                    tint = if (adbState.devices.any { it.isOnline }) AccentMintSuccess
                                    else MaterialTheme.colorScheme.onSurface
                                )
                            }

                            if (!workspace.isFlutterRunning) {
                                IconButton(
                                    onClick = onRunFlutter,
                                    modifier = Modifier.testTag("run_flutter_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.PlayArrow,
                                        contentDescription = "Run Flutter App",
                                        tint = AccentMintSuccess
                                    )
                                }
                            } else {
                                IconButton(
                                    onClick = onHotReload,
                                    modifier = Modifier.testTag("hot_reload_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.ElectricBolt,
                                        contentDescription = "Hot Reload",
                                        tint = AccentAmber
                                    )
                                }
                                IconButton(
                                    onClick = onHotRestart,
                                    modifier = Modifier.testTag("hot_restart_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Refresh,
                                        contentDescription = "Hot Restart",
                                        tint = MaterialTheme.colorScheme.primary
                                    )
                                }
                                IconButton(
                                    onClick = onStopFlutter,
                                    modifier = Modifier.testTag("stop_flutter_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Stop,
                                        contentDescription = "Stop Flutter App",
                                        tint = AccentCoralError
                                    )
                                }
                            }

                            Box {
                                IconButton(
                                    onClick = { showOverflowMenu = true },
                                    modifier = Modifier.testTag("workspace_more_button")
                                ) {
                                    if (workspace.isBuildingApk) {
                                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                                    } else {
                                        Icon(Icons.Default.MoreVert, contentDescription = "More workspace actions")
                                    }
                                }
                                DropdownMenu(
                                    expanded = showOverflowMenu,
                                    onDismissRequest = { showOverflowMenu = false }
                                ) {
                                    DropdownMenuItem(
                                        text = { Text("Save Current File") },
                                        leadingIcon = { Icon(Icons.Default.Save, contentDescription = null) },
                                        onClick = {
                                            showOverflowMenu = false
                                            onSaveActiveFile()
                                        }
                                    )
                                    DropdownMenuItem(
                                        text = { Text("Run flutter pub get") },
                                        leadingIcon = { Icon(Icons.Default.Download, contentDescription = null) },
                                        onClick = {
                                            showOverflowMenu = false
                                            onRunPubGet()
                                        }
                                    )
                                    DropdownMenuItem(
                                        text = { Text("Build Debug APK") },
                                        leadingIcon = { Icon(Icons.Default.Build, contentDescription = null) },
                                        enabled = !workspace.isBuildingApk,
                                        onClick = {
                                            showOverflowMenu = false
                                            onBuildDebugApk()
                                        }
                                    )
                                    DropdownMenuItem(
                                        text = { Text("SDK Manager & Settings") },
                                        leadingIcon = { Icon(Icons.Default.Settings, contentDescription = null) },
                                        onClick = {
                                            showOverflowMenu = false
                                            onOpenSdkSettings()
                                        }
                                    )
                                    DropdownMenuItem(
                                        text = { Text("Close Project") },
                                        leadingIcon = { Icon(Icons.Default.Home, contentDescription = null) },
                                        onClick = {
                                            showOverflowMenu = false
                                            onNavigateHome()
                                        }
                                    )
                                }
                            }
                        },
                        colors = TopAppBarDefaults.topAppBarColors(
                            containerColor = MaterialTheme.colorScheme.surface
                        )
                    )
                }
            ) { innerPadding ->
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                ) {
                    // Open File Tabs Strip
                    if (workspace.openTabs.isNotEmpty()) {
                        LazyRow(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(MaterialTheme.colorScheme.surface),
                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            items(workspace.openTabs, key = { it.filePath }) { tab ->
                                val selected = tab.filePath == workspace.activeTabPath
                                Surface(
                                    color = if (selected) MaterialTheme.colorScheme.primaryContainer
                                    else MaterialTheme.colorScheme.surfaceVariant,
                                    shape = MaterialTheme.shapes.small,
                                    border = if (selected) BorderStroke(1.dp, MaterialTheme.colorScheme.primary) else null,
                                    modifier = Modifier.clickable { onSelectTab(tab.filePath) }
                                ) {
                                    Row(
                                        modifier = Modifier.padding(start = 10.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = if (tab.isDirty) "${tab.fileName} •" else tab.fileName,
                                            style = MaterialTheme.typography.labelMedium,
                                            color = if (selected) MaterialTheme.colorScheme.primary
                                            else MaterialTheme.colorScheme.onSurface
                                        )
                                        Spacer(Modifier.width(4.dp))
                                        IconButton(
                                            onClick = { onCloseTab(tab.filePath) },
                                            modifier = Modifier.size(20.dp)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.Close,
                                                contentDescription = "Close ${tab.fileName}",
                                                modifier = Modifier.size(13.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    }

                    // Center Pane: Sora Code Editor + Quick Symbol Toolbar
                    Box(
                        modifier = Modifier
                            .weight(if (workspace.isBottomPanelExpanded) 1.15f else 1f)
                            .fillMaxWidth()
                            .background(ObsidianBackground)
                    ) {
                        val activeTab = workspace.activeTab
                        if (activeTab == null) {
                            Box(
                                modifier = Modifier.fillMaxSize(),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = "Select a file from Explorer to start editing.",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        } else {
                            SoraCodeEditorPane(
                                filePath = activeTab.filePath,
                                content = activeTab.content,
                                diagnostics = diagnosticsByFile[activeTab.filePath].orEmpty(),
                                editorTheme = editorTheme,
                                editorFontSize = editorFontSize,
                                pendingJump = workspace.pendingJump,
                                lspClient = lspClient,
                                onContentChanged = onContentChanged,
                                onFormatCode = onFormatActiveFile,
                                onSaveFile = onSaveActiveFile,
                                onClearPendingJump = onClearPendingJump
                            )
                        }
                    }

                    // Bottom Collapsible Panel: Terminal, Run Output, Problems
                    val bottomModifier = if (workspace.isBottomPanelExpanded) {
                        Modifier.weight(0.85f)
                    } else {
                        Modifier.height(42.dp)
                    }
                    WorkspaceBottomPanel(
                        workspace = workspace,
                        diagnostics = allDiagnostics,
                        terminalManager = terminalManager,
                        onSelectTab = onSelectBottomTab,
                        onToggleExpand = onToggleBottomPanel,
                        onJumpToDiagnostic = onJumpToDiagnostic,
                        onInstallBuiltApk = onInstallBuiltApk,
                        onDismissApkBanner = onDismissApkBanner,
                        modifier = bottomModifier
                    )
                }
            }

        // Layer 2: Dark clickable scrim behind sliding Explorer drawer
        AnimatedVisibility(
            visible = isDrawerOpen,
            enter = fadeIn(),
            exit = fadeOut()
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.58f))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) {
                        isDrawerOpen = false
                    }
                    .testTag("drawer_scrim")
            )
        }

        // Layer 3: Sliding File Explorer / Pub.dev overlay drawer
        AnimatedVisibility(
            visible = isDrawerOpen,
            enter = slideInHorizontally(initialOffsetX = { -it }),
            exit = slideOutHorizontally(targetOffsetX = { -it }),
            modifier = Modifier.align(Alignment.CenterStart)
        ) {
            Surface(
                color = MaterialTheme.colorScheme.surface,
                tonalElevation = 6.dp,
                shadowElevation = 12.dp,
                modifier = Modifier
                    .widthIn(max = 300.dp)
                    .fillMaxWidth(0.78f)
                    .fillMaxHeight()
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Vertical + WindowInsetsSides.Start))
                    .testTag("file_explorer_drawer")
            ) {
                WorkspaceDrawerContent(
                    workspace = workspace,
                    onSelectDrawerTab = onSelectDrawerTab,
                    onToggleFolder = onToggleFolder,
                    onOpenFile = { file ->
                        isDrawerOpen = false
                        onOpenFile(file)
                    },
                    onRefreshTree = onRefreshTree,
                    onCreateFile = onCreateFile,
                    onCreateFolder = onCreateFolder,
                    onRenameEntry = onRenameEntry,
                    onDeleteEntry = onDeleteEntry,
                    onPubQueryChange = onPubQueryChange,
                    onPubSearch = onPubSearch,
                    onPubAddPackage = onPubAddPackage,
                    onCloseDrawer = { isDrawerOpen = false }
                )
            }
        }
    }
}

@Composable
private fun SoraCodeEditorPane(
    filePath: String,
    content: String,
    diagnostics: List<LspDiagnostic>,
    editorTheme: EditorThemeOption,
    editorFontSize: Float,
    pendingJump: CursorJumpRequest?,
    lspClient: DartLspClient,
    onContentChanged: (String, String) -> Unit,
    onFormatCode: () -> Unit,
    onSaveFile: () -> Unit,
    onClearPendingJump: () -> Unit
) {
    val context = LocalContext.current
    var editorRef by remember { mutableStateOf<CodeEditor?>(null) }
    var loadedFilePath by remember { mutableStateOf<String?>(null) }
    val suppressEvents = remember { booleanArrayOf(false) }
    val currentFilePath by rememberUpdatedState(filePath)
    val currentOnChanged by rememberUpdatedState(onContentChanged)

    Column(modifier = Modifier.fillMaxSize()) {
        AndroidView(
            factory = { ctx ->
                CodeEditor(ctx).apply {
                    SoraEditorBridge.ensureInitialized(ctx)
                    SoraEditorBridge.applyTypeface(ctx, this)
                    SoraEditorBridge.applyTheme(this, editorTheme)
                    setTextSize(editorFontSize)
                    isWordwrap = false
                    tabWidth = 2
                    subscribeEvent(ContentChangeEvent::class.java) { _, _ ->
                        if (!suppressEvents[0]) {
                            currentOnChanged(currentFilePath, text.toString())
                        }
                    }
                    editorRef = this
                }
            },
            update = { editor ->
                editorRef = editor
                SoraEditorBridge.applyTheme(editor, editorTheme)
                editor.setTextSize(editorFontSize)

                if (loadedFilePath != filePath || editor.text.toString() != content) {
                    val isNewFile = loadedFilePath != filePath
                    suppressEvents[0] = true
                    editor.setText(content)
                    suppressEvents[0] = false
                    if (isNewFile) {
                        loadedFilePath = filePath
                        SoraEditorBridge.applyLanguageForFile(editor, filePath, lspClient)
                    }
                }
                SoraEditorBridge.applyDiagnostics(editor, diagnostics)

                if (pendingJump != null && pendingJump.filePath == filePath) {
                    val safeLine = pendingJump.line.coerceIn(0, (editor.text.lineCount - 1).coerceAtLeast(0))
                    val safeCol = pendingJump.column.coerceIn(0, editor.text.getColumnCount(safeLine))
                    editor.setSelection(safeLine, safeCol)
                    editor.ensurePositionVisible(safeLine, safeCol)
                    onClearPendingJump()
                }
            },
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
        )

        // Quick Symbol Toolbar above keyboard / bottom panel
        QuickSymbolToolbar(
            onInsert = { symbol ->
                editorRef?.let { editor ->
                    editor.insertText(symbol, symbol.length)
                }
            },
            onFormat = onFormatCode,
            onSave = onSaveFile
        )
    }
}

@Composable
private fun QuickSymbolToolbar(
    onInsert: (String) -> Unit,
    onFormat: () -> Unit,
    onSave: () -> Unit
) {
    val symbols = listOf("{", "}", "(", ")", ";", ":", "=", "<", ">")
    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 6.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            symbols.forEach { sym ->
                SymbolButton(label = sym, onClick = { onInsert(sym) })
            }
            SymbolButton(label = "Tab", onClick = { onInsert("  ") })
            Surface(
                color = MaterialTheme.colorScheme.primaryContainer,
                shape = MaterialTheme.shapes.extraSmall,
                modifier = Modifier
                    .clickable(onClick = onFormat)
                    .testTag("format_code_button")
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Default.AutoFixHigh,
                        contentDescription = "Format Code",
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(14.dp)
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = "Format",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }
            Surface(
                color = MaterialTheme.colorScheme.secondaryContainer,
                shape = MaterialTheme.shapes.extraSmall,
                modifier = Modifier
                    .clickable(onClick = onSave)
                    .testTag("quick_save_button")
            ) {
                Text(
                    text = "Save",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.secondary,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp)
                )
            }
        }
    }
}

@Composable
private fun SymbolButton(
    label: String,
    onClick: () -> Unit
) {
    Surface(
        color = MaterialTheme.colorScheme.surface,
        shape = MaterialTheme.shapes.extraSmall,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        modifier = Modifier.clickable(onClick = onClick)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
        )
    }
}
