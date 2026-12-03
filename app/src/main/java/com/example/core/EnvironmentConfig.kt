package com.example.core

import android.content.Context
import android.os.Build
import android.os.Environment
import java.io.File

class EnvironmentConfig(private val context: Context) {

    val filesRoot: File get() = context.filesDir
    val prefixDir: File get() = File(filesRoot, "usr")
    val homeDir: File get() = File(filesRoot, "home")
    val tmpDir: File get() = File(filesRoot, "tmp")
    val prootTmpDir: File get() = File(prefixDir, "tmp")

    // Ubuntu 24.04 ARM64 PRoot container paths on host
    val ubuntuRootDir: File get() = File(filesRoot, "ubuntu-fs")
    val ubuntuTmpDir: File get() = File(ubuntuRootDir, "tmp")
    val ubuntuDevShmDir: File get() = File(ubuntuRootDir, "dev/shm")
    val ubuntuHomeHostDir: File get() = File(ubuntuRootDir, "home/$CONTAINER_DEV_USER")
    val ubuntuFlutterHostDir: File get() = File(ubuntuHomeHostDir, "flutter")
    val ubuntuAndroidSdkHostDir: File get() = File(ubuntuHomeHostDir, "android-sdk")
    val ubuntuPubCacheHostDir: File get() = File(ubuntuHomeHostDir, ".pub-cache")
    val ubuntuProjectsHostDir: File get() = File(ubuntuHomeHostDir, "projects")

    // Legacy host paths (kept for fallback compatibility)
    val jdkBaseDir: File get() = File(filesRoot, "jdk17")
    val androidSdkDir: File get() = File(filesRoot, "android-sdk")
    val flutterBaseDir: File get() = File(filesRoot, "flutter")
    val pubCacheDir: File get() = File(homeDir, ".pub-cache")
    val internalProjectsDir: File get() = File(filesRoot, "projects")

    val deviceAbi: String
        get() = Build.SUPPORTED_ABIS.firstOrNull() ?: "arm64-v8a"

    val externalStorageRoot: File?
        get() = Environment.getExternalStorageDirectory()

