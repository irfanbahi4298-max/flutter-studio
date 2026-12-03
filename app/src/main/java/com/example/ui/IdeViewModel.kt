package com.example.ui

import android.app.Application
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.adb.AdbRepository
import com.example.adb.AdbUiState
import com.example.core.EditorThemeOption
import com.example.core.EnvironmentConfig
import com.example.core.IdeExecutionService
import com.example.core.IdePreferences
import com.example.core.InteractiveProcessSession
import com.example.core.ProcessRunner
import com.example.lsp.DartLspClient
import com.example.lsp.LspDiagnostic
import com.example.project.FileNode
import com.example.project.FlutterTemplate
import com.example.project.OpenEditorTab
import com.example.project.ProjectRepository
import com.example.project.PubPackage
import com.example.project.RecentProject
import com.example.sdk.DartSdkCacheManager
import com.example.sdk.SdkComponentId
import com.example.sdk.SdkManagerRepository
import com.example.sdk.SdkManagerState
import com.example.terminal.TerminalManager
import com.example.terminal.TerminalSessionManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

enum class BottomPanelTab {
    TERMINAL,
    RUN_OUTPUT,
    PROBLEMS
}

enum class LeftDrawerTab {
    EXPLORER,
    PUB_DEV
}

data class CursorJumpRequest(
    val filePath: String,
    val line: Int,
    val column: Int,
    val nonce: Long = System.nanoTime()
)

data class WorkspaceUiState(
    val projectDir: File? = null,
    val fileTree: List<FileNode> = emptyList(),
    val expandedFolders: Set<String> = emptySet(),
    val openTabs: List<OpenEditorTab> = emptyList(),
    val activeTabPath: String? = null,
    val leftDrawerTab: LeftDrawerTab = LeftDrawerTab.EXPLORER,
    val bottomPanelTab: BottomPanelTab = BottomPanelTab.TERMINAL,
    val isBottomPanelExpanded: Boolean = true,
    val runOutputLogs: List<String> = emptyList(),
    val isFlutterRunning: Boolean = false,
    val isBuildingApk: Boolean = false,
    val builtApkFile: File? = null,
    val pubSearchQuery: String = "",
    val pubSearchResults: List<PubPackage> = emptyList(),
    val isSearchingPub: Boolean = false,
    val pubStatusMessage: String? = null,
    val toastMessage: String? = null,
    val pendingJump: CursorJumpRequest? = null,
    val isCreatingProject: Boolean = false,
    val creatingProjectName: String? = null,
    val createProjectError: String? = null
) {
    val activeTab: OpenEditorTab?
        get() = openTabs.firstOrNull { it.filePath == activeTabPath }
}

class IdeViewModel(application: Application) : AndroidViewModel(application) {

    val envConfig = EnvironmentConfig(application)
    val preferences = IdePreferences(application)
    val processRunner = ProcessRunner(envConfig)
    val terminalSessionManager = TerminalSessionManager(application, envConfig, processRunner)
    val sdkRepository = SdkManagerRepository(
        context = application,
        envConfig = envConfig,
        processRunner = processRunner,
        terminalSessionManager = terminalSessionManager
    )
    val dartCacheManager = DartSdkCacheManager(envConfig, processRunner)
    val projectRepository = ProjectRepository(
        context = application,
        envConfig = envConfig,
        processRunner = processRunner,
        dartCacheManager = dartCacheManager,
        terminalSessionManager = terminalSessionManager
    )
    val adbRepository = AdbRepository(application, envConfig, processRunner)
    val lspClient = DartLspClient(envConfig)
    val terminalManager: TerminalManager = terminalSessionManager.interactiveTerminal

    val sdkState: StateFlow<SdkManagerState> = sdkRepository.state
    val adbState: StateFlow<AdbUiState> = adbRepository.state
    val terminalOutputLines: StateFlow<List<String>> = terminalSessionManager.outputLines
    val activeTerminalCommand: StateFlow<String?> = terminalSessionManager.activeCommand
    val diagnosticsByFile: StateFlow<Map<String, List<LspDiagnostic>>> = lspClient.diagnosticsByFile
    val allDiagnostics: StateFlow<List<LspDiagnostic>> = lspClient.allDiagnostics
    val isLspConnected: StateFlow<Boolean> = lspClient.isConnected

