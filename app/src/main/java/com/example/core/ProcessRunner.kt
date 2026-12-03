package com.example.core

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.File
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.util.Collections

data class CommandResult(
    val exitCode: Int,
    val output: String
)

class InteractiveProcessSession(
    private val process: Process,
    private val scope: CoroutineScope,
    private val onLine: (String) -> Unit,
    private val onExit: (Int) -> Unit
) {
    private val writer = BufferedWriter(OutputStreamWriter(process.outputStream))
    private val _isRunning = MutableStateFlow(true)
    val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()

    private var readerJob: Job? = null

    init {
        readerJob = scope.launch(Dispatchers.IO) {
            try {
                BufferedReader(InputStreamReader(process.inputStream)).use { reader ->
                    var line: String?
                    while (reader.readLine().also { line = it } != null) {
                        onLine(line ?: "")
                    }
                }
            } catch (_: Exception) {
                // Stream closed on termination
            } finally {
                val code = try {
                    process.waitFor()
                } catch (_: Exception) {
                    -1
                }
                _isRunning.value = false
                onExit(code)
            }
        }
    }

    suspend fun writeStdin(command: String): Boolean = withContext(Dispatchers.IO) {
        try {
            if (!process.isAlive) return@withContext false
            writer.write(command)
            writer.flush()
            true
        } catch (_: Exception) {
            false
        }
    }

    fun destroyForcefully() {
        try {
            process.destroyForcibly()
        } catch (_: Exception) {
        } finally {
            _isRunning.value = false
            readerJob?.cancel()
        }
    }
}

class ProcessRunner(private val envConfig: EnvironmentConfig) {

    private val runnerScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val activeProcesses = Collections.synchronizedSet(mutableSetOf<Process>())

    fun cancelAllActive() {
        val snapshot = synchronized(activeProcesses) { activeProcesses.toList() }
        snapshot.forEach { proc ->
            try {
                proc.destroyForcibly()
            } catch (_: Throwable) {
            }
        }
    }

    suspend fun runCommand(
        command: List<String>,
        workingDir: File? = null,
        extraEnv: Map<String, String> = emptyMap(),
        baseEnv: Map<String, String>? = null,
        onLine: ((String) -> Unit)? = null
    ): CommandResult = withContext(Dispatchers.IO) {
        val pb = ProcessBuilder(command).apply {
            directory(workingDir ?: envConfig.homeDir)
            redirectErrorStream(true)
            val env = environment()
            env.putAll(baseEnv ?: envConfig.buildEnvironmentMap())
            env.putAll(extraEnv)
        }
        val outputBuilder = StringBuilder()
        var process: Process? = null
        val completionHandle = currentCoroutineContext().job.invokeOnCompletion { cause ->
            if (cause != null) {
                try {
                    process?.destroyForcibly()
                } catch (_: Throwable) {
                }
            }
        }
        try {
            process = pb.start()
            activeProcesses.add(process)
            BufferedReader(InputStreamReader(process.inputStream)).use { reader ->
                var line: String?
                while (reader.readLine().also { line = it } != null) {
                    val safeLine = line ?: ""
                    outputBuilder.appendLine(safeLine)
                    onLine?.invoke(safeLine)
                }
            }
            val exitCode = process.waitFor()
            CommandResult(exitCode, outputBuilder.toString())
        } catch (ce: CancellationException) {
            try {
                process?.destroyForcibly()
            } catch (_: Throwable) {
            }
            throw ce
        } catch (e: Exception) {
            val msg = "Process execution failed: ${e.message}"
            onLine?.invoke(msg)
            CommandResult(-1, outputBuilder.appendLine(msg).toString())
        } finally {
            completionHandle.dispose()
            process?.let { activeProcesses.remove(it) }
        }
    }

    suspend fun runShellCommand(
        script: String,
        workingDir: File? = null,
        onLine: ((String) -> Unit)? = null
    ): CommandResult {
        val shell = envConfig.resolveShellBinary()
        return runCommand(
            command = listOf(shell, "-c", script),
            workingDir = workingDir,
            onLine = onLine
        )
    }

    suspend fun runProotCommand(
        guestCommand: List<String>,
        workingDir: File? = null,
        containerWorkingDir: String? = null,
        asRoot: Boolean = false,
        extraGuestEnv: Map<String, String> = emptyMap(),
        useEnvWrapper: Boolean = true,
        onLine: ((String) -> Unit)? = null
    ): CommandResult {
        val prootCmd = envConfig.buildProotCommand(
            guestCommand = guestCommand,
            workingDir = workingDir,
            containerWorkingDir = containerWorkingDir,
            asRoot = asRoot,
            extraGuestEnv = extraGuestEnv,
            useEnvWrapper = useEnvWrapper
        )
        val safeHostCwd = workingDir?.takeIf { it.exists() && it.isDirectory } ?: envConfig.homeDir
        return runCommand(
            command = prootCmd,
            workingDir = safeHostCwd,
            baseEnv = envConfig.buildHostProotEnvironmentMap(),
            onLine = onLine
        )
    }

    suspend fun runProotShell(
        script: String,
        workingDir: File? = null,
        containerWorkingDir: String? = null,
        asRoot: Boolean = false,
        extraGuestEnv: Map<String, String> = emptyMap(),
        useEnvWrapper: Boolean = true,
        shellBin: String = "/usr/bin/dash",
        onLine: ((String) -> Unit)? = null
    ): CommandResult {
        val resolvedShell = if (shellBin == "/bin/sh" || shellBin == "/usr/bin/sh") "/usr/bin/dash" else shellBin
        val shellFlag = if (resolvedShell.endsWith("/bash")) "-lc" else "-c"
        return runProotCommand(
            guestCommand = listOf(resolvedShell, shellFlag, script),
            workingDir = workingDir,
            containerWorkingDir = containerWorkingDir,
            asRoot = asRoot,
            extraGuestEnv = extraGuestEnv,
            useEnvWrapper = useEnvWrapper,
            onLine = onLine
        )
    }

