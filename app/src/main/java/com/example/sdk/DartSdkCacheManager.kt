package com.example.sdk

import android.system.Os
import android.util.Log
import com.example.core.EnvironmentConfig
import com.example.core.ProcessRunner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.apache.commons.compress.archivers.zip.ZipFile
import java.io.File

class DartSdkCacheManager(
    private val envConfig: EnvironmentConfig,
    private val processRunner: ProcessRunner,
    private val downloader: SdkDownloader = SdkDownloader()
) {
    private val aptInstaller = TermuxAptInstaller(envConfig, downloader)

    suspend fun ensureValidDartCache(
        forceRepair: Boolean = false,
        onLog: (String) -> Unit = {}
    ): Boolean = withContext(Dispatchers.IO) {
        val flutterRoot = envConfig.resolveFlutterRoot()
        if (!flutterRoot.exists() || !File(flutterRoot, "bin/flutter").exists()) {
            return@withContext false
        }

        val isUbuntuContainer = envConfig.isProotEnvironmentReady() &&
            flutterRoot.absolutePath == envConfig.ubuntuFlutterHostDir.absolutePath

        val cacheDir = File(flutterRoot, "bin/cache")
        if (!cacheDir.exists()) cacheDir.mkdirs()

        val dartBin = envConfig.resolveDartBinary()
        val missingOrEmptyDart = dartBin == null || !dartBin.exists() || dartBin.length() == 0L

        if (forceRepair || missingOrEmptyDart) {
            onLog("[Dart Cache] Preparing clean ARM64 Dart SDK in ${cacheDir.absolutePath}...")
            try {
                if (cacheDir.exists()) {
                    cacheDir.deleteRecursively()
                }
                cacheDir.mkdirs()
                envConfig.tmpDir.mkdirs()
            } catch (t: Throwable) {
                Log.w(TAG, "Failed clearing bin/cache", t)
            }

            val downloadedAndExtracted = downloadAndExtractValidDartSdk(flutterRoot, cacheDir, onLog)
            if (!downloadedAndExtracted) {
                return@withContext false
            }
        } else {
            cleanStrayCacheArchives(cacheDir, onLog)
        }

        ensureDartSdkBinariesExecutable(flutterRoot)
        writeDartCacheStamps(flutterRoot, cacheDir, onLog)

        if (isUbuntuContainer) {
            val probe = processRunner.runProotCommand(
                guestCommand = listOf(
                    "${EnvironmentConfig.CONTAINER_FLUTTER_ROOT}/bin/cache/dart-sdk/bin/dart",
                    "--version"
                ),
                workingDir = flutterRoot
            )
            if (probe.exitCode == 0) {
                onLog("[Dart] Ubuntu ARM64 dart verified: ${probe.output.trim()}")
                bypassUpdateDartSdkScriptIfReady(flutterRoot, onLog)
                true
            } else {
                onLog("[Dart] Ubuntu dart probe exited ${probe.exitCode}: ${probe.output.trim()}")
                false
            }
        } else {
            ensureDartBinaryExecutableOnAndroid(flutterRoot, onLog)
            bypassUpdateDartSdkScriptIfReady(flutterRoot, onLog)
            true
        }
    }

    private fun bypassUpdateDartSdkScriptIfReady(flutterRoot: File, onLog: (String) -> Unit) {
        try {
            val dartBin = File(flutterRoot, "bin/cache/dart-sdk/bin/dart")
            if (!dartBin.exists() || dartBin.length() == 0L) return

            val updateScript = File(flutterRoot, "bin/internal/update_dart_sdk.sh")
            if (!updateScript.exists() || !updateScript.isFile) return

            val original = updateScript.readText()
            val marker = "# FLUTTER_STUDIO_DART_SDK_READY_GUARD"
            if (original.contains(marker)) return

            val guardBlock = """
                $marker
                _FS_ROOT="${'$'}{FLUTTER_ROOT:-${'$'}(cd "${'$'}(dirname "${'$'}0")/../.." && pwd)}"
                if [ -x "${'$'}_FS_ROOT/bin/cache/dart-sdk/bin/dart" ]; then
                  exit 0
                fi
            """.trimIndent() + "\n"

            val lines = original.lines()
            val updated = if (lines.firstOrNull()?.startsWith("#!") == true) {
                lines.first() + "\n" + guardBlock + lines.drop(1).joinToString("\n")
            } else {
                guardBlock + original
            }
            updateScript.writeText(updated)
            makeExecutable(updateScript)
            onLog("[Dart Cache] Enabled local Dart SDK bypass in bin/internal/update_dart_sdk.sh")
        } catch (t: Throwable) {
            Log.w(TAG, "Unable to add update_dart_sdk.sh guard", t)
        }
    }

    fun isCorruptZipErrorOutput(output: String): Boolean {
        val lower = output.lowercase()
        return lower.contains("cannot find zipfile directory") ||
            lower.contains("downloaded file is corrupt") ||
            lower.contains("dart-sdk-linux-arm64.zip") && (lower.contains("unzip") || lower.contains("corrupt") || lower.contains("error"))
    }

    private fun cleanStrayCacheArchives(cacheDir: File, onLog: (String) -> Unit) {
        try {
            cacheDir.listFiles()?.forEach { file ->
                if (file.isFile && (file.name.endsWith(".zip", ignoreCase = true) || file.name.endsWith(".part", ignoreCase = true))) {
                    onLog("[Dart Cache] Removing stray archive ${file.name}")
                    file.delete()
                }
            }
        } catch (t: Throwable) {
            Log.w(TAG, "Failed cleaning stray cache archives", t)
        }
    }

    private fun ensureDartSdkBinariesExecutable(flutterRoot: File) {
        val binDirs = listOf(
            File(flutterRoot, "bin/cache/dart-sdk/bin"),
            File(flutterRoot, "bin/cache/dart-sdk/bin/utils")
        )
        binDirs.forEach { dir ->
            if (dir.exists() && dir.isDirectory) {
                dir.listFiles()?.forEach { f ->
                    if (f.isFile) makeExecutable(f)
                }
            }
        }
    }

    private fun writeDartCacheStamps(flutterRoot: File, cacheDir: File, onLog: (String) -> Unit) {
        try {
            if (!cacheDir.exists()) cacheDir.mkdirs()
            val engineVersionFile = File(flutterRoot, "bin/internal/engine.version")
            val engineVersion = if (engineVersionFile.exists()) {
                engineVersionFile.readText().trim().lineSequence().firstOrNull()?.trim().orEmpty()
            } else {
                ""
            }.ifEmpty { "stable" }

            val stampContent = "$engineVersion\n"
            val stampNames = listOf("engine-dart-sdk.stamp", "engine.stamp", "dart-sdk.stamp")
            stampNames.forEach { name ->
                val stampFile = File(cacheDir, name)
                if (!stampFile.exists() || stampFile.readText().trim() != engineVersion) {
                    stampFile.writeText(stampContent)
                }
            }
            onLog("[Dart Cache] Synced Dart SDK stamps ($engineVersion).")
        } catch (t: Throwable) {
            Log.w(TAG, "Failed writing Dart SDK stamps", t)
        }
    }

    private suspend fun downloadAndExtractValidDartSdk(
        flutterRoot: File,
        cacheDir: File,
        onLog: (String) -> Unit
    ): Boolean {
        val candidateUrls = buildList {
            val engineVersionFile = File(flutterRoot, "bin/internal/engine.version")
            if (engineVersionFile.exists()) {
                val engineRev = engineVersionFile.readText().trim().lineSequence().firstOrNull()?.trim().orEmpty()
                if (engineRev.isNotEmpty()) {
                    add("https://storage.googleapis.com/flutter_infra_release/flutter/$engineRev/dart-sdk-linux-arm64.zip")
                }
            }
            add(SdkDownloader.DART_SDK_ARM64_URL)
        }

        val tempZip = File(envConfig.tmpDir, "dartsdk-linux-arm64-release.zip")
        val targetDartSdkDir = File(cacheDir, "dart-sdk")

        for (url in candidateUrls) {
            try {
                if (tempZip.exists()) tempZip.delete()
                onLog("[Dart Cache] Downloading official ARM64 Dart SDK from $url")
                val dlRes = downloader.downloadFile(url, tempZip) { _, _ -> }
                if (dlRes.isFailure || !tempZip.exists() || tempZip.length() < 1024L * 1024L) {
                    onLog("[Dart Cache] Download failed from $url: ${dlRes.exceptionOrNull()?.message ?: "empty file"}")
                    continue
                }

                val validZip = try {
                    ZipFile.builder().setFile(tempZip).get().use { zf ->
                        zf.getEntry("dart-sdk/bin/dart") != null || zf.entries.toList().isNotEmpty()
                    }
                } catch (t: Throwable) {
                    onLog("[Dart Cache] Downloaded zip failed integrity check: ${t.message}")
                    false
                }
                if (!validZip) {
                    tempZip.delete()
                    continue
                }

                if (targetDartSdkDir.exists()) targetDartSdkDir.deleteRecursively()
                targetDartSdkDir.mkdirs()
                ArchiveExtractor.extractZip(tempZip, targetDartSdkDir, stripTopLevelDir = "dart-sdk") { _, _ -> }
                tempZip.delete()

                val extractedDart = File(targetDartSdkDir, "bin/dart")
                if (!extractedDart.exists() || extractedDart.length() == 0L) {
                    onLog("[Dart Cache] Extracted Dart SDK missing bin/dart; trying next source...")
                    continue
                }
                ensureDartSdkBinariesExecutable(flutterRoot)
                writeDartCacheStamps(flutterRoot, cacheDir, onLog)

                onLog("[Dart Cache] Valid ARM64 Dart SDK extracted into ${targetDartSdkDir.absolutePath}")
                return true
            } catch (t: Throwable) {
                Log.w(TAG, "Dart SDK cache download/extract attempt failed for $url", t)
                onLog("[Dart Cache] Attempt failed: ${t.message}")
                tempZip.delete()
            }
        }
        return false
    }

    suspend fun ensureDartBinaryExecutableOnAndroid(
        flutterRoot: File,
        onLog: (String) -> Unit = {}
    ) {
        if (envConfig.isProotEnvironmentReady() &&
            flutterRoot.absolutePath == envConfig.ubuntuFlutterHostDir.absolutePath
        ) {
            ensureDartSdkBinariesExecutable(flutterRoot)
            return
        }

        val dartBin = envConfig.resolveDartBinary() ?: return
        makeExecutable(dartBin)

        val probeCmd = if (isElfBinary(dartBin)) {
            listOf(dartBin.absolutePath, "--version")
        } else {
            listOf(envConfig.resolveShellBinary(), dartBin.absolutePath, "--version")
        }
        val probe = processRunner.runCommand(probeCmd)
        if (probe.exitCode == 0) {
            onLog("[Dart] Verified runnable dart: ${probe.output.trim()}")
            return
        }

        if (!isElfBinary(dartBin)) return

        onLog("[Dart] Native execution failed (exit ${probe.exitCode}); configuring Termux glibc runtime for Dart SDK...")
        val ldLinux = File(envConfig.prefixDir, "glibc/lib/ld-linux-aarch64.so.1")
        if (!ldLinux.exists()) {
            val glibcRes = aptInstaller.installPackages(
                packageNames = listOf("glibc", "gcc-libs-glibc"),
                useGlibcRepo = true,
                forceReinstallDeps = false,
                onLog = onLog,
                onProgress = { _, _ -> }
            )
            if (glibcRes.isFailure) {
                onLog("[Dart] Warning: glibc install failed (${glibcRes.exceptionOrNull()?.message})")
                return
            }
        }

        if (!ldLinux.exists()) return
        makeExecutable(ldLinux)
        val glibcLibDir = File(envConfig.prefixDir, "glibc/lib").absolutePath
        val shell = envConfig.resolveShellBinary()

        val dartSdkBinDir = File(flutterRoot, "bin/cache/dart-sdk/bin")
        val targets = listOf(
            File(dartSdkBinDir, "dart"),
            File(dartSdkBinDir, "dartaotruntime"),
            File(dartSdkBinDir, "utils/gen_snapshot")
        )
        withContext(Dispatchers.IO) {
            targets.forEach { bin ->
                if (bin.exists() && isElfBinary(bin)) {
                    val raw = File(bin.parentFile, "${bin.name}.glibc")
                    if (!raw.exists()) {
                        bin.renameTo(raw)
                    }
                    makeExecutable(raw)
                    val wrapper = """
                        #!$shell
                        exec "${ldLinux.absolutePath}" --library-path "$glibcLibDir" "${raw.absolutePath}" "$@"
                    """.trimIndent() + "\n"
                    bin.writeText(wrapper)
                    makeExecutable(bin)
                }
            }
        }

        val postProbe = processRunner.runCommand(listOf(shell, dartBin.absolutePath, "--version"))
        onLog("[Dart] Glibc-bridged dart --version exit=${postProbe.exitCode}: ${postProbe.output.trim()}")
    }

    private fun isElfBinary(file: File): Boolean {
        if (!file.exists() || !file.isFile || file.length() < 4L) return false
        return try {
            val head = ByteArray(4)
            file.inputStream().use { it.read(head) }
            head[0] == 0x7f.toByte() &&
                head[1] == 'E'.code.toByte() &&
                head[2] == 'L'.code.toByte() &&
                head[3] == 'F'.code.toByte()
        } catch (_: Throwable) {
            false
        }
    }

    private fun makeExecutable(file: File) {
        try {
            Os.chmod(file.absolutePath, 0b111_101_101)
        } catch (_: Throwable) {
            file.setExecutable(true, false)
        }
    }

    companion object {
        private const val TAG = "DartSdkCacheManager"
    }
}
