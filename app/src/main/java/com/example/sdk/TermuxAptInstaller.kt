package com.example.sdk

import android.util.Log
import com.example.core.EnvironmentConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.File
import java.io.FileInputStream
import java.io.InputStreamReader
import java.util.zip.GZIPInputStream

data class TermuxDebPackage(
    val name: String,
    val filename: String,
    val depends: List<String>,
    val provides: List<String>
)

data class TermuxRepoIndex(
    val packages: Map<String, TermuxDebPackage>,
    val providesMap: Map<String, String>
)

class TermuxAptInstaller(
    private val envConfig: EnvironmentConfig,
    private val downloader: SdkDownloader
) {
    private var mainIndexCache: TermuxRepoIndex? = null
    private var glibcIndexCache: TermuxRepoIndex? = null

    suspend fun installPackages(
        packageNames: List<String>,
        useGlibcRepo: Boolean = false,
        forceReinstallDeps: Boolean = false,
        onLog: (String) -> Unit,
        onProgress: (Float, String) -> Unit
    ): Result<List<String>> = withContext(Dispatchers.IO) {
        try {
            val baseUrls = if (useGlibcRepo) GLIBC_REPO_BASES else MAIN_REPO_BASES
            val index = loadRepoIndex(useGlibcRepo, baseUrls, onLog)
                ?: return@withContext Result.failure(
                    IllegalStateException("Unable to download Termux Packages index (${if (useGlibcRepo) "glibc" else "main"})")
                )

            val installedFromBootstrap = if (forceReinstallDeps) emptySet() else readInstalledBootstrapPackages()
            val orderedToInstall = resolveDependencyOrder(
                roots = packageNames,
                index = index,
                alreadyInstalled = installedFromBootstrap
            )

            if (orderedToInstall.isEmpty()) {
                return@withContext Result.failure(
                    IllegalStateException("Packages ${packageNames.joinToString()} not found in Termux repository")
                )
            }

            onLog("[APT] Resolved ${orderedToInstall.size} package(s): ${orderedToInstall.joinToString(", ") { it.name }}")
            val debsDir = File(envConfig.tmpDir, "termux-debs").apply { mkdirs() }
            val installedNames = mutableListOf<String>()
            val total = orderedToInstall.size.coerceAtLeast(1)

            orderedToInstall.forEachIndexed { idx, pkg ->
                val baseStep = idx.toFloat() / total.toFloat()
                val stepSpan = 1f / total.toFloat()
                onProgress(baseStep, "Fetching ${pkg.name} (${idx + 1}/$total)...")

                val debFile = File(debsDir, pkg.filename.substringAfterLast('/'))
                var downloadedOk = false
                var lastErr: Throwable? = null

                for (repoBase in baseUrls) {
                    val url = "${repoBase.trimEnd('/')}/${pkg.filename.trimStart('/')}"
                    val dlRes = downloader.downloadFile(url, debFile) { p, _ ->
                        onProgress(baseStep + p * stepSpan * 0.65f, "Downloading ${pkg.name} (${idx + 1}/$total)...")
                    }
                    if (dlRes.isSuccess) {
                        downloadedOk = true
                        break
                    } else {
                        lastErr = dlRes.exceptionOrNull()
                    }
                }

                if (!downloadedOk) {
                    return@withContext Result.failure(
                        lastErr ?: IllegalStateException("Failed to download ${pkg.name}")
                    )
                }

                onProgress(baseStep + stepSpan * 0.70f, "Extracting ${pkg.name}...")
                ArchiveExtractor.extractTermuxDeb(
                    debFile = debFile,
                    prefixDir = envConfig.prefixDir,
                    homeDir = envConfig.homeDir
                )
                debFile.delete()
                installedNames += pkg.name
            }

            recordInstalledPackages(installedNames)
            onProgress(1f, "Installed ${installedNames.joinToString(", ")}")
            Result.success(installedNames)
        } catch (t: Throwable) {
            Log.e(TAG, "installPackages failed for $packageNames", t)
            Result.failure(t)
        }
    }

    private suspend fun loadRepoIndex(
        useGlibcRepo: Boolean,
        baseUrls: List<String>,
        onLog: (String) -> Unit
    ): TermuxRepoIndex? {
        val cached = if (useGlibcRepo) glibcIndexCache else mainIndexCache
        if (cached != null) return cached

        val suffix = if (useGlibcRepo) "glibc" else "main"
        val indexFile = File(envConfig.tmpDir, "Packages-$suffix")
        val gzFile = File(envConfig.tmpDir, "Packages-$suffix.gz")
        val distPath = if (useGlibcRepo) {
            "dists/glibc/stable/binary-aarch64"
        } else {
            "dists/stable/main/binary-aarch64"
        }

        if (!indexFile.exists() || indexFile.length() < 10_000L) {
            var fetched = false
            for (repoBase in baseUrls) {
                val gzUrl = "${repoBase.trimEnd('/')}/$distPath/Packages.gz"
                onLog("[APT] Fetching index $gzUrl")
                val dlGz = downloader.downloadFile(gzUrl, gzFile) { _, _ -> }
                if (dlGz.isSuccess && gzFile.exists() && gzFile.length() > 1000L) {
                    try {
                        GZIPInputStream(FileInputStream(gzFile)).use { gzIn ->
                            indexFile.outputStream().use { out -> gzIn.copyTo(out) }
                        }
                        gzFile.delete()
                        fetched = true
                        break
                    } catch (t: Throwable) {
                        Log.w(TAG, "Failed gunzipping $gzUrl", t)
                    }
                }
                val plainUrl = "${repoBase.trimEnd('/')}/$distPath/Packages"
                val dlPlain = downloader.downloadFile(plainUrl, indexFile) { _, _ -> }
                if (dlPlain.isSuccess && indexFile.exists() && indexFile.length() > 10_000L) {
                    fetched = true
                    break
                }
            }
            if (!fetched) return null
        }

        val parsed = parsePackagesIndex(indexFile)
        if (useGlibcRepo) {
            glibcIndexCache = parsed
        } else {
            mainIndexCache = parsed
        }
        return parsed
    }

    private fun parsePackagesIndex(indexFile: File): TermuxRepoIndex {
        val packages = LinkedHashMap<String, TermuxDebPackage>(4096)
        val providesMap = HashMap<String, String>(512)

        var pkgName: String? = null
        var filename: String? = null
        var dependsRaw: String? = null
        var providesRaw: String? = null

        fun flushStanza() {
            val name = pkgName
            val file = filename
            if (!name.isNullOrBlank() && !file.isNullOrBlank()) {
                val deps = parseDepList(dependsRaw)
                val provs = parseDepList(providesRaw)
                packages[name] = TermuxDebPackage(
                    name = name,
                    filename = file,
                    depends = deps,
                    provides = provs
                )
                provs.forEach { p ->
                    providesMap.putIfAbsent(p, name)
                }
            }
            pkgName = null
            filename = null
            dependsRaw = null
            providesRaw = null
        }

        BufferedReader(InputStreamReader(FileInputStream(indexFile), Charsets.UTF_8)).use { reader ->
            var line: String?
            while (reader.readLine().also { line = it } != null) {
                val l = line ?: continue
                if (l.isBlank()) {
                    flushStanza()
                    continue
                }
                when {
                    l.startsWith("Package:") -> pkgName = l.removePrefix("Package:").trim()
                    l.startsWith("Filename:") -> filename = l.removePrefix("Filename:").trim()
                    l.startsWith("Depends:") -> dependsRaw = l.removePrefix("Depends:").trim()
                    l.startsWith("Provides:") -> providesRaw = l.removePrefix("Provides:").trim()
                }
            }
            flushStanza()
        }

        return TermuxRepoIndex(packages, providesMap)
    }

    private fun parseDepList(raw: String?): List<String> {
        if (raw.isNullOrBlank()) return emptyList()
        return raw.split(",")
            .mapNotNull { token ->
                val firstAlt = token.substringBefore('|').trim()
                val withoutVer = firstAlt.substringBefore('(').trim()
                val clean = withoutVer.substringBefore(':').trim()
                clean.takeIf { it.isNotEmpty() }
            }
    }

    private fun resolveDependencyOrder(
        roots: List<String>,
        index: TermuxRepoIndex,
        alreadyInstalled: Set<String>
    ): List<TermuxDebPackage> {
        val result = ArrayList<TermuxDebPackage>()
        val visited = HashSet<String>()
        val rootSet = roots.toSet()

        fun visit(rawName: String) {
            val resolvedName = when {
                index.packages.containsKey(rawName) -> rawName
                index.providesMap.containsKey(rawName) -> index.providesMap[rawName]!!
                else -> return
            }
            if (!visited.add(resolvedName)) return
            val pkg = index.packages[resolvedName] ?: return

            if (resolvedName !in rootSet && alreadyInstalled.contains(resolvedName)) {
                return
            }

            for (dep in pkg.depends) {
                visit(dep)
            }
            result.add(pkg)
        }

        roots.forEach { visit(it) }
        return result
    }

    private fun readInstalledBootstrapPackages(): Set<String> {
        val installed = HashSet<String>()
        val statusFiles = listOf(
            File(envConfig.prefixDir, "var/lib/dpkg/status"),
            File(envConfig.prefixDir, "var/lib/flutter-studio-installed.txt")
        )
        val dpkgStatus = statusFiles[0]
        if (dpkgStatus.exists()) {
            try {
                var currentPkg: String? = null
                var okInstalled = false
                dpkgStatus.forEachLine { line ->
                    when {
                        line.isBlank() -> {
                            if (okInstalled && !currentPkg.isNullOrBlank()) {
                                installed.add(currentPkg!!)
                            }
                            currentPkg = null
                            okInstalled = false
                        }
                        line.startsWith("Package:") -> currentPkg = line.removePrefix("Package:").trim()
                        line.startsWith("Status:") -> okInstalled = line.contains("installed")
                    }
                }
                if (okInstalled && !currentPkg.isNullOrBlank()) {
                    installed.add(currentPkg!!)
                }
            } catch (_: Throwable) {
            }
        }
        val markerFile = statusFiles[1]
        if (markerFile.exists()) {
            try {
                markerFile.forEachLine { line ->
                    val name = line.trim()
                    if (name.isNotEmpty()) installed.add(name)
                }
            } catch (_: Throwable) {
            }
        }
        return installed
    }

    private fun recordInstalledPackages(names: List<String>) {
        if (names.isEmpty()) return
        try {
            val markerFile = File(envConfig.prefixDir, "var/lib/flutter-studio-installed.txt")
            markerFile.parentFile?.mkdirs()
            val existing = if (markerFile.exists()) markerFile.readLines().toMutableSet() else mutableSetOf()
            existing.addAll(names)
            markerFile.writeText(existing.sorted().joinToString("\n") + "\n")
        } catch (_: Throwable) {
        }
    }

    companion object {
        private const val TAG = "TermuxAptInstaller"

        val MAIN_REPO_BASES = listOf(
            "https://packages-cf.termux.dev/apt/termux-main",
            "https://packages.termux.dev/apt/termux-main"
        )

        val GLIBC_REPO_BASES = listOf(
            "https://packages-cf.termux.dev/apt/termux-glibc",
            "https://packages.termux.dev/apt/termux-glibc"
        )
    }
}