    fun startInteractiveSession(
        command: List<String>,
        workingDir: File,
        baseEnv: Map<String, String>? = null,
        onLine: (String) -> Unit,
        onExit: (Int) -> Unit
    ): InteractiveProcessSession {
        val pb = ProcessBuilder(command).apply {
            directory(workingDir)
            redirectErrorStream(true)
            environment().putAll(baseEnv ?: envConfig.buildEnvironmentMap())
        }
        val process = pb.start()
        return InteractiveProcessSession(
            process = process,
            scope = runnerScope,
            onLine = onLine,
            onExit = onExit
        )
    }

    fun startProotInteractiveSession(
        guestCommand: List<String>,
        workingDir: File,
        asRoot: Boolean = false,
        extraGuestEnv: Map<String, String> = emptyMap(),
        onLine: (String) -> Unit,
        onExit: (Int) -> Unit
    ): InteractiveProcessSession {
        val prootCmd = envConfig.buildProotCommand(
            guestCommand = guestCommand,
            workingDir = workingDir,
            asRoot = asRoot,
            extraGuestEnv = extraGuestEnv
        )
        return startInteractiveSession(
            command = prootCmd,
            workingDir = workingDir,
            baseEnv = envConfig.buildHostProotEnvironmentMap(),
            onLine = onLine,
            onExit = onExit
        )
    }

    suspend fun ensureFlutterGitRepository(onLine: ((String) -> Unit)? = null) {
        val flutterRoot = envConfig.resolveFlutterRoot()
        if (!flutterRoot.exists() || !File(flutterRoot, "bin/flutter").exists()) return

        if (envConfig.isProotEnvironmentReady() && flutterRoot == envConfig.ubuntuFlutterHostDir) {
            val check = runProotCommand(
                guestCommand = listOf("git", "-C", EnvironmentConfig.CONTAINER_FLUTTER_ROOT, "rev-parse", "--verify", "HEAD"),
                workingDir = flutterRoot
            )
            if (check.exitCode == 0) return

            val versionFile = File(flutterRoot, "version")
            val rawVersion = try {
                if (versionFile.exists()) versionFile.readText().trim().lineSequence().firstOrNull()?.trim().orEmpty() else ""
            } catch (_: Throwable) {
                ""
            }
            val safeTag = if (Regex("""^\d+\.\d+\.\d+([.\-+_a-zA-Z0-9]*)$""").matches(rawVersion)) {
                rawVersion
            } else {
                "3.27.4"
            }
            onLine?.invoke("[Flutter SDK] Initializing git metadata inside ${EnvironmentConfig.CONTAINER_FLUTTER_ROOT}...")
            val script = """
                git config --global --add safe.directory "${EnvironmentConfig.CONTAINER_FLUTTER_ROOT}" || true
                cd "${EnvironmentConfig.CONTAINER_FLUTTER_ROOT}"
                git init
                git config user.email "builder@flutterstudio.local"
                git config user.name "Flutter Studio"
                git checkout -B stable
                git remote add origin https://github.com/flutter/flutter.git 2>/dev/null || true
                git add -A || true
                git commit -m "Initialize Flutter SDK" --allow-empty
                git tag -f "$safeTag"
            """.trimIndent()
            runProotShell(script = script, workingDir = flutterRoot, onLine = onLine)
            return
        }

        val gitBin = envConfig.resolveGitBinary() ?: return
        val gitDir = File(flutterRoot, ".git")
        val checkValid = if (gitDir.exists()) {
            runCommand(
                command = listOf(gitBin.absolutePath, "-C", flutterRoot.absolutePath, "rev-parse", "--verify", "HEAD"),
                workingDir = flutterRoot
            )
        } else {
            null
        }
        if (checkValid != null && checkValid.exitCode == 0) {
            return
        }

        val versionFile = File(flutterRoot, "version")
        val rawVersion = try {
            if (versionFile.exists()) versionFile.readText().trim().lineSequence().firstOrNull()?.trim().orEmpty() else ""
        } catch (_: Throwable) {
            ""
        }
        val safeTag = if (Regex("""^\d+\.\d+\.\d+([.\-+_a-zA-Z0-9]*)$""").matches(rawVersion)) {
            rawVersion
        } else {
            "3.27.4"
        }

        onLine?.invoke("[Flutter SDK] Initializing local Git repository inside ${flutterRoot.absolutePath} (tag $safeTag)...")
        val rootPath = flutterRoot.absolutePath
        val gitPath = gitBin.absolutePath
        val initScript = buildString {
            append("\"$gitPath\" config --global --add safe.directory \"$rootPath\" 2>/dev/null || true; ")
            append("cd \"$rootPath\" && ")
            append("\"$gitPath\" init && ")
            append("\"$gitPath\" config user.email \"builder@flutterstudio.local\" && ")
            append("\"$gitPath\" config user.name \"Flutter Studio\" && ")
            append("\"$gitPath\" checkout -B stable && ")
            append("\"$gitPath\" remote add origin https://github.com/flutter/flutter.git 2>/dev/null || true; ")
            append("(\"$gitPath\" add -A || true) && ")
            append("\"$gitPath\" commit -m \"Initialize Flutter SDK\" --allow-empty && ")
            append("\"$gitPath\" tag -f \"$safeTag\"")
        }
        runShellCommand(
            script = initScript,
            workingDir = flutterRoot,
            onLine = onLine
        )
    }
}
