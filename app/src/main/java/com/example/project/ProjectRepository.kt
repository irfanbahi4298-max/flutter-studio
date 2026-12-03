package com.example.project

import android.content.Context
import android.content.Intent
import android.system.Os
import android.util.Log
import androidx.core.content.FileProvider
import com.example.core.CommandResult
import com.example.core.EnvironmentConfig
import com.example.core.IdeExecutionService
import com.example.core.ProcessRunner
import com.example.sdk.DartSdkCacheManager
import com.example.terminal.TerminalSessionManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

class ProjectRepository(
    private val context: Context,
    private val envConfig: EnvironmentConfig,
    private val processRunner: ProcessRunner,
    private val dartCacheManager: DartSdkCacheManager = DartSdkCacheManager(envConfig, processRunner),
    private val terminalSessionManager: TerminalSessionManager? = null
) {
    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()

    fun isValidProjectName(name: String): Boolean {
        if (!PROJECT_NAME_REGEX.matches(name)) return false
        return name !in DART_RESERVED_WORDS
    }

    fun isValidOrganization(org: String): Boolean = ORG_REGEX.matches(org)

    suspend fun createFlutterProject(
        name: String,
        org: String,
        template: FlutterTemplate,
        parentDir: File,
        onLog: (String) -> Unit
    ): Result<File> = withContext(Dispatchers.IO) {
        try {
            if (!isValidProjectName(name)) {
                return@withContext Result.failure(IllegalArgumentException("Invalid snake_case project name: '$name'"))
            }
            if (!isValidOrganization(org)) {
                return@withContext Result.failure(IllegalArgumentException("Invalid organization identifier: '$org'"))
            }
            val flutterBin = envConfig.resolveFlutterBinary()
                ?: return@withContext Result.failure(
                    IllegalStateException("Flutter SDK is not installed yet. Open SDK Manager to install it.")
                )
            ensureExecutable(flutterBin)
            envConfig.resolveDartBinary()?.let { ensureExecutable(it) }
            envConfig.writeShellProfile()

            val targetParent = resolveWritableProjectsParent(parentDir)
                ?: return@withContext Result.failure(
                    IllegalStateException("Cannot access or create writable projects folder at ${parentDir.absolutePath}")
                )

            val targetProjectDir = File(targetParent, name)
            if (targetProjectDir.exists()) {
                return@withContext Result.failure(
                    IllegalStateException("Folder '${targetProjectDir.name}' already exists in ${targetParent.absolutePath}")
                )
            }

            IdeExecutionService.startOrUpdate(context, "Creating Flutter project $name...")
            try {
                terminalSessionManager?.clearOutput()
                if (envConfig.resolveDartBinary() != null) {
                    dartCacheManager.ensureValidDartCache(forceRepair = false) { line ->
                        terminalSessionManager?.appendLine(line)
                        onLog(line)
                    }
                }
                processRunner.ensureFlutterGitRepository { line ->
                    terminalSessionManager?.appendLine(line)
                    onLog(line)
                }

                val flutterArgs = listOf(
                    "create",
                    "--org", org,
                    "--template", template.cliValue,
                    name
                )
                val displayCmd = "flutter create --org $org --template ${template.cliValue} $name"
                var result = runFlutterCommand(
                    displayCommand = displayCmd,
                    flutterArgs = flutterArgs,
                    workingDir = targetParent,
                    onLog = onLog
                )
                if (result.exitCode != 0 && dartCacheManager.isCorruptZipErrorOutput(result.output)) {
                    val repairMsg = "[Dart Cache] Corrupted dart-sdk zip detected; cleaning bin/cache and re-downloading..."
                    terminalSessionManager?.appendLine(repairMsg)
                    onLog(repairMsg)
                    dartCacheManager.ensureValidDartCache(forceRepair = true) { line ->
                        terminalSessionManager?.appendLine(line)
                        onLog(line)
                    }
                    if (targetProjectDir.exists()) targetProjectDir.deleteRecursively()
                    result = runFlutterCommand(
                        displayCommand = displayCmd,
                        flutterArgs = flutterArgs,
                        workingDir = targetParent,
                        onLog = onLog
                    )
                }
                if (result.exitCode == 0 && targetProjectDir.exists()) {
                    val pkgConfig = File(targetProjectDir, ".dart_tool/package_config.json")
                    if (!pkgConfig.exists()) {
                        runPubGet(targetProjectDir, onLog)
                    }
                    Result.success(targetProjectDir)
                } else {
                    val tail = result.output.lineSequence()
                        .map { it.trim() }
                        .filter { it.isNotEmpty() }
                        .toList()
                        .takeLast(6)
                        .joinToString("\n")
                    val detail = if (tail.isNotBlank()) "\n\n$tail" else ""
                    Result.failure(
                        IllegalStateException("flutter create failed (exit ${result.exitCode}).$detail")
                    )
                }
            } finally {
                IdeExecutionService.stop(context)
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            Log.e(TAG, "createFlutterProject failed\n${t.stackTraceToString()}", t)
            val errLine = "[ERROR] ${t.message ?: t.javaClass.simpleName}"
            terminalSessionManager?.appendLine(errLine)
            onLog(errLine)
            Result.failure(
                IllegalStateException("Project creation error: ${t.message ?: t.javaClass.simpleName}", t)
            )
        }
    }

    suspend fun runPubGet(
        projectDir: File,
        onLog: (String) -> Unit = {}
    ): CommandResult = withContext(Dispatchers.IO) {
        try {
            val flutterBin = envConfig.resolveFlutterBinary()
                ?: return@withContext CommandResult(-1, "Flutter SDK not installed")
            ensureExecutable(flutterBin)
            if (envConfig.resolveDartBinary() != null) {
                dartCacheManager.ensureValidDartCache(forceRepair = false) { line ->
                    terminalSessionManager?.appendLine(line)
                    onLog(line)
                }
            }
            processRunner.ensureFlutterGitRepository { line ->
                terminalSessionManager?.appendLine(line)
                onLog(line)
            }
            runFlutterCommand(
                displayCommand = "flutter pub get",
                flutterArgs = listOf("pub", "get"),
                workingDir = projectDir,
                onLog = onLog
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            Log.e(TAG, "runPubGet failed", t)
            val msg = "flutter pub get failed: ${t.message ?: t.javaClass.simpleName}"
            terminalSessionManager?.appendLine(msg)
            onLog(msg)
            CommandResult(-1, msg)
        }
    }

    private suspend fun runFlutterCommand(
        displayCommand: String,
        flutterArgs: List<String>,
        workingDir: File,
        onLog: (String) -> Unit
    ): CommandResult {
        if (envConfig.isProotEnvironmentReady()) {
            val asRoot = !envConfig.isDeveloperUserReady()
            val guestCmd = listOf("${EnvironmentConfig.CONTAINER_FLUTTER_ROOT}/bin/flutter") + flutterArgs
            return terminalSessionManager?.executeProotCommand(
                displayCommand = displayCommand,
                guestCommand = guestCmd,
                workingDir = workingDir,
                asRoot = asRoot,
                onLine = onLog
            ) ?: run {
                onLog("$ $displayCommand")
                processRunner.runProotCommand(
                    guestCommand = guestCmd,
                    workingDir = workingDir,
                    asRoot = asRoot,
                    onLine = onLog
                )
            }
        }

        val flutterBin = envConfig.resolveFlutterBinary()
            ?: return CommandResult(-1, "Flutter SDK not installed")
        val shell = envConfig.resolveShellBinary()
        val hostCmd = listOf(shell, flutterBin.absolutePath) + flutterArgs
        return terminalSessionManager?.executeCommand(
            displayCommand = displayCommand,
            command = hostCmd,
            workingDir = workingDir,
            onLine = onLog
        ) ?: run {
            onLog("$ $displayCommand")
            processRunner.runCommand(
                command = hostCmd,
                workingDir = workingDir,
                onLine = onLog
            )
        }
    }

    private fun resolveWritableProjectsParent(requestedDir: File): File? {
        val candidates = listOf(
            requestedDir,
            envConfig.defaultProjectsDir,
            envConfig.ubuntuProjectsHostDir,
            envConfig.internalProjectsDir
        )
        for (dir in candidates) {
            try {
                if (!dir.exists()) dir.mkdirs()
                if (dir.exists() && dir.isDirectory && dir.canWrite()) {
                    val probe = File(dir, ".write_probe_${System.nanoTime()}")
                    if (probe.createNewFile()) {
                        probe.delete()
                        return dir
                    }
                }
            } catch (t: Throwable) {
                Log.w(TAG, "Directory not writable: ${dir.absolutePath}", t)
            }
        }
        return null
    }

    private fun ensureExecutable(file: File) {
        try {
            Os.chmod(file.absolutePath, 0b111_101_101)
        } catch (_: Throwable) {
            file.setExecutable(true, false)
        }
    }

    suspend fun buildFileTree(
        rootDir: File,
        expandedPaths: Set<String>
    ): List<FileNode> = withContext(Dispatchers.IO) {
        if (!rootDir.exists() || !rootDir.isDirectory) return@withContext emptyList()
        val result = mutableListOf<FileNode>()
        fun traverse(dir: File, depth: Int) {
            val children = dir.listFiles()
                ?.filter { !IGNORED_TREE_DIRS.contains(it.name) }
                ?.sortedWith(compareBy<File> { !it.isDirectory }.thenBy { it.name.lowercase() })
                ?: return
            for (child in children) {
                val expanded = child.isDirectory && expandedPaths.contains(child.absolutePath)
                result += FileNode(
                    name = child.name,
                    absolutePath = child.absolutePath,
                    isDirectory = child.isDirectory,
                    depth = depth,
                    isExpanded = expanded
                )
                if (expanded) {
                    traverse(child, depth + 1)
                }
            }
        }
        traverse(rootDir, 0)
        result
    }

    suspend fun readFileContent(file: File): String = withContext(Dispatchers.IO) {
        if (!file.exists() || !file.isFile) "" else file.readText()
    }

    suspend fun writeFileContent(file: File, content: String): Boolean = withContext(Dispatchers.IO) {
        try {
            file.parentFile?.mkdirs()
            file.writeText(content)
            true
        } catch (_: Exception) {
            false
        }
    }

    suspend fun createFile(parentDir: File, name: String): Result<File> = withContext(Dispatchers.IO) {
        val target = File(parentDir, name.trim())
        if (target.exists()) return@withContext Result.failure(IllegalStateException("Already exists"))
        try {
            target.parentFile?.mkdirs()
            target.createNewFile()
            Result.success(target)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun createFolder(parentDir: File, name: String): Result<File> = withContext(Dispatchers.IO) {
        val target = File(parentDir, name.trim())
        if (target.exists()) return@withContext Result.failure(IllegalStateException("Already exists"))
        if (target.mkdirs()) Result.success(target)
        else Result.failure(IllegalStateException("Failed to create folder"))
    }

    suspend fun renameEntry(target: File, newName: String): Result<File> = withContext(Dispatchers.IO) {
        val dest = File(target.parentFile, newName.trim())
        if (dest.exists()) return@withContext Result.failure(IllegalStateException("Target name already exists"))
        if (target.renameTo(dest)) Result.success(dest)
        else Result.failure(IllegalStateException("Rename failed"))
    }

    suspend fun deleteEntry(target: File): Boolean = withContext(Dispatchers.IO) {
        target.deleteRecursively()
    }

    suspend fun searchPubPackages(query: String): Result<List<PubPackage>> = withContext(Dispatchers.IO) {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return@withContext Result.success(emptyList())
        try {
            val encoded = URLEncoder.encode(trimmed, "UTF-8")
            val req = Request.Builder()
                .url("https://pub.dev/api/search?q=$encoded")
                .header("Accept", "application/json")
                .build()
            val body = httpClient.newCall(req).execute().use { res ->
                if (!res.isSuccessful) throw IllegalStateException("pub.dev HTTP ${res.code}")
                res.body?.string() ?: "{}"
            }
            val json = JSONObject(body)
            val packagesArr = json.optJSONArray("packages") ?: return@withContext Result.success(emptyList())
            val results = mutableListOf<PubPackage>()
            val limit = minOf(packagesArr.length(), 12)
            for (i in 0 until limit) {
                val pkgName = packagesArr.getJSONObject(i).optString("package")
                if (pkgName.isNotBlank()) {
                    results += fetchPubPackageDetail(pkgName)
                }
            }
            Result.success(results)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun fetchPubPackageDetail(packageName: String): PubPackage {
        return try {
            val req = Request.Builder()
                .url("https://pub.dev/api/packages/$packageName")
                .header("Accept", "application/json")
                .build()
            val body = httpClient.newCall(req).execute().use { res ->
                if (!res.isSuccessful) return PubPackage(packageName, "latest", "")
                res.body?.string() ?: "{}"
            }
            val root = JSONObject(body)
            val latest = root.optJSONObject("latest")
            val version = latest?.optString("version") ?: "latest"
            val pubspec = latest?.optJSONObject("pubspec")
            val description = pubspec?.optString("description") ?: ""
            PubPackage(
                name = packageName,
                version = version,
                description = description
            )
        } catch (_: Exception) {
            PubPackage(packageName, "latest", "")
        }
    }

    suspend fun addPubPackage(
        projectDir: File,
        packageName: String,
        onLog: (String) -> Unit
    ): CommandResult = withContext(Dispatchers.IO) {
        try {
            val flutterBin = envConfig.resolveFlutterBinary()
                ?: return@withContext CommandResult(-1, "Flutter SDK not installed")
            ensureExecutable(flutterBin)
            if (envConfig.resolveDartBinary() != null) {
                dartCacheManager.ensureValidDartCache(forceRepair = false) { line ->
                    terminalSessionManager?.appendLine(line)
                    onLog(line)
                }
            }
            processRunner.ensureFlutterGitRepository { line ->
                terminalSessionManager?.appendLine(line)
                onLog(line)
            }
            runFlutterCommand(
                displayCommand = "flutter pub add $packageName",
                flutterArgs = listOf("pub", "add", packageName),
                workingDir = projectDir,
                onLog = onLog
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            Log.e(TAG, "addPubPackage failed", t)
            val msg = "flutter pub add failed: ${t.message ?: t.javaClass.simpleName}"
            terminalSessionManager?.appendLine(msg)
            onLog(msg)
            CommandResult(-1, msg)
        }
    }

    suspend fun buildDebugApk(
        projectDir: File,
        onLog: (String) -> Unit
    ): ApkBuildResult = withContext(Dispatchers.IO) {
        try {
            val flutterBin = envConfig.resolveFlutterBinary()
                ?: return@withContext ApkBuildResult(false, null, "Flutter SDK not installed")
            ensureExecutable(flutterBin)

            IdeExecutionService.startOrUpdate(context, "Building Debug APK (${projectDir.name})...")
            try {
                if (envConfig.resolveDartBinary() != null) {
                    dartCacheManager.ensureValidDartCache(forceRepair = false) { line ->
                        terminalSessionManager?.appendLine(line)
                        onLog(line)
                    }
                }
                processRunner.ensureFlutterGitRepository { line ->
                    terminalSessionManager?.appendLine(line)
                    onLog(line)
                }
                val res = runFlutterCommand(
                    displayCommand = "flutter build apk --debug",
                    flutterArgs = listOf("build", "apk", "--debug"),
                    workingDir = projectDir,
                    onLog = onLog
                )
                if (res.exitCode != 0) {
                    ApkBuildResult(false, null, "Build failed with exit code ${res.exitCode}")
                } else {
                    val sourceApk = File(projectDir, "build/app/outputs/flutter-apk/app-debug.apk")
                    if (!sourceApk.exists()) {
                        ApkBuildResult(false, null, "Build completed, but app-debug.apk was not found at expected path.")
                    } else {
                        val outDir = File(projectDir, "build_outputs")
                        if (!outDir.exists()) outDir.mkdirs()
                        val destApk = File(outDir, "app-debug.apk")
                        sourceApk.copyTo(destApk, overwrite = true)
                        ApkBuildResult(true, destApk, "APK copied to build_outputs/app-debug.apk")
                    }
                }
            } finally {
                IdeExecutionService.stop(context)
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            Log.e(TAG, "buildDebugApk failed", t)
            val msg = "APK build error: ${t.message ?: t.javaClass.simpleName}"
            terminalSessionManager?.appendLine(msg)
            onLog(msg)
            ApkBuildResult(false, null, msg)
        }
    }

    fun launchApkInstaller(apkFile: File): Boolean {
        return try {
            val uri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                apkFile
            )
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(intent)
            true
        } catch (_: Exception) {
            false
        }
    }

    fun resolveProjectDefaultEntryFile(projectDir: File): File? {
        val candidates = listOf(
            File(projectDir, "lib/main.dart"),
            File(projectDir, "lib/${projectDir.name}.dart"),
            File(projectDir, "pubspec.yaml")
        )
        return candidates.firstOrNull { it.exists() && it.isFile }
    }

    companion object {
        private const val TAG = "ProjectRepository"
        private val PROJECT_NAME_REGEX = Regex("^[a-z][a-z0-9_]*$")
        private val ORG_REGEX = Regex("^[a-z][a-z0-9_]*(\\.[a-z][a-z0-9_]*)+$")
        private val IGNORED_TREE_DIRS = setOf(".git", ".dart_tool", ".idea", ".gradle")
        private val DART_RESERVED_WORDS = setOf(
            "abstract", "as", "assert", "async", "await", "break", "case", "catch",
            "class", "const", "continue", "covariant", "default", "deferred", "do",
            "dynamic", "else", "enum", "export", "extends", "extension", "external",
            "factory", "false", "final", "finally", "for", "function", "get", "hide",
            "if", "implements", "import", "in", "interface", "is", "late", "library",
            "mixin", "new", "null", "on", "operator", "part", "required", "rethrow",
            "return", "set", "show", "static", "super", "switch", "sync", "this",
            "throw", "true", "try", "typedef", "var", "void", "while", "with", "yield"
        )
    }
}