    val defaultProjectsDir: File
        get() {
            val hasManageExternal = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                Environment.isExternalStorageManager()
            } else {
                true
            }
            val external = externalStorageRoot
            if (hasManageExternal && external != null) {
                val candidate = File(external, "FlutterProjects")
                if (candidate.exists() || candidate.mkdirs() || external.canWrite()) {
                    return candidate
                }
            }
            if (!internalProjectsDir.exists()) internalProjectsDir.mkdirs()
            return internalProjectsDir
        }

    fun ensureBaseDirectories() {
        listOf(
            prefixDir,
            File(prefixDir, "bin"),
            prootTmpDir,
            homeDir,
            File(homeDir, ".android"),
            File(homeDir, ".gradle"),
            tmpDir,
            internalProjectsDir
        ).forEach {
            if (!it.exists()) it.mkdirs()
        }
    }

    fun ensureContainerSupportDirectories() {
        listOf(
            ubuntuRootDir,
            ubuntuTmpDir,
            ubuntuDevShmDir
        ).forEach {
            if (!it.exists()) it.mkdirs()
        }
    }

    fun resolveProotBinary(): File? {
        val proot = File(prefixDir, "bin/proot")
        return if (proot.exists()) proot else null
    }

    fun resolveTarBinary(): File? {
        val tar = File(prefixDir, "bin/tar")
        return if (tar.exists()) tar else null
    }

    fun resolveUbuntuJavaHomeContainerPath(): String {
        val jvmRoot = File(ubuntuRootDir, "usr/lib/jvm")
        val arm64Dir = File(jvmRoot, "java-17-openjdk-arm64")
        if (File(arm64Dir, "bin/java").exists()) {
            return "/usr/lib/jvm/java-17-openjdk-arm64"
        }
        val detected = jvmRoot.listFiles()
            ?.firstOrNull { it.isDirectory && File(it, "bin/java").exists() }
        return if (detected != null) "/usr/lib/jvm/${detected.name}" else CONTAINER_JAVA_HOME
    }

    fun resolveJavaHome(): File {
        val ubuntuJvmRoot = File(ubuntuRootDir, "usr/lib/jvm")
        val ubuntuArm64 = File(ubuntuJvmRoot, "java-17-openjdk-arm64")
        if (File(ubuntuArm64, "bin/java").exists()) return ubuntuArm64
        val anyUbuntuJvm = ubuntuJvmRoot.listFiles()
            ?.firstOrNull { it.isDirectory && File(it, "bin/java").exists() }
        if (anyUbuntuJvm != null) return anyUbuntuJvm

        val termuxJvm = File(prefixDir, "lib/jvm/java-17-openjdk")
        if (File(termuxJvm, "bin/java").exists()) return termuxJvm

        val anyJvm = File(prefixDir, "lib/jvm")
            .listFiles()
            ?.firstOrNull { it.isDirectory && File(it, "bin/java").exists() }
        if (anyJvm != null) return anyJvm

        val optJdk = File(prefixDir, "opt/openjdk")
        if (File(optJdk, "bin/java").exists()) return optJdk
        return ubuntuArm64
    }

    fun resolveGitBinary(): File? {
        val ubuntuGit = File(ubuntuRootDir, "usr/bin/git")
        if (ubuntuGit.exists()) return ubuntuGit
        val git = File(prefixDir, "bin/git")
        return if (git.exists()) git else null
    }

    fun resolveFlutterRoot(): File {
        if (File(ubuntuFlutterHostDir, "bin/flutter").exists()) return ubuntuFlutterHostDir
        if (isUbuntuRootfsInstalled() && ubuntuFlutterHostDir.exists()) return ubuntuFlutterHostDir
        if (File(flutterBaseDir, "bin/flutter").exists()) return flutterBaseDir
        val nested = flutterBaseDir.listFiles()?.firstOrNull { it.isDirectory && File(it, "bin/flutter").exists() }
        return nested ?: ubuntuFlutterHostDir
    }

    fun resolveDartBinary(): File? {
        val candidates = listOf(
            File(ubuntuFlutterHostDir, "bin/cache/dart-sdk/bin/dart"),
            File(ubuntuFlutterHostDir, "bin/dart"),
            File(flutterBaseDir, "bin/cache/dart-sdk/bin/dart"),
            File(flutterBaseDir, "bin/dart"),
            File(prefixDir, "bin/dart")
        )
        return candidates.firstOrNull { it.exists() }
    }

    fun resolveFlutterBinary(): File? {
        val ubuntuBin = File(ubuntuFlutterHostDir, "bin/flutter")
        if (ubuntuBin.exists()) return ubuntuBin
        val legacyBin = File(resolveFlutterRoot(), "bin/flutter")
        return if (legacyBin.exists()) legacyBin else null
    }

    fun resolveUbuntuAdbHostBinary(): File? {
        val candidates = listOf(
            File(ubuntuRootDir, "usr/bin/adb"),
            File(ubuntuAndroidSdkHostDir, "platform-tools/adb")
        )
        return candidates.firstOrNull { it.exists() }
    }

    fun resolveAdbBinary(): File? {
        val candidates = listOf(
            File(ubuntuRootDir, "usr/bin/adb"),
            File(ubuntuAndroidSdkHostDir, "platform-tools/adb"),
            File(prefixDir, "bin/adb"),
            File(androidSdkDir, "platform-tools/adb")
        )
        return candidates.firstOrNull { it.exists() }
    }

    fun resolveShellBinary(): String {
        val bash = File(prefixDir, "bin/bash")
        if (bash.exists() && bash.canExecute()) return bash.absolutePath
        val sh = File(prefixDir, "bin/sh")
        if (sh.exists() && sh.canExecute()) return sh.absolutePath
        return "/system/bin/sh"
    }

    fun isProotEnvironmentReady(): Boolean =
        resolveProotBinary() != null && isUbuntuRootfsInstalled()

    fun toContainerPath(hostFile: File?): String {
        if (hostFile == null) return CONTAINER_DEV_HOME
        val path = try {
            hostFile.canonicalPath
        } catch (_: Throwable) {
            hostFile.absolutePath
        }
        val ubuntuRootPath = try {
            ubuntuRootDir.canonicalPath
        } catch (_: Throwable) {
            ubuntuRootDir.absolutePath
        }
        if (path == ubuntuRootPath) return "/"
        if (path.startsWith("$ubuntuRootPath/")) {
            return path.removePrefix(ubuntuRootPath)
        }
        val ubuntuRaw = ubuntuRootDir.absolutePath
        if (path == ubuntuRaw) return "/"
        if (path.startsWith("$ubuntuRaw/")) {
            return path.removePrefix(ubuntuRaw)
        }
        // External storage & internalProjectsDir are bind-mounted at their exact host paths inside PRoot
        return path
    }

    fun toHostFile(containerPath: String): File {
        val clean = containerPath.trim()
        val extRoot = externalStorageRoot
        if (extRoot != null) {
            val extPath = extRoot.absolutePath
            if (clean == "/sdcard" || clean.startsWith("/sdcard/")) {
                val rel = clean.removePrefix("/sdcard").trimStart('/')
                return if (rel.isEmpty()) extRoot else File(extRoot, rel)
            }
            if (clean == extPath || clean.startsWith("$extPath/")) {
                return File(clean)
            }
        }
        val internalPath = internalProjectsDir.absolutePath
        if (clean == internalPath || clean.startsWith("$internalPath/")) {
            return File(clean)
        }
        return File(ubuntuRootDir, clean.trimStart('/'))
    }

    /**
     * Host environment variables required to execute the Termux Bionic `proot` binary itself.
     * Note: inside PRoot, guest commands are wrapped with `/usr/bin/env -i` so Termux
     * `LD_LIBRARY_PATH` never leaks into Ubuntu glibc binaries.
     */
    fun buildHostProotEnvironmentMap(): Map<String, String> {
        ensureBaseDirectories()
        if (!prootTmpDir.exists()) prootTmpDir.mkdirs()
        val prefix = prefixDir.absolutePath
        val prootTmp = prootTmpDir.absolutePath
        return linkedMapOf(
            "PREFIX" to prefix,
            "HOME" to homeDir.absolutePath,
            "TMPDIR" to prootTmp,
            "TEMP" to prootTmp,
            "TMP" to prootTmp,
            "PROOT_TMP_DIR" to prootTmp,
            "PROOT_NO_SECCOMP" to "1",
            "LD_LIBRARY_PATH" to "$prefix/lib",
            "TERM" to "xterm-256color",
            "COLORTERM" to "truecolor",
            "LANG" to "C.UTF-8",
            "PATH" to listOf(
                "$prefix/bin",
                "$prefix/bin/applets",
                "/system/bin",
                "/system/xbin"
            ).joinToString(":")
        )
    }

    fun buildHostProotEnvironmentArray(): Array<String> =
        buildHostProotEnvironmentMap().entries.map { "${it.key}=${it.value}" }.toTypedArray()

    fun buildContainerEnvironmentMap(asRoot: Boolean = false): Map<String, String> {
        val javaHome = resolveUbuntuJavaHomeContainerPath()
        val guestUser = if (asRoot) "root" else CONTAINER_DEV_USER
        val guestHome = if (asRoot) "/root" else CONTAINER_DEV_HOME
        val pathParts = listOf(
            "$CONTAINER_FLUTTER_ROOT/bin",
            "$CONTAINER_FLUTTER_ROOT/bin/cache/dart-sdk/bin",
            "$CONTAINER_ANDROID_HOME/cmdline-tools/latest/bin",
            "$CONTAINER_ANDROID_HOME/platform-tools",
            "$CONTAINER_ANDROID_HOME/build-tools/34.0.0",
            "$javaHome/bin",
            "/usr/local/sbin",
            "/usr/local/bin",
            "/usr/sbin",
            "/usr/bin",
            "/sbin",
            "/bin"
        )
        return linkedMapOf(
            "HOME" to guestHome,
            "USER" to guestUser,
            "LOGNAME" to guestUser,
            "TERM" to "xterm-256color",
            "COLORTERM" to "truecolor",
            "LANG" to "C.UTF-8",
            "LC_ALL" to "C.UTF-8",
            "TMPDIR" to "/tmp",
            "TEMP" to "/tmp",
            "TMP" to "/tmp",
            "JAVA_HOME" to javaHome,
            "ANDROID_HOME" to CONTAINER_ANDROID_HOME,
            "ANDROID_SDK_ROOT" to CONTAINER_ANDROID_HOME,
            "FLUTTER_ROOT" to CONTAINER_FLUTTER_ROOT,
            "PUB_CACHE" to CONTAINER_PUB_CACHE,
            "GIT_DISCOVERY_ACROSS_FILESYSTEM" to "1",
            "DEBIAN_FRONTEND" to "noninteractive",
            "PATH" to pathParts.joinToString(":")
        )
    }

    fun buildProotCommand(
        guestCommand: List<String>,
        workingDir: File? = null,
        containerWorkingDir: String? = null,
        asRoot: Boolean = false,
        extraGuestEnv: Map<String, String> = emptyMap(),
        useEnvWrapper: Boolean = true
    ): List<String> {
        ensureBaseDirectories()
        ensureContainerSupportDirectories()
        if (!prootTmpDir.exists()) prootTmpDir.mkdirs()

        val prootBin = resolveProotBinary()?.absolutePath ?: File(prefixDir, "bin/proot").absolutePath
        val defaultWorkDir = if (asRoot || !ubuntuHomeHostDir.exists()) "/" else CONTAINER_DEV_HOME
        val requestedWorkDir = containerWorkingDir
            ?: if (workingDir != null) toContainerPath(workingDir) else defaultWorkDir
        val workPath = if (requestedWorkDir == CONTAINER_DEV_HOME && !ubuntuHomeHostDir.exists()) {
            "/"
        } else {
            requestedWorkDir
        }
        val guestEnv = buildContainerEnvironmentMap(asRoot).toMutableMap().apply {
            putAll(extraGuestEnv)
        }
        val envBin = when {
            File(ubuntuRootDir, "usr/bin/env").exists() -> "/usr/bin/env"
            File(ubuntuRootDir, "bin/env").exists() -> "/bin/env"
            else -> null
        }

        return buildList {
            add(prootBin)
            add("--link2symlink")
            if (asRoot) {
                add("-0")
            } else {
                add("--change-id=$CONTAINER_DEV_UID:$CONTAINER_DEV_GID")
            }
            add("-r")
            add(ubuntuRootDir.absolutePath)
            add("-b")
            add("/dev")
            add("-b")
            add("/proc")
            add("-b")
            add("/sys")
            add("-b")
            add("${ubuntuDevShmDir.absolutePath}:/dev/shm")

            val ext = externalStorageRoot
            if (ext != null && ext.exists()) {
                val extPath = ext.absolutePath
                add("-b")
                add("$extPath:/sdcard")
                if (extPath != "/sdcard") {
                    add("-b")
                    add("$extPath:$extPath")
                }
            }
            if (internalProjectsDir.exists()) {
                val projPath = internalProjectsDir.absolutePath
                add("-b")
                add("$projPath:$projPath")
            }

            add("-w")
            add(workPath)
            if (useEnvWrapper && envBin != null) {
                add(envBin)
                add("-i")
                guestEnv.forEach { (k, v) -> add("$k=$v") }
            }
            val normalizedGuestCmd = if (guestCommand.isNotEmpty() &&
                (guestCommand[0] == "/bin/sh" || guestCommand[0] == "/usr/bin/sh") &&
                File(ubuntuRootDir, "usr/bin/dash").exists()
            ) {
                listOf("/usr/bin/dash") + guestCommand.drop(1)
            } else {
                guestCommand
            }
            addAll(normalizedGuestCmd)
        }
    }

    fun buildEnvironmentMap(): Map<String, String> {
        ensureBaseDirectories()
        val javaHome = resolveJavaHome().absolutePath
        val flutterRoot = resolveFlutterRoot().absolutePath
        val androidHome = if (ubuntuAndroidSdkHostDir.exists()) {
            ubuntuAndroidSdkHostDir.absolutePath
        } else {
            androidSdkDir.absolutePath
        }
        val prefix = prefixDir.absolutePath
        val home = homeDir.absolutePath
        val tmp = tmpDir.absolutePath
        val pubCache = if (ubuntuPubCacheHostDir.exists()) {
            ubuntuPubCacheHostDir.absolutePath
        } else {
            pubCacheDir.absolutePath
        }

        val pathParts = listOf(
            "$prefix/bin",
            "$flutterRoot/bin",
            "$androidHome/cmdline-tools/latest/bin",
            "$androidHome/platform-tools",
            "$flutterRoot/bin/cache/dart-sdk/bin",
            "$javaHome/bin",
            "$prefix/bin/applets",
            "/system/bin",
            "/system/xbin"
        )

        return linkedMapOf(
            "PREFIX" to prefix,
            "TERMUX_PREFIX" to prefix,
            "HOME" to home,
            "TMPDIR" to prootTmpDir.absolutePath,
            "TEMP" to prootTmpDir.absolutePath,
            "TMP" to prootTmpDir.absolutePath,
            "PROOT_TMP_DIR" to prootTmpDir.absolutePath,
            "PROOT_NO_SECCOMP" to "1",
            "JAVA_HOME" to javaHome,
            "ANDROID_HOME" to androidHome,
            "ANDROID_SDK_ROOT" to androidHome,
            "FLUTTER_ROOT" to flutterRoot,
            "PUB_CACHE" to pubCache,
            "LD_LIBRARY_PATH" to "$prefix/lib",
            "TERM" to "xterm-256color",
            "COLORTERM" to "truecolor",
            "LANG" to "en_US.UTF-8",
            "SSL_CERT_FILE" to "$prefix/etc/tls/cert.pem",
            "CURL_CA_BUNDLE" to "$prefix/etc/tls/cert.pem",
            "GIT_SSL_CAINFO" to "$prefix/etc/tls/cert.pem",
            "PATH" to pathParts.joinToString(":")
        )
    }

    fun buildEnvironmentArray(): Array<String> =
        buildEnvironmentMap().entries.map { "${it.key}=${it.value}" }.toTypedArray()

    fun writeShellProfile() {
        ensureBaseDirectories()
        val envMap = buildEnvironmentMap()
        val hostBashrc = buildString {
            appendLine("# Flutter Studio auto-generated host shell environment")
            envMap.forEach { (k, v) ->
                appendLine("export $k=\"$v\"")
            }
            appendLine("export PS1=\"\\[\\e[36m\\]flutter-studio\\[\\e[0m\\]:\\[\\e[32m\\]\\w\\[\\e[0m\\]\\$ \"")
        }
        val bashrc = File(homeDir, ".bashrc")
        bashrc.parentFile?.mkdirs()
        bashrc.writeText(hostBashrc)
        File(homeDir, ".bash_profile").writeText("if [ -f \"$homeDir/.bashrc\" ]; then . \"$homeDir/.bashrc\"; fi\n")
        File(homeDir, ".profile").writeText(hostBashrc)

        if (isUbuntuRootfsInstalled() && ubuntuHomeHostDir.exists()) {
            writeUbuntuDeveloperProfile()
        }
    }

    fun writeUbuntuDeveloperProfile() {
        if (!ubuntuHomeHostDir.exists()) ubuntuHomeHostDir.mkdirs()
        val containerEnv = buildContainerEnvironmentMap(asRoot = false)
        val content = buildString {
            appendLine("# Flutter Studio Ubuntu container developer environment")
            containerEnv.forEach { (k, v) ->
                appendLine("export $k=\"$v\"")
            }
            appendLine("export PS1=\"\\[\\e[36m\\]developer@ubuntu\\[\\e[0m\\]:\\[\\e[32m\\]\\w\\[\\e[0m\\]\\$ \"")
        }
        File(ubuntuHomeHostDir, ".bashrc").writeText(content)
        File(ubuntuHomeHostDir, ".bash_profile").writeText("if [ -f \"~/.bashrc\" ]; then . \"~/.bashrc\"; fi\n")
        File(ubuntuHomeHostDir, ".profile").writeText(content)
    }

    fun isBootstrapInstalled(): Boolean =
        (File(prefixDir, "bin/bash").exists() || File(prefixDir, "bin/sh").exists()) &&
            resolveProotBinary() != null &&
            resolveTarBinary() != null

    fun isUbuntuRootfsInstalled(): Boolean {
        val hasBinSh = File(ubuntuRootDir, "bin/sh").exists()
        val hasDashOrBash = File(ubuntuRootDir, "usr/bin/dash").exists() || File(ubuntuRootDir, "bin/bash").exists()
        val hasEnv = File(ubuntuRootDir, "usr/bin/env").exists()
        val hasResolvedLibLinker = File(ubuntuRootDir, "lib/ld-linux-aarch64.so.1").exists()
        val hasGnuLinker = File(ubuntuRootDir, "usr/lib/aarch64-linux-gnu/ld-linux-aarch64.so.1").exists()
        val hasApt = File(ubuntuRootDir, "usr/bin/apt-get").exists() || File(ubuntuRootDir, "usr/bin/dpkg").exists()
        val hasOsRelease = File(ubuntuRootDir, "etc/os-release").exists()
        return hasBinSh && hasDashOrBash && hasEnv && hasResolvedLibLinker && hasGnuLinker && hasApt && hasOsRelease
    }

    fun isDeveloperUserReady(): Boolean {
        if (!isUbuntuRootfsInstalled()) return false
        val passwd = File(ubuntuRootDir, "etc/passwd")
        if (!passwd.exists()) return false
        val hasDev = try {
            passwd.readLines().any { it.startsWith("$CONTAINER_DEV_USER:") }
        } catch (_: Throwable) {
            false
        }
        return hasDev && ubuntuHomeHostDir.exists() && File(ubuntuRootDir, "etc/resolv.conf").exists()
    }

    fun isUbuntuToolsAndAndroidSdkInstalled(): Boolean {
        if (!isDeveloperUserReady()) return false
        val hasGit = File(ubuntuRootDir, "usr/bin/git").exists()
        val hasAdb = File(ubuntuRootDir, "usr/bin/adb").exists()
        val hasJava = File(ubuntuRootDir, "usr/lib/jvm")
            .listFiles()
            ?.any { it.isDirectory && File(it, "bin/java").exists() } == true
        val hasSdkManager = File(ubuntuAndroidSdkHostDir, "cmdline-tools/latest/bin/sdkmanager").exists()
        val hasPlatform34 = File(ubuntuAndroidSdkHostDir, "platforms/android-34").exists()
        return hasGit && hasAdb && hasJava && hasSdkManager && hasPlatform34
    }

    fun isFlutterUbuntuInstalled(): Boolean =
        isUbuntuToolsAndAndroidSdkInstalled() &&
            File(ubuntuFlutterHostDir, "bin/flutter").exists()

    fun isFlutterInstalled(): Boolean =
        File(resolveFlutterRoot(), "bin/flutter").exists()

    fun areAllToolchainsInstalled(): Boolean =
        isBootstrapInstalled() &&
            isUbuntuRootfsInstalled() &&
            isDeveloperUserReady() &&
            isFlutterUbuntuInstalled()

    companion object {
        const val CONTAINER_DEV_USER = "developer"
        const val CONTAINER_DEV_UID = 1000
        const val CONTAINER_DEV_GID = 1000
        const val CONTAINER_DEV_HOME = "/home/developer"
        const val CONTAINER_FLUTTER_ROOT = "/home/developer/flutter"
        const val CONTAINER_ANDROID_HOME = "/home/developer/android-sdk"
        const val CONTAINER_PUB_CACHE = "/home/developer/.pub-cache"
        const val CONTAINER_PROJECTS_DIR = "/home/developer/projects"
        const val CONTAINER_JAVA_HOME = "/usr/lib/jvm/java-17-openjdk-arm64"
    }
}
