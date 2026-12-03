package com.example.sdk

import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.TimeUnit

class SdkDownloader {

    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(180, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .retryOnConnectionFailure(true)
        .build()

    suspend fun downloadFile(
        url: String,
        targetFile: File,
        onProgress: (progress: Float, detail: String) -> Unit
    ): Result<File> = withContext(Dispatchers.IO) {
        try {
            val parent = targetFile.parentFile
            if (parent != null && !parent.exists() && !parent.mkdirs()) {
                return@withContext Result.failure(
                    IOException("Unable to create download directory: ${parent.absolutePath}")
                )
            }
            if (targetFile.exists()) {
                targetFile.delete()
            }

            val request = Request.Builder()
                .url(url)
                .header("User-Agent", USER_AGENT)
                .build()

            httpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    val err = IOException("HTTP ${response.code} (${response.message}) for $url")
                    Log.e(TAG, "Download HTTP error", err)
                    return@withContext Result.failure(err)
                }

                val body = response.body
                    ?: return@withContext Result.failure(IOException("Empty response body from $url"))

                val contentLength = body.contentLength()
                val tempFile = File(targetFile.parentFile, "${targetFile.name}.part")
                if (tempFile.exists()) tempFile.delete()

                body.byteStream().use { input ->
                    tempFile.parentFile?.mkdirs()
                    FileOutputStream(tempFile).use { output ->
                        val buffer = ByteArray(32 * 1024)
                        var totalRead = 0L
                        var bytesRead: Int
                        var lastPct = -1

                        while (input.read(buffer).also { bytesRead = it } != -1) {
                            output.write(buffer, 0, bytesRead)
                            totalRead += bytesRead
                            val progress = if (contentLength > 0L) {
                                (totalRead.toFloat() / contentLength.toFloat()).coerceIn(0f, 1f)
                            } else {
                                0.35f
                            }
                            val pctInt = (progress * 100).toInt()
                            if (pctInt != lastPct) {
                                lastPct = pctInt
                                val mbRead = String.format("%.1f MB", totalRead / (1024f * 1024f))
                                val mbTotal = if (contentLength > 0L) {
                                    String.format(" / %.1f MB", contentLength / (1024f * 1024f))
                                } else {
                                    ""
                                }
                                onProgress(progress, "Downloading: $mbRead$mbTotal")
                            }
                        }
                        output.flush()
                    }
                }

                if (!tempFile.renameTo(targetFile)) {
                    tempFile.copyTo(targetFile, overwrite = true)
                    tempFile.delete()
                }
            }

            Result.success(targetFile)
        } catch (t: Throwable) {
            Log.e(TAG, "Download failed for $url\n${t.stackTraceToString()}", t)
            val readable = "${t.javaClass.simpleName}: ${t.message ?: "Unknown network or storage error"}"
            Result.failure(IOException(readable, t))
        }
    }

    suspend fun resolveTermuxBootstrapUrl(): Result<String> = withContext(Dispatchers.IO) {
        try {
            val assetUrl = findGitHubReleaseAssetUrl(
                releasesApiUrl = TERMUX_RELEASES_API,
                matcher = { name -> name.equals("bootstrap-aarch64.zip", ignoreCase = true) }
            )
            if (assetUrl != null) {
                return@withContext Result.success(assetUrl)
            }
            // Fallback to latest release redirect if API returned no matching asset
            Result.success(TERMUX_BOOTSTRAP_LATEST_FALLBACK)
        } catch (t: Throwable) {
            Log.e(TAG, "Failed to resolve Termux bootstrap URL via GitHub API", t)
            Result.success(TERMUX_BOOTSTRAP_LATEST_FALLBACK)
        }
    }

    suspend fun resolveFlutterLinuxArm64Url(): Result<String> = withContext(Dispatchers.IO) {
        try {
            // 1. Check official Google Flutter releases metadata for Linux ARM64
            val officialRequest = Request.Builder()
                .url(FLUTTER_RELEASES_LINUX_JSON)
                .header("User-Agent", USER_AGENT)
                .build()

            httpClient.newCall(officialRequest).execute().use { response ->
                if (response.isSuccessful) {
                    val jsonText = response.body?.string().orEmpty()
                    if (jsonText.isNotBlank()) {
                        val root = JSONObject(jsonText)
                        val baseUrl = root.optString(
                            "base_url",
                            "https://storage.googleapis.com/flutter_infra_release/releases"
                        ).trimEnd('/')
                        val releases = root.optJSONArray("releases")
                        val stableHash = root.optJSONObject("current_release")?.optString("stable").orEmpty()

                        if (releases != null) {
                            for (i in 0 until releases.length()) {
                                val rel = releases.optJSONObject(i) ?: continue
                                val channel = rel.optString("channel")
                                val arch = rel.optString("dart_sdk_arch")
                                val archive = rel.optString("archive")
                                val hash = rel.optString("hash")
                                val isArm64 = arch.equals("arm64", ignoreCase = true) ||
                                    arch.equals("aarch64", ignoreCase = true) ||
                                    archive.contains("arm64", ignoreCase = true) ||
                                    archive.contains("aarch64", ignoreCase = true)
                                if (isArm64 && (hash == stableHash || channel == "stable") && archive.isNotBlank()) {
                                    return@withContext Result.success("$baseUrl/$archive")
                                }
                            }
                        }
                    }
                }
            }

            // 2. Resolve exact asset URL from GitHub ARM64 Flutter releases API
            val arm64Asset = findGitHubReleaseAssetUrl(
                releasesApiUrl = FLUTTER_ARM64_RELEASES_API,
                matcher = { name ->
                    val lower = name.lowercase()
                    (lower.endsWith(".tar.xz") || lower.endsWith(".tar.gz")) &&
                        (lower.contains("arm64") || lower.contains("aarch64")) &&
                        !lower.contains("armv7")
                }
            )
            if (arm64Asset != null) {
                return@withContext Result.success(arm64Asset)
            }

            // 3. Fallback to official Flutter stable source tarball (paired with official ARM64 Dart SDK)
            Result.success(FLUTTER_SOURCE_STABLE_TARBALL)
        } catch (t: Throwable) {
            Log.e(TAG, "Failed to resolve Flutter ARM64 URL; using official stable tarball fallback", t)
            Result.success(FLUTTER_SOURCE_STABLE_TARBALL)
        }
    }

    suspend fun resolveUbuntu24Arm64RootfsUrl(): Result<String> = withContext(Dispatchers.IO) {
        try {
            // 1. Check direct base 24.04 URL first
            val headReq = Request.Builder()
                .url(UBUNTU_24_BASE_ARM64_URL)
                .head()
                .header("User-Agent", USER_AGENT)
                .build()
            val directOk = try {
                httpClient.newCall(headReq).execute().use { it.isSuccessful }
            } catch (_: Throwable) {
                false
            }
            if (directOk) {
                return@withContext Result.success(UBUNTU_24_BASE_ARM64_URL)
            }

            // 2. Parse cdimage.ubuntu.com release directory for point releases (e.g. 24.04.1 / 24.04.2)
            val indexReq = Request.Builder()
                .url(UBUNTU_24_RELEASE_INDEX)
                .header("User-Agent", USER_AGENT)
                .build()
            httpClient.newCall(indexReq).execute().use { response ->
                if (response.isSuccessful) {
                    val html = response.body?.string().orEmpty()
                    val regex = Regex("""ubuntu-base-24\.04(?:\.\d+)?-base-arm64\.tar\.gz""")
                    val match = regex.findAll(html).lastOrNull()?.value
                    if (!match.isNullOrBlank()) {
                        return@withContext Result.success("$UBUNTU_24_RELEASE_INDEX$match")
                    }
                }
            }
            Result.success(UBUNTU_24_BASE_ARM64_URL)
        } catch (t: Throwable) {
            Log.w(TAG, "Failed resolving Ubuntu 24.04 rootfs URL; using default", t)
            Result.success(UBUNTU_24_BASE_ARM64_URL)
        }
    }

    suspend fun resolveAarch64AndroidToolsUrl(): Result<String?> = withContext(Dispatchers.IO) {
        try {
            val asset = findGitHubReleaseAssetUrl(
                releasesApiUrl = ANDROID_SDK_TOOLS_ARM64_API,
                matcher = { name ->
                    val lower = name.lowercase()
                    (lower.endsWith(".zip") || lower.endsWith(".tar.gz") || lower.endsWith(".tar.xz")) &&
                        (lower.contains("aarch64") || lower.contains("arm64"))
                }
            )
            Result.success(asset)
        } catch (t: Throwable) {
            Log.e(TAG, "Failed to resolve aarch64 android-sdk-tools URL", t)
            Result.success(null)
        }
    }

    private fun findGitHubReleaseAssetUrl(
        releasesApiUrl: String,
        matcher: (assetName: String) -> Boolean
    ): String? {
        val request = Request.Builder()
            .url(releasesApiUrl)
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", USER_AGENT)
            .build()

        httpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                Log.w(TAG, "GitHub API HTTP ${response.code} for $releasesApiUrl")
                return null
            }
            val body = response.body?.string().orEmpty()
            if (body.isBlank()) return null

            val releases = JSONArray(body)
            for (i in 0 until releases.length()) {
                val release = releases.optJSONObject(i) ?: continue
                if (release.optBoolean("draft", false)) continue
                val assets = release.optJSONArray("assets") ?: continue
                for (j in 0 until assets.length()) {
                    val asset = assets.optJSONObject(j) ?: continue
                    val name = asset.optString("name")
                    val downloadUrl = asset.optString("browser_download_url")
                    if (name.isNotBlank() && downloadUrl.isNotBlank() && matcher(name)) {
                        return downloadUrl
                    }
                }
            }
        }
        return null
    }

    companion object {
        private const val TAG = "SdkDownloader"
        private const val USER_AGENT = "FlutterStudio-Android/1.0"

        const val TERMUX_RELEASES_API =
            "https://api.github.com/repos/termux/termux-packages/releases?per_page=10"

        const val TERMUX_BOOTSTRAP_LATEST_FALLBACK =
            "https://github.com/termux/termux-packages/releases/latest/download/bootstrap-aarch64.zip"

        const val UBUNTU_24_BASE_ARM64_URL =
            "https://cdimage.ubuntu.com/ubuntu-base/releases/24.04/release/ubuntu-base-24.04-base-arm64.tar.gz"

        const val UBUNTU_24_RELEASE_INDEX =
            "https://cdimage.ubuntu.com/ubuntu-base/releases/24.04/release/"

        const val OPENJDK_17_AARCH64_URL =
            "https://github.com/adoptium/temurin17-binaries/releases/download/jdk-17.0.13%2B11/OpenJDK17U-jdk_aarch64_linux_hotspot_17.0.13_11.tar.gz"

        const val ANDROID_CMDLINE_TOOLS_URL =
            "https://dl.google.com/android/repository/commandlinetools-linux-11076708_latest.zip"

        const val ANDROID_SDK_TOOLS_ARM64_API =
            "https://api.github.com/repos/lzhiyong/android-sdk-tools/releases?per_page=5"

        const val FLUTTER_RELEASES_LINUX_JSON =
            "https://storage.googleapis.com/flutter_infra_release/releases/releases_linux.json"

        const val FLUTTER_ARM64_RELEASES_API =
            "https://api.github.com/repos/zhzhzhy/Flutter-SDK-ARM64/releases?per_page=10"

        const val FLUTTER_SOURCE_STABLE_TARBALL =
            "https://github.com/flutter/flutter/archive/refs/heads/stable.tar.gz"

        const val DART_SDK_ARM64_URL =
            "https://storage.googleapis.com/dart-archive/channels/stable/release/latest/sdk/dartsdk-linux-arm64-release.zip"
    }
}