    val recentProjects: StateFlow<List<RecentProject>> = preferences.recentProjects
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val editorTheme: StateFlow<EditorThemeOption> = preferences.editorTheme
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), EditorThemeOption.VSCODE_DARK_PLUS)
    val editorFontSize: StateFlow<Float> = preferences.editorFontSize
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 13.5f)
    val setupSkipped: StateFlow<Boolean> = preferences.setupSkipped
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

    private val _workspace = MutableStateFlow(WorkspaceUiState())
    val workspace: StateFlow<WorkspaceUiState> = _workspace.asStateFlow()

    private val _initialSetupRequired = MutableStateFlow<Boolean?>(null)
    val initialSetupRequired: StateFlow<Boolean?> = _initialSetupRequired.asStateFlow()

    private var activeRunSession: InteractiveProcessSession? = null
    private var createProjectJob: Job? = null
    private var lspSyncJob: Job? = null

    init {
        viewModelScope.launch {
            terminalSessionManager.outputLines.collect { lines ->
                _workspace.update { it.copy(runOutputLogs = lines) }
            }
        }
        viewModelScope.launch {
            envConfig.ensureBaseDirectories()
            if (envConfig.isFlutterInstalled() && envConfig.resolveDartBinary() != null) {
                launch(Dispatchers.IO) {
                    dartCacheManager.ensureValidDartCache(forceRepair = false)
                }
            }
            sdkRepository.refreshInstalledStatus()
            adbRepository.refreshAvailability()
            val skipped = preferences.setupSkipped.first()
            val ready = envConfig.areAllToolchainsInstalled()
            _initialSetupRequired.value = !ready && !skipped
        }
    }

    fun installAllToolchains() {
        viewModelScope.launch {
            sdkRepository.installAllToolchains()
            if (envConfig.areAllToolchainsInstalled()) {
                preferences.setSetupCompleted(true)
            }
            adbRepository.refreshAvailability()
        }
    }

    fun installSingleComponent(id: SdkComponentId) {
        viewModelScope.launch {
            sdkRepository.installSingleComponent(id)
            adbRepository.refreshAvailability()
        }
    }

    fun verifyFlutterDoctor() {
        viewModelScope.launch {
            sdkRepository.runFlutterDoctorVerification()
        }
    }

    fun clearSdkError() {
        sdkRepository.clearError()
    }

    fun skipSetupForNow() {
        viewModelScope.launch {
            preferences.setSetupSkipped(true)
            _initialSetupRequired.value = false
        }
    }

    fun setEditorTheme(theme: EditorThemeOption) {
        viewModelScope.launch {
            preferences.setEditorTheme(theme)
        }
    }

    fun setEditorFontSize(sizeSp: Float) {
        viewModelScope.launch {
            preferences.setEditorFontSize(sizeSp)
        }
    }

    fun clearCreateProjectError() {
        _workspace.update { it.copy(createProjectError = null) }
    }

    fun cancelProjectCreation() {
        createProjectJob?.cancel()
        createProjectJob = null
        terminalSessionManager.cancelActiveCommand()
        IdeExecutionService.stop(getApplication())
        _workspace.update {
            it.copy(
                isCreatingProject = false,
                creatingProjectName = null
            )
        }
        showToast("Project creation cancelled")
    }

    fun createNewFlutterProject(
        name: String,
        organization: String,
        template: FlutterTemplate,
        destinationDir: File,
        onSuccessOpen: (File) -> Unit
    ) {
        createProjectJob?.cancel()
        terminalSessionManager.clearOutput()
        terminalSessionManager.appendLine("Preparing Flutter workspace for '$name'...")
        _workspace.update {
            it.copy(
                isCreatingProject = true,
                creatingProjectName = name,
                createProjectError = null,
                bottomPanelTab = BottomPanelTab.RUN_OUTPUT
            )
        }
        createProjectJob = viewModelScope.launch {
            try {
                val result = projectRepository.createFlutterProject(
                    name = name,
                    org = organization,
                    template = template,
                    parentDir = destinationDir
                ) { _ ->
                    // Lines are streamed via shared TerminalSessionManager
                }
                _workspace.update {
                    it.copy(
                        isCreatingProject = false,
                        creatingProjectName = null
                    )
                }
                result.onSuccess { projectDir ->
                    openProject(projectDir, preserveLogs = true)
                    onSuccessOpen(projectDir)
                }.onFailure { err ->
                    val msg = err.message ?: "Project creation failed"
                    _workspace.update { it.copy(createProjectError = msg) }
                    showToast(msg)
                }
            } catch (_: CancellationException) {
                _workspace.update {
                    it.copy(
                        isCreatingProject = false,
                        creatingProjectName = null
                    )
                }
            } catch (t: Throwable) {
                val msg = "Project creation crashed: ${t.message ?: t.javaClass.simpleName}"
                _workspace.update {
                    it.copy(
                        isCreatingProject = false,
                        creatingProjectName = null,
                        createProjectError = msg
                    )
                }
                showToast(msg)
            }
        }
    }

    fun openProject(projectDir: File, preserveLogs: Boolean = false) {
        if (!projectDir.exists() || !projectDir.isDirectory) {
            showToast("Project folder not found: ${projectDir.absolutePath}")
            return
        }
        viewModelScope.launch {
            try {
                if (!preserveLogs) {
                    terminalSessionManager.clearOutput()
                }
                val libDir = File(projectDir, "lib")
                val initialExpanded = buildSet {
                    if (libDir.exists()) add(libDir.absolutePath)
                }
                val tree = projectRepository.buildFileTree(projectDir, initialExpanded)
                val entryFile = projectRepository.resolveProjectDefaultEntryFile(projectDir)
                val tabs = if (entryFile != null) {
                    val content = projectRepository.readFileContent(entryFile)
                    listOf(OpenEditorTab(entryFile.absolutePath, entryFile.name, content, false))
                } else {
                    emptyList()
                }

                _workspace.update {
                    it.copy(
                        projectDir = projectDir,
                        fileTree = tree,
                        expandedFolders = initialExpanded,
                        openTabs = tabs,
                        activeTabPath = tabs.firstOrNull()?.filePath,
                        builtApkFile = null,
                        runOutputLogs = if (preserveLogs) terminalSessionManager.outputLines.value else emptyList(),
                        bottomPanelTab = if (preserveLogs) BottomPanelTab.RUN_OUTPUT else it.bottomPanelTab
                    )
                }

                preferences.upsertRecentProject(
                    RecentProject(
                        name = projectDir.name,
                        path = projectDir.absolutePath,
                        lastOpenedMillis = System.currentTimeMillis()
                    )
                )

                // Restart LSP in new workspace
                val started = lspClient.start(projectDir)
                if (started && entryFile != null && entryFile.extension == "dart") {
                    lspClient.didOpen(entryFile, tabs.first().content)
                }
                adbRepository.refreshDevices()
            } catch (t: Throwable) {
                showToast("Failed to open project: ${t.message ?: t.javaClass.simpleName}")
            }
        }
    }

    fun removeRecentProject(path: String) {
        viewModelScope.launch {
            preferences.removeRecentProject(path)
        }
    }

    fun toggleFolder(folderPath: String) {
        val projectDir = _workspace.value.projectDir ?: return
        viewModelScope.launch {
            val current = _workspace.value.expandedFolders
            val updated = if (current.contains(folderPath)) current - folderPath else current + folderPath
            val tree = projectRepository.buildFileTree(projectDir, updated)
            _workspace.update { it.copy(expandedFolders = updated, fileTree = tree) }
        }
    }

    fun refreshFileTree() {
        val projectDir = _workspace.value.projectDir ?: return
        viewModelScope.launch {
            val tree = projectRepository.buildFileTree(projectDir, _workspace.value.expandedFolders)
            _workspace.update { it.copy(fileTree = tree) }
        }
    }

    fun openFile(file: File, jumpLine: Int? = null, jumpColumn: Int? = null) {
        if (!file.exists() || !file.isFile) return
        viewModelScope.launch {
            val existing = _workspace.value.openTabs.firstOrNull { it.filePath == file.absolutePath }
            if (existing != null) {
                _workspace.update {
                    it.copy(
                        activeTabPath = existing.filePath,
                        pendingJump = if (jumpLine != null) {
                            CursorJumpRequest(existing.filePath, jumpLine, jumpColumn ?: 0)
                        } else null
                    )
                }
                return@launch
            }
            val content = projectRepository.readFileContent(file)
            val newTab = OpenEditorTab(
                filePath = file.absolutePath,
                fileName = file.name,
                content = content,
                isDirty = false
            )
            _workspace.update {
                it.copy(
                    openTabs = it.openTabs + newTab,
                    activeTabPath = newTab.filePath,
                    pendingJump = if (jumpLine != null) {
                        CursorJumpRequest(newTab.filePath, jumpLine, jumpColumn ?: 0)
                    } else null
                )
            }
            if (file.extension.equals("dart", ignoreCase = true)) {
                lspClient.didOpen(file, content)
            }
        }
    }

    fun clearPendingJump() {
        _workspace.update { it.copy(pendingJump = null) }
    }

    fun selectTab(filePath: String) {
        _workspace.update { it.copy(activeTabPath = filePath) }
    }

    fun closeTab(filePath: String) {
        _workspace.update { current ->
            val remaining = current.openTabs.filterNot { it.filePath == filePath }
            val nextActive = if (current.activeTabPath == filePath) {
                remaining.lastOrNull()?.filePath
            } else {
                current.activeTabPath
            }
            current.copy(openTabs = remaining, activeTabPath = nextActive)
        }
    }

    fun onEditorContentChanged(filePath: String, newText: String) {
        _workspace.update { current ->
            val updatedTabs = current.openTabs.map { tab ->
                if (tab.filePath == filePath) {
                    if (tab.content == newText) tab else tab.copy(content = newText, isDirty = true)
                } else tab
            }
            current.copy(openTabs = updatedTabs)
        }

        if (filePath.endsWith(".dart", ignoreCase = true)) {
            lspSyncJob?.cancel()
            lspSyncJob = viewModelScope.launch {
                delay(280L)
                lspClient.didChange(File(filePath), newText)
            }
        }
    }

    fun saveActiveFile() {
        val active = _workspace.value.activeTab ?: return
        viewModelScope.launch {
            val file = File(active.filePath)
            val ok = projectRepository.writeFileContent(file, active.content)
            if (ok) {
                _workspace.update { current ->
                    current.copy(
                        openTabs = current.openTabs.map {
                            if (it.filePath == active.filePath) it.copy(isDirty = false) else it
                        }
                    )
                }
                if (file.extension.equals("dart", ignoreCase = true)) {
                    lspClient.didSave(file, active.content)
                }
                showToast("Saved ${active.fileName}")
            } else {
                showToast("Failed to save ${active.fileName}")
            }
        }
    }

    fun formatActiveFile() {
        val active = _workspace.value.activeTab ?: return
        val file = File(active.filePath)
        if (!file.extension.equals("dart", ignoreCase = true)) {
            showToast("Formatting is supported for Dart files")
            return
        }
        viewModelScope.launch {
            projectRepository.writeFileContent(file, active.content)
            val dartBin = envConfig.resolveDartBinary()
            if (dartBin != null) {
                val res = if (envConfig.isProotEnvironmentReady()) {
                    processRunner.runProotCommand(
                        guestCommand = listOf(
                            envConfig.toContainerPath(dartBin),
                            "format",
                            envConfig.toContainerPath(file)
                        ),
                        workingDir = _workspace.value.projectDir,
                        asRoot = !envConfig.isDeveloperUserReady()
                    )
                } else {
                    processRunner.runCommand(
                        command = listOf(dartBin.absolutePath, "format", file.absolutePath),
                        workingDir = _workspace.value.projectDir
                    )
                }
                if (res.exitCode == 0) {
                    val formatted = projectRepository.readFileContent(file)
                    _workspace.update { current ->
                        current.copy(
                            openTabs = current.openTabs.map {
                                if (it.filePath == file.absolutePath) {
                                    it.copy(content = formatted, isDirty = false)
                                } else it
                            }
                        )
                    }
                    lspClient.didChange(file, formatted)
                    showToast("Formatted ${active.fileName}")
                    return@launch
                }
            }
            val edits = lspClient.formatDocument(file)
            if (edits.isNotEmpty()) {
                val fullReplace = edits.firstOrNull()?.newText
                if (fullReplace != null && edits.size == 1 && edits.first().startLine == 0) {
                    onEditorContentChanged(file.absolutePath, fullReplace)
                    showToast("Formatted via Dart LSP")
                }
            } else {
                showToast("Dart formatter unavailable — install Flutter SDK first")
            }
        }
    }

    fun createNewFile(parentDir: File, fileName: String) {
        viewModelScope.launch {
            val res = projectRepository.createFile(parentDir, fileName)
            res.onSuccess { created ->
                refreshFileTree()
                openFile(created)
            }.onFailure {
                showToast(it.message ?: "Failed to create file")
            }
        }
    }

    fun createNewFolder(parentDir: File, folderName: String) {
        viewModelScope.launch {
            val res = projectRepository.createFolder(parentDir, folderName)
            res.onSuccess { folder ->
                _workspace.update { it.copy(expandedFolders = it.expandedFolders + folder.absolutePath) }
                refreshFileTree()
            }.onFailure {
                showToast(it.message ?: "Failed to create folder")
            }
        }
    }

    fun renameFileOrFolder(target: File, newName: String) {
        viewModelScope.launch {
            val oldPath = target.absolutePath
            val res = projectRepository.renameEntry(target, newName)
            res.onSuccess { renamed ->
                _workspace.update { current ->
                    current.copy(
                        openTabs = current.openTabs.map { tab ->
                            if (tab.filePath == oldPath) {
                                tab.copy(filePath = renamed.absolutePath, fileName = renamed.name)
                            } else tab
                        },
                        activeTabPath = if (current.activeTabPath == oldPath) {
                            renamed.absolutePath
                        } else current.activeTabPath
                    )
                }
                refreshFileTree()
            }.onFailure {
                showToast(it.message ?: "Rename failed")
            }
        }
    }

    fun deleteFileOrFolder(target: File) {
        viewModelScope.launch {
            val deletedPath = target.absolutePath
            if (projectRepository.deleteEntry(target)) {
                _workspace.update { current ->
                    val remaining = current.openTabs.filterNot { it.filePath.startsWith(deletedPath) }
                    current.copy(
                        openTabs = remaining,
                        activeTabPath = if (current.activeTabPath?.startsWith(deletedPath) == true) {
                            remaining.lastOrNull()?.filePath
                        } else current.activeTabPath
                    )
                }
                refreshFileTree()
            } else {
                showToast("Could not delete ${target.name}")
            }
        }
    }

    fun setLeftDrawerTab(tab: LeftDrawerTab) {
        _workspace.update { it.copy(leftDrawerTab = tab) }
    }

    fun setBottomPanelTab(tab: BottomPanelTab) {
        _workspace.update { it.copy(bottomPanelTab = tab, isBottomPanelExpanded = true) }
    }

    fun toggleBottomPanelExpanded() {
        _workspace.update { it.copy(isBottomPanelExpanded = !it.isBottomPanelExpanded) }
    }

    fun onPubQueryChange(query: String) {
        _workspace.update { it.copy(pubSearchQuery = query) }
    }

    fun searchPubDev() {
        val query = _workspace.value.pubSearchQuery
        viewModelScope.launch {
            _workspace.update { it.copy(isSearchingPub = true, pubStatusMessage = null) }
            val result = projectRepository.searchPubPackages(query)
            result.onSuccess { list ->
                _workspace.update {
                    it.copy(
                        pubSearchResults = list,
                        isSearchingPub = false,
                        pubStatusMessage = if (list.isEmpty()) "No packages found" else null
                    )
                }
            }.onFailure { err ->
                _workspace.update {
                    it.copy(
                        isSearchingPub = false,
                        pubStatusMessage = "pub.dev error: ${err.message}"
                    )
                }
            }
        }
    }

    fun addPubPackage(packageName: String) {
        val projectDir = _workspace.value.projectDir ?: return
        viewModelScope.launch {
            _workspace.update {
                it.copy(
                    bottomPanelTab = BottomPanelTab.RUN_OUTPUT,
                    isBottomPanelExpanded = true,
                    pubStatusMessage = "Running flutter pub add $packageName..."
                )
            }
            val result = projectRepository.addPubPackage(projectDir, packageName) {}
            if (result.exitCode == 0) {
                _workspace.update { it.copy(pubStatusMessage = "Added $packageName") }
                showToast("Added $packageName to pubspec.yaml")
                refreshFileTree()
            } else {
                _workspace.update { it.copy(pubStatusMessage = "pub add failed (exit ${result.exitCode})") }
            }
        }
    }

    fun runPubGet() {
        val projectDir = _workspace.value.projectDir ?: return
        viewModelScope.launch {
            _workspace.update {
                it.copy(
                    bottomPanelTab = BottomPanelTab.RUN_OUTPUT,
                    isBottomPanelExpanded = true
                )
            }
            val res = projectRepository.runPubGet(projectDir) {}
            if (res.exitCode == 0) {
                showToast("flutter pub get finished")
                refreshFileTree()
            } else {
                showToast("flutter pub get failed (exit ${res.exitCode})")
            }
        }
    }

    fun runFlutterApp() {
        val projectDir = _workspace.value.projectDir ?: return
        if (_workspace.value.isFlutterRunning) return

        val flutterBin = envConfig.resolveFlutterBinary()
        if (flutterBin == null) {
            showToast("Flutter SDK not installed. Open SDK Manager first.")
            return
        }

        // Save all dirty tabs before running
        viewModelScope.launch {
            try {
                saveAllDirtyTabs()
                envConfig.writeShellProfile()
                if (envConfig.resolveDartBinary() != null) {
                    dartCacheManager.ensureValidDartCache(forceRepair = false) { line -> appendRunLog(line) }
                }
                processRunner.ensureFlutterGitRepository { line -> appendRunLog(line) }
                if (adbState.value.selectedDeviceSerial.isNullOrBlank()) {
                    adbRepository.refreshDevices()
                }
                val deviceId = adbState.value.selectedDeviceSerial
                val displayCmd = buildString {
                    append("flutter run")
                    if (!deviceId.isNullOrBlank()) {
                        append(" -d $deviceId")
                    }
                }
                terminalSessionManager.setSessionBanner(displayCmd)
                _workspace.update {
                    it.copy(
                        isFlutterRunning = true,
                        bottomPanelTab = BottomPanelTab.RUN_OUTPUT,
                        isBottomPanelExpanded = true
                    )
                }
                IdeExecutionService.startOrUpdate(getApplication(), "flutter run (${projectDir.name})")

                activeRunSession = if (envConfig.isProotEnvironmentReady()) {
                    val guestCmd = buildList {
                        add("${EnvironmentConfig.CONTAINER_FLUTTER_ROOT}/bin/flutter")
                        add("run")
                        if (!deviceId.isNullOrBlank()) {
                            add("-d")
                            add(deviceId)
                        }
                    }
                    processRunner.startProotInteractiveSession(
                        guestCommand = guestCmd,
                        workingDir = projectDir,
                        asRoot = !envConfig.isDeveloperUserReady(),
                        onLine = { line -> appendRunLog(line) },
                        onExit = { code ->
                            appendRunLog("Process exited with code $code")
                            _workspace.update { it.copy(isFlutterRunning = false) }
                            activeRunSession = null
                            IdeExecutionService.stop(getApplication())
                        }
                    )
                } else {
                    val shell = envConfig.resolveShellBinary()
                    val cmd = buildList {
                        add(shell)
                        add(flutterBin.absolutePath)
                        add("run")
                        if (!deviceId.isNullOrBlank()) {
                            add("-d")
                            add(deviceId)
                        }
                    }
                    processRunner.startInteractiveSession(
                        command = cmd,
                        workingDir = projectDir,
                        onLine = { line -> appendRunLog(line) },
                        onExit = { code ->
                            appendRunLog("Process exited with code $code")
                            _workspace.update { it.copy(isFlutterRunning = false) }
                            activeRunSession = null
                            IdeExecutionService.stop(getApplication())
                        }
                    )
                }
            } catch (t: Throwable) {
                appendRunLog("Failed to start flutter run: ${t.message ?: t.javaClass.simpleName}")
                _workspace.update { it.copy(isFlutterRunning = false) }
                activeRunSession = null
                IdeExecutionService.stop(getApplication())
                showToast("flutter run failed: ${t.message ?: t.javaClass.simpleName}")
            }
        }
    }

    fun hotReload() {
        val session = activeRunSession ?: run {
            showToast("Run app first to use Hot Reload")
            return
        }
        viewModelScope.launch {
            try {
                saveAllDirtyTabs()
                appendRunLog(">> Hot Reload (r)")
                if (!session.writeStdin("r\n")) {
                    showToast("Flutter run process is not active")
                }
            } catch (t: Throwable) {
                showToast("Hot Reload failed: ${t.message}")
            }
        }
    }

    fun hotRestart() {
        val session = activeRunSession ?: run {
            showToast("Run app first to use Hot Restart")
            return
        }
        viewModelScope.launch {
            try {
                saveAllDirtyTabs()
                appendRunLog(">> Hot Restart (R)")
                if (!session.writeStdin("R\n")) {
                    showToast("Flutter run process is not active")
                }
            } catch (t: Throwable) {
                showToast("Hot Restart failed: ${t.message}")
            }
        }
    }

    fun stopFlutterRun() {
        val session = activeRunSession ?: return
        viewModelScope.launch {
            try {
                appendRunLog(">> Stopping flutter run (q)")
                session.writeStdin("q\n")
                delay(2500L)
                if (session.isRunning.value) {
                    session.destroyForcefully()
                    _workspace.update { it.copy(isFlutterRunning = false) }
                    activeRunSession = null
                    IdeExecutionService.stop(getApplication())
                }
            } catch (_: Throwable) {
                session.destroyForcefully()
                _workspace.update { it.copy(isFlutterRunning = false) }
                activeRunSession = null
                IdeExecutionService.stop(getApplication())
            }
        }
    }

    fun buildDebugApk() {
        val projectDir = _workspace.value.projectDir ?: return
        if (_workspace.value.isBuildingApk) return
        viewModelScope.launch {
            saveAllDirtyTabs()
            _workspace.update {
                it.copy(
                    isBuildingApk = true,
                    builtApkFile = null,
                    bottomPanelTab = BottomPanelTab.RUN_OUTPUT,
                    isBottomPanelExpanded = true
                )
            }
            val result = projectRepository.buildDebugApk(projectDir) {}
            _workspace.update {
                it.copy(
                    isBuildingApk = false,
                    builtApkFile = result.outputApk
                )
            }
            showToast(result.message)
            refreshFileTree()
        }
    }

    fun installBuiltApk() {
        val apk = _workspace.value.builtApkFile ?: return
        if (!apk.exists()) {
            showToast("APK file no longer exists")
            return
        }
        if (!projectRepository.launchApkInstaller(apk)) {
            showToast("Could not open Android package installer")
        }
    }

    fun clearBuiltApkBanner() {
        _workspace.update { it.copy(builtApkFile = null) }
    }

    fun jumpToDiagnostic(diag: LspDiagnostic) {
        openFile(File(diag.filePath), diag.startLine, diag.startColumn)
    }

    // Wireless ADB actions
    fun openAdbManager() {
        viewModelScope.launch {
            adbRepository.refreshDevices()
            adbRepository.startMdnsDiscovery()
        }
    }

    fun closeAdbManager() {
        adbRepository.stopMdnsDiscovery()
    }

    fun pairAdbDevice(ipPort: String, code: String) {
        viewModelScope.launch {
            adbRepository.pairDevice(ipPort, code)
        }
    }

    fun connectAdbDevice(ipPort: String) {
        viewModelScope.launch {
            adbRepository.connectDevice(ipPort)
        }
    }

    fun disconnectAdbDevice(serial: String) {
        viewModelScope.launch {
            adbRepository.disconnectDevice(serial)
        }
    }

    fun selectAdbDevice(serial: String) {
        adbRepository.selectDevice(serial)
    }

    fun refreshAdbDevices() {
        viewModelScope.launch {
            adbRepository.refreshDevices()
        }
    }

    fun resolveFolderFromTreeUri(uri: Uri): File? {
        return try {
            val docId = DocumentsContract.getTreeDocumentId(uri)
            val split = docId.split(":")
            val type = split.getOrNull(0) ?: return null
            val relPath = split.getOrNull(1).orEmpty()
            if (type.equals("primary", ignoreCase = true)) {
                val base = Environment.getExternalStorageDirectory()
                if (relPath.isEmpty()) base else File(base, relPath)
            } else {
                File("/storage/$type/$relPath")
            }
        } catch (_: Exception) {
            null
        }
    }

    fun hasAllFilesAccess(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Environment.isExternalStorageManager()
        } else {
            true
        }
    }

    fun showToast(message: String) {
        _workspace.update { it.copy(toastMessage = message) }
    }

    fun clearToast() {
        _workspace.update { it.copy(toastMessage = null) }
    }

    private suspend fun saveAllDirtyTabs() = withContext(Dispatchers.IO) {
        val currentTabs = _workspace.value.openTabs
        currentTabs.filter { it.isDirty }.forEach { tab ->
            projectRepository.writeFileContent(File(tab.filePath), tab.content)
        }
        _workspace.update { current ->
            current.copy(openTabs = current.openTabs.map { it.copy(isDirty = false) })
        }
    }

    private fun appendRunLog(line: String) {
        terminalSessionManager.appendLine(line)
    }

    override fun onCleared() {
        super.onCleared()
        activeRunSession?.destroyForcefully()
        adbRepository.stopMdnsDiscovery()
        lspClient.stop()
        terminalManager.dispose()
    }
}
