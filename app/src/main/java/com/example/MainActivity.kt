package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.example.ui.HomeScreen
import com.example.ui.IdeViewModel
import com.example.ui.SetupWizardScreen
import com.example.ui.WirelessAdbSheet
import com.example.ui.WorkspaceScreen
import com.example.ui.theme.FlutterStudioTheme

object IdeRoutes {
    const val ROUTE_SETUP = "setup"
    const val ROUTE_SETTINGS = "settings"
    const val ROUTE_HOME = "home"
    const val ROUTE_WORKSPACE = "workspace"
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            FlutterStudioTheme {
                FlutterStudioApp()
            }
        }
    }
}

@Composable
fun FlutterStudioApp(ideViewModel: IdeViewModel = viewModel()) {
    val initialSetupRequired by ideViewModel.initialSetupRequired.collectAsStateWithLifecycle()
    val sdkState by ideViewModel.sdkState.collectAsStateWithLifecycle()
    val adbState by ideViewModel.adbState.collectAsStateWithLifecycle()
    val workspace by ideViewModel.workspace.collectAsStateWithLifecycle()
    val recentProjects by ideViewModel.recentProjects.collectAsStateWithLifecycle()
    val diagnosticsByFile by ideViewModel.diagnosticsByFile.collectAsStateWithLifecycle()
    val allDiagnostics by ideViewModel.allDiagnostics.collectAsStateWithLifecycle()
    val isLspConnected by ideViewModel.isLspConnected.collectAsStateWithLifecycle()
    val terminalOutputLines by ideViewModel.terminalOutputLines.collectAsStateWithLifecycle()
    val activeTerminalCommand by ideViewModel.activeTerminalCommand.collectAsStateWithLifecycle()
    val editorTheme by ideViewModel.editorTheme.collectAsStateWithLifecycle()
    val editorFontSize by ideViewModel.editorFontSize.collectAsStateWithLifecycle()

    var showWirelessAdbSheet by remember { mutableStateOf(false) }

    val setupRequired = initialSetupRequired
    if (setupRequired == null) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator()
        }
        return
    }

    val navController = rememberNavController()
    val startDestination = if (setupRequired) IdeRoutes.ROUTE_SETUP else IdeRoutes.ROUTE_HOME

    NavHost(
        navController = navController,
        startDestination = startDestination
    ) {
        composable(IdeRoutes.ROUTE_SETUP) {
            SetupWizardScreen(
                sdkState = sdkState,
                isSettingsMode = false,
                hasAllFilesAccess = ideViewModel.hasAllFilesAccess(),
                editorTheme = editorTheme,
                editorFontSize = editorFontSize,
                onInstallAll = { ideViewModel.installAllToolchains() },
                onInstallSingle = { ideViewModel.installSingleComponent(it) },
                onVerifyDoctor = { ideViewModel.verifyFlutterDoctor() },
                onSkipOrContinue = {
                    ideViewModel.skipSetupForNow()
                    navController.navigate(IdeRoutes.ROUTE_HOME) {
                        popUpTo(IdeRoutes.ROUTE_SETUP) { inclusive = true }
                    }
                },
                onSelectTheme = { ideViewModel.setEditorTheme(it) },
                onChangeFontSize = { ideViewModel.setEditorFontSize(it) },
                onDismissError = { ideViewModel.clearSdkError() }
            )
        }

        composable(IdeRoutes.ROUTE_SETTINGS) {
            SetupWizardScreen(
                sdkState = sdkState,
                isSettingsMode = true,
                hasAllFilesAccess = ideViewModel.hasAllFilesAccess(),
                editorTheme = editorTheme,
                editorFontSize = editorFontSize,
                onInstallAll = { ideViewModel.installAllToolchains() },
                onInstallSingle = { ideViewModel.installSingleComponent(it) },
                onVerifyDoctor = { ideViewModel.verifyFlutterDoctor() },
                onSkipOrContinue = { navController.popBackStack() },
                onSelectTheme = { ideViewModel.setEditorTheme(it) },
                onChangeFontSize = { ideViewModel.setEditorFontSize(it) },
                onBack = { navController.popBackStack() },
                onDismissError = { ideViewModel.clearSdkError() }
            )
        }

        composable(IdeRoutes.ROUTE_HOME) {
            HomeScreen(
                sdkState = sdkState,
                recentProjects = recentProjects,
                defaultProjectsDir = ideViewModel.envConfig.defaultProjectsDir,
                isCreatingProject = workspace.isCreatingProject,
                creatingProjectName = workspace.creatingProjectName,
                activeCreationCommand = activeTerminalCommand,
                creationLogs = terminalOutputLines,
                createProjectError = workspace.createProjectError,
                toastMessage = workspace.toastMessage,
                isValidProjectName = { ideViewModel.projectRepository.isValidProjectName(it) },
                isValidOrganization = { ideViewModel.projectRepository.isValidOrganization(it) },
                onCreateProject = { name, org, template, saveDir ->
                    ideViewModel.createNewFlutterProject(name, org, template, saveDir) {
                        navController.navigate(IdeRoutes.ROUTE_WORKSPACE)
                    }
                },
                onCancelCreateProject = { ideViewModel.cancelProjectCreation() },
                onOpenProjectFolder = { dir ->
                    ideViewModel.openProject(dir)
                    navController.navigate(IdeRoutes.ROUTE_WORKSPACE)
                },
                onRemoveRecent = { ideViewModel.removeRecentProject(it) },
                onOpenSdkManager = { navController.navigate(IdeRoutes.ROUTE_SETTINGS) },
                onOpenWirelessAdb = {
                    ideViewModel.openAdbManager()
                    showWirelessAdbSheet = true
                },
                onDismissCreateError = { ideViewModel.clearCreateProjectError() },
                onClearToast = { ideViewModel.clearToast() }
            )
        }

        composable(IdeRoutes.ROUTE_WORKSPACE) {
            WorkspaceScreen(
                workspace = workspace,
                adbState = adbState,
                diagnosticsByFile = diagnosticsByFile,
                allDiagnostics = allDiagnostics,
                isLspConnected = isLspConnected,
                editorTheme = editorTheme,
                editorFontSize = editorFontSize,
                lspClient = ideViewModel.lspClient,
                terminalManager = ideViewModel.terminalManager,
                onSelectDrawerTab = { ideViewModel.setLeftDrawerTab(it) },
                onToggleFolder = { ideViewModel.toggleFolder(it) },
                onOpenFile = { ideViewModel.openFile(it) },
                onRefreshTree = { ideViewModel.refreshFileTree() },
                onCreateFile = { parent, name -> ideViewModel.createNewFile(parent, name) },
                onCreateFolder = { parent, name -> ideViewModel.createNewFolder(parent, name) },
                onRenameEntry = { target, name -> ideViewModel.renameFileOrFolder(target, name) },
                onDeleteEntry = { ideViewModel.deleteFileOrFolder(it) },
                onPubQueryChange = { ideViewModel.onPubQueryChange(it) },
                onPubSearch = { ideViewModel.searchPubDev() },
                onPubAddPackage = { ideViewModel.addPubPackage(it) },
                onSelectTab = { ideViewModel.selectTab(it) },
                onCloseTab = { ideViewModel.closeTab(it) },
                onContentChanged = { path, text -> ideViewModel.onEditorContentChanged(path, text) },
                onSaveActiveFile = { ideViewModel.saveActiveFile() },
                onFormatActiveFile = { ideViewModel.formatActiveFile() },
                onRunFlutter = { ideViewModel.runFlutterApp() },
                onHotReload = { ideViewModel.hotReload() },
                onHotRestart = { ideViewModel.hotRestart() },
                onStopFlutter = { ideViewModel.stopFlutterRun() },
                onBuildDebugApk = { ideViewModel.buildDebugApk() },
                onRunPubGet = { ideViewModel.runPubGet() },
                onInstallBuiltApk = { ideViewModel.installBuiltApk() },
                onDismissApkBanner = { ideViewModel.clearBuiltApkBanner() },
                onSelectBottomTab = { ideViewModel.setBottomPanelTab(it) },
                onToggleBottomPanel = { ideViewModel.toggleBottomPanelExpanded() },
                onJumpToDiagnostic = { ideViewModel.jumpToDiagnostic(it) },
                onOpenWirelessAdb = {
                    ideViewModel.openAdbManager()
                    showWirelessAdbSheet = true
                },
                onOpenSdkSettings = { navController.navigate(IdeRoutes.ROUTE_SETTINGS) },
                onNavigateHome = { navController.popBackStack(IdeRoutes.ROUTE_HOME, inclusive = false) },
                onClearPendingJump = { ideViewModel.clearPendingJump() },
                onClearToast = { ideViewModel.clearToast() }
            )
        }
    }

    if (showWirelessAdbSheet) {
        WirelessAdbSheet(
            adbState = adbState,
            onPair = { ipPort, code -> ideViewModel.pairAdbDevice(ipPort, code) },
            onConnect = { ipPort -> ideViewModel.connectAdbDevice(ipPort) },
            onDisconnect = { serial -> ideViewModel.disconnectAdbDevice(serial) },
            onSelectDevice = { serial -> ideViewModel.selectAdbDevice(serial) },
            onRefresh = { ideViewModel.refreshAdbDevices() },
            onDismiss = {
                ideViewModel.closeAdbManager()
                showWirelessAdbSheet = false
            }
        )
    }
}
