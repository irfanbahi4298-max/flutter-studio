package com.example.terminal

import android.content.Context
import com.example.core.CommandResult
import com.example.core.EnvironmentConfig
import com.example.core.ProcessRunner
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.io.File

class TerminalSessionManager(
    context: Context,
    private val envConfig: EnvironmentConfig,
    private val processRunner: ProcessRunner
) {
    val interactiveTerminal = TerminalManager(context, envConfig)

    private val _outputLines = MutableStateFlow<List<String>>(emptyList())
    val outputLines: StateFlow<List<String>> = _outputLines.asStateFlow()

    private val _activeCommand = MutableStateFlow<String?>(null)
    val activeCommand: StateFlow<String?> = _activeCommand.asStateFlow()

    private val _isRunningCommand = MutableStateFlow(false)
    val isRunningCommand: StateFlow<Boolean> = _isRunningCommand.asStateFlow()

    fun clearOutput() {
        _outputLines.value = emptyList()
    }

    fun appendLine(line: String) {
        _outputLines.update { current -> (current + line).takeLast(MAX_LOG_LINES) }
    }

    fun setSessionBanner(commandHeader: String) {
        _activeCommand.value = commandHeader
        appendLine("$ $commandHeader")
    }

    fun cancelActiveCommand() {
        appendLine("[Cancelled by user]")
        processRunner.cancelAllActive()
        _isRunningCommand.value = false
        _activeCommand.value = null
    }

    suspend fun executeCommand(
        displayCommand: String,
        command: List<String>,
        workingDir: File? = null,
        extraEnv: Map<String, String> = emptyMap(),
        baseEnv: Map<String, String>? = null,
        clearBeforeRun: Boolean = false,
        onLine: ((String) -> Unit)? = null
    ): CommandResult {
        if (clearBeforeRun) {
            clearOutput()
        }
        val cmdLine = "$ $displayCommand"
        _activeCommand.value = displayCommand
        _isRunningCommand.value = true
        appendLine(cmdLine)
        onLine?.invoke(cmdLine)

        return try {
            val result = processRunner.runCommand(
                command = command,
                workingDir = workingDir,
                extraEnv = extraEnv,
                baseEnv = baseEnv
            ) { line ->
                appendLine(line)
                onLine?.invoke(line)
            }
            if (result.exitCode != 0) {
                val exitNote = "[exit code ${result.exitCode}]"
                appendLine(exitNote)
                onLine?.invoke(exitNote)
            }
            result
        } catch (ce: CancellationException) {
            val cancelMsg = "Command cancelled."
            appendLine(cancelMsg)
            onLine?.invoke(cancelMsg)
            throw ce
        } finally {
            _isRunningCommand.value = false
            _activeCommand.value = null
        }
    }

    suspend fun executeProotCommand(
        displayCommand: String,
        guestCommand: List<String>,
        workingDir: File? = null,
        containerWorkingDir: String? = null,
        asRoot: Boolean = false,
        extraGuestEnv: Map<String, String> = emptyMap(),
        clearBeforeRun: Boolean = false,
        onLine: ((String) -> Unit)? = null
    ): CommandResult {
        val prootCmd = envConfig.buildProotCommand(
            guestCommand = guestCommand,
            workingDir = workingDir,
            containerWorkingDir = containerWorkingDir,
            asRoot = asRoot,
            extraGuestEnv = extraGuestEnv
        )
        val hostCwd = workingDir?.takeIf { it.exists() && it.isDirectory } ?: envConfig.homeDir
        return executeCommand(
            displayCommand = displayCommand,
            command = prootCmd,
            workingDir = hostCwd,
            baseEnv = envConfig.buildHostProotEnvironmentMap(),
            clearBeforeRun = clearBeforeRun,
            onLine = onLine
        )
    }

    suspend fun executeProotShell(
        displayCommand: String,
        script: String,
        workingDir: File? = null,
        containerWorkingDir: String? = null,
        asRoot: Boolean = false,
        clearBeforeRun: Boolean = false,
        onLine: ((String) -> Unit)? = null
    ): CommandResult {
        return executeProotCommand(
            displayCommand = displayCommand,
            guestCommand = listOf("/bin/bash", "-lc", script),
            workingDir = workingDir,
            containerWorkingDir = containerWorkingDir,
            asRoot = asRoot,
            clearBeforeRun = clearBeforeRun,
            onLine = onLine
        )
    }

    suspend fun executeShell(
        displayCommand: String,
        script: String,
        workingDir: File? = null,
        clearBeforeRun: Boolean = false,
        onLine: ((String) -> Unit)? = null
    ): CommandResult {
        if (envConfig.isProotEnvironmentReady()) {
            return executeProotShell(
                displayCommand = displayCommand,
                script = script,
                workingDir = workingDir,
                asRoot = !envConfig.isDeveloperUserReady(),
                clearBeforeRun = clearBeforeRun,
                onLine = onLine
            )
        }
        val shell = envConfig.resolveShellBinary()
        return executeCommand(
            displayCommand = displayCommand,
            command = listOf(shell, "-c", script),
            workingDir = workingDir,
            clearBeforeRun = clearBeforeRun,
            onLine = onLine
        )
    }

    companion object {
        private const val MAX_LOG_LINES = 800
    }
}
