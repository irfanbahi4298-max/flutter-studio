package com.example.sdk

import android.content.Context
import android.system.Os
import android.util.Log
import com.example.core.EnvironmentConfig
import com.example.core.IdeExecutionService
import com.example.core.ProcessRunner
import com.example.terminal.TerminalSessionManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import java.io.File

class SdkManagerRepository(
    private val context: Context,
    private val envConfig: EnvironmentConfig,
    private val processRunner: ProcessRunner,
    private val downloader: SdkDownloader = SdkDownloader(),
    private val terminalSessionManager: TerminalSessionManager? = null
) {
    private val aptInstaller = TermuxAptInstaller(envConfig, downloader)
    private val dartCacheManager = DartSdkCacheManager(envConfig, processRunner, downloader)
    private val _state = MutableStateFlow(SdkManagerState())
    val state: StateFlow<SdkManagerState> = _state.asStateFlow()

    init {
        refreshInstalledStatus()
    }

    fun clearError() {
        _state.update { it.copy(errorMessage = null) }
    }

    fun refreshInstalledStatus() {
        try {
            val bootstrapOk = envConfig.isBootstrapInstalled()
            val ubuntuOk = envConfig.isUbuntuRootfsInstalled()
            val devUserOk = envConfig.isDeveloperUserReady()
            val flutterOk = envConfig.isFlutterUbuntuInstalled()

            _state.update { current ->
                val updated = current.components.toMutableMap()
                updated[SdkComponentId.BOOTSTRAP] = current.components[SdkComponentId.BOOTSTRAP]!!.copy(
                    phase = if (bootstrapOk) InstallPhase.INSTALLED else current.components[SdkComponentId.BOOTSTRAP]!!.phase.takeIf { it == InstallPhase.FAILED } ?: InstallPhase.NOT_INSTALLED,
                    progress = if (bootstrapOk) 1f else 0f,
                    statusDetail = if (bootstrapOk) "Termux proot & tar ready" else current.components[SdkComponentId.BOOTSTRAP]!!.statusDetail
                )
                updated[SdkComponentId.UBUNTU_ROOTFS] = current.components[SdkComponentId.UBUNTU_ROOTFS]!!.copy(
                    phase = if (ubuntuOk) InstallPhase.INSTALLED else current.components[SdkComponentId.UBUNTU_ROOTFS]!!.phase.takeIf { it == InstallPhase.FAILED } ?: InstallPhase.NOT_INSTALLED,
                    progress = if (ubuntuOk) 1f else 0f,
                    statusDetail = if (ubuntuOk) "Extracted in ${envConfig.ubuntuRootDir.name}" else current.components[SdkComponentId.UBUNTU_ROOTFS]!!.statusDetail
                )
                updated[SdkComponentId.DEVELOPER_USER] = current.components[SdkComponentId.DEVELOPER_USER]!!.copy(
                    phase = if (devUserOk) InstallPhase.INSTALLED else current.components[SdkComponentId.DEVELOPER_USER]!!.phase.takeIf { it == InstallPhase.FAILED } ?: InstallPhase.NOT_INSTALLED,
                    progress = if (devUserOk) 1f else 0f,
                    statusDetail = if (devUserOk) "User 'developer' (uid 1000) configured" else current.components[SdkComponentId.DEVELOPER_USER]!!.statusDetail
                )
                updated[SdkComponentId.FLUTTER_UBUNTU_SDK] = current.components[SdkComponentId.FLUTTER_UBUNTU_SDK]!!.copy(
                    phase = if (flutterOk) InstallPhase.INSTALLED else current.components[SdkComponentId.FLUTTER_UBUNTU_SDK]!!.phase.takeIf { it == InstallPhase.FAILED } ?: InstallPhase.NOT_INSTALLED,
                    progress = if (flutterOk) 1f else 0f,
                    statusDetail = if (flutterOk) "OpenJDK 17, Android 34 & Flutter ready" else current.components[SdkComponentId.FLUTTER_UBUNTU_SDK]!!.statusDetail
                )
                current.copy(
                    components = updated,
                    allCoreReady = bootstrapOk && ubuntuOk && devUserOk && flutterOk
                )
            }
        } catch (t: Throwable) {
            Log.e(TAG, "Failed to refresh SDK status", t)
            emitError("Failed to inspect SDK directories: ${t.message}")
        }
    }

    suspend fun installAllToolchains() {
        if (_state.value.isInstallingAll) return
        _state.update { it.copy(isInstallingAll = true, errorMessage = null) }
        IdeExecutionService.startOrUpdate(context, "Setting up Ubuntu PRoot & Flutter SDK...")
        try {
            withContext(Dispatchers.IO) {
                envConfig.ensureBaseDirectories()
                envConfig.ensureContainerSupportDirectories()
            }
            appendLog("=== Starting Ubuntu 24.04 ARM64 (proot) + Flutter Installer (ABI: ${envConfig.deviceAbi}) ===")

            if (!envConfig.isBootstrapInstalled()) {
                installBootstrap()
            } else {
                appendLog("[1/4] Termux Bootstrap & PRoot already installed.")
            }

            if (!envConfig.isUbuntuRootfsInstalled()) {
                installUbuntuRootfs()
            } else {
                appendLog("[2/4] Ubuntu 24.04 ARM64 Rootfs already installed.")
            }

            if (!envConfig.isDeveloperUserReady()) {
                installDeveloperUser()
            } else {
                appendLog("[3/4] Non-root user 'developer' already configured.")
            }

            if (!envConfig.isFlutterUbuntuInstalled()) {
                installFlutterUbuntuSdk()
            } else {
                appendLog("[4/4] Ubuntu Tools, Android SDK & Flutter already installed.")
            }

            runFlutterDoctorVerification()
        } catch (t: Throwable) {
            Log.e(TAG, "installAllToolchains unexpected error", t)
            appendLog("[FATAL ERROR] ${t.stackTraceToString()}")
            emitError("Installer error: ${t.message ?: t.javaClass.simpleName}")
        } finally {
            _state.update { it.copy(isInstallingAll = false) }
            IdeExecutionService.stop(context)
            refreshInstalledStatus()
        }
    }

    suspend fun installSingleComponent(componentId: SdkComponentId) {
        _state.update { it.copy(errorMessage = null) }
        IdeExecutionService.startOrUpdate(context, "Installing ${componentId.title}...")
        try {
            withContext(Dispatchers.IO) {
                envConfig.ensureBaseDirectories()
                envConfig.ensureContainerSupportDirectories()
            }
            when (componentId) {
                SdkComponentId.BOOTSTRAP -> installBootstrap()
                SdkComponentId.UBUNTU_ROOTFS -> installUbuntuRootfs()
                SdkComponentId.DEVELOPER_USER -> installDeveloperUser()
                SdkComponentId.FLUTTER_UBUNTU_SDK -> installFlutterUbuntuSdk()
            }
        } catch (t: Throwable) {
            Log.e(TAG, "installSingleComponent failed for ${componentId.name}", t)
            appendLog("[${componentId.title} ERROR] ${t.stackTraceToString()}")
            val msg = "${componentId.title} failed: ${t.message ?: t.javaClass.simpleName}"
            updateComponent(componentId, InstallPhase.FAILED, 0f, msg)
            emitError(msg)
        } finally {
            IdeExecutionService.stop(context)
            refreshInstalledStatus()
        }
    }

    private suspend fun installBootstrap() {
        val id = SdkComponentId.BOOTSTRAP
        val archiveFile = File(envConfig.tmpDir, "bootstrap-aarch64.zip")
        try {
            withContext(Dispatchers.IO) {
                archiveFile.parentFile?.mkdirs()
                envConfig.prefixDir.mkdirs()
            }

            val baseRootfsAlreadyExtracted = File(envConfig.prefixDir, "bin/bash").exists() &&
                File(envConfig.prefixDir, "var/lib/dpkg/status").exists()

            if (!baseRootfsAlreadyExtracted) {
                updateComponent(id, InstallPhase.DOWNLOADING, 0f, "Resolving latest Termux aarch64 bootstrap...")
                val bootstrapUrl = downloader.resolveTermuxBootstrapUrl().getOrThrow()
                appendLog("[Bootstrap] Fetching $bootstrapUrl")

                downloader.downloadFile(bootstrapUrl, archiveFile) { progress, msg ->
                    updateComponent(id, InstallPhase.DOWNLOADING, progress * 0.40f, msg)
                }.getOrThrow()

                updateComponent(id, InstallPhase.EXTRACTING, 0.40f, "Extracting Termux bootstrap & symlinks...")
                ArchiveExtractor.extractTermuxBootstrap(archiveFile, envConfig.prefixDir) { progress, msg ->
                    updateComponent(id, InstallPhase.EXTRACTING, 0.40f + progress * 0.25f, msg)
                }
                archiveFile.delete()
            } else {
                appendLog("[Bootstrap] Base Termux runtime already present; checking proot & tar...")
            }

            updateComponent(id, InstallPhase.CONFIGURING, 0.66f, "Patching Termux prefix & installing proot, tar, xz-utils...")
            withContext(Dispatchers.IO) {
                patchTermuxPrefixAndShebangs(File(envConfig.prefixDir, "etc"))
                patchTermuxPrefixAndShebangs(File(envConfig.prefixDir, "bin"))
                patchTermuxPrefixAndShebangs(File(envConfig.prefixDir, "libexec"))
                ensureExecutablesInTree(File(envConfig.prefixDir, "bin"))
                ensureExecutablesInTree(File(envConfig.prefixDir, "libexec"))
                envConfig.writeShellProfile()
            }

            ensureProotToolsInstalled { p, msg ->
                updateComponent(id, InstallPhase.CONFIGURING, 0.70f + p * 0.20f, msg)
            }

            // Optional fallback host ADB (non-fatal if offline/rate-limited; Ubuntu apt installs adb as primary)
            try {
                ensureHostAarch64Adb { p, msg ->
                    updateComponent(id, InstallPhase.CONFIGURING, 0.90f + p * 0.08f, msg)
                }
            } catch (t: Throwable) {
                Log.w(TAG, "Optional host ADB install skipped", t)
            }

            withContext(Dispatchers.IO) {
                ensureExecutablesInTree(File(envConfig.prefixDir, "bin"))
                ensureExecutablesInTree(File(envConfig.prefixDir, "libexec"))
                envConfig.writeShellProfile()
            }

            val prootBin = envConfig.resolveProotBinary()
                ?: throw IllegalStateException("proot binary failed to install into ${envConfig.prefixDir.absolutePath}/bin")

            val prootVer = processRunner.runCommand(
                command = listOf(prootBin.absolutePath, "--version"),
                baseEnv = envConfig.buildHostProotEnvironmentMap()
            ) { line -> appendLog("[proot] $line") }
            if (prootVer.exitCode != 0) {
                throw IllegalStateException("proot --version failed (exit ${prootVer.exitCode}): ${prootVer.output.trim()}")
            }

            updateComponent(id, InstallPhase.INSTALLED, 1f, "Termux bootstrap, proot, tar & xz-utils ready")
            appendLog("[Bootstrap] Step 1 complete. proot=${prootBin.absolutePath}")
        } catch (t: Throwable) {
            Log.e(TAG, "installBootstrap failed", t)
            appendLog("[Bootstrap ERROR] ${t.stackTraceToString()}")
            val msg = "Bootstrap failed: ${t.message ?: t.javaClass.simpleName}"
            updateComponent(id, InstallPhase.FAILED, 0f, msg)
            emitError(msg)
        }
    }

    private suspend fun installUbuntuRootfs() {
        val id = SdkComponentId.UBUNTU_ROOTFS
        val archiveFile = File(envConfig.tmpDir, "ubuntu-base-24.04-arm64.tar.gz")
        try {
            if (!envConfig.isBootstrapInstalled()) {
                appendLog("[Ubuntu Rootfs] Step 1 (Termux Bootstrap & PRoot) required first...")
                installBootstrap()
                if (!envConfig.isBootstrapInstalled()) {
                    throw IllegalStateException("Termux Bootstrap & PRoot must be installed first.")
                }
            }

            withContext(Dispatchers.IO) {
                archiveFile.parentFile?.mkdirs()
                if (envConfig.ubuntuRootDir.exists()) {
                    appendLog("[Ubuntu Rootfs] Cleaning ubuntu-fs directory for clean native tar extraction...")
                    envConfig.ubuntuRootDir.deleteRecursively()
                }
                envConfig.ubuntuRootDir.mkdirs()
            }

            updateComponent(id, InstallPhase.DOWNLOADING, 0.02f, "Resolving Ubuntu 24.04 ARM64 rootfs...")
            val rootfsUrl = downloader.resolveUbuntu24Arm64RootfsUrl().getOrThrow()
            appendLog("[Ubuntu Rootfs] Fetching $rootfsUrl")

            downloader.downloadFile(rootfsUrl, archiveFile) { progress, msg ->
                updateComponent(id, InstallPhase.DOWNLOADING, 0.02f + progress * 0.48f, msg)
            }.getOrThrow()

            updateComponent(id, InstallPhase.EXTRACTING, 0.50f, "Extracting Ubuntu 24.04 rootfs with native tar...")
            val tarBin = envConfig.resolveTarBinary()
                ?: throw IllegalStateException("Termux tar binary not found in ${envConfig.prefixDir.absolutePath}/bin")
            withContext(Dispatchers.IO) {
                makeExecutable(tarBin)
                File(envConfig.prefixDir, "bin/gzip").takeIf { it.exists() }?.let { makeExecutable(it) }
            }

            val gzipBin = File(envConfig.prefixDir, "bin/gzip")
            val tarCmd = buildList {
                add(tarBin.absolutePath)
                if (gzipBin.exists()) {
                    add("--use-compress-program=${gzipBin.absolutePath}")
                    add("-xf")
                } else {
                    add("-xzf")
                }
                add(archiveFile.absolutePath)
                add("-C")
                add(envConfig.ubuntuRootDir.absolutePath)
                add("--no-same-owner")
                add("--exclude=./dev/*")
                add("--exclude=dev/*")
            }
            appendLog("[tar] Extracting ${archiveFile.name} into ${envConfig.ubuntuRootDir.absolutePath}...")
            val tarRes = processRunner.runCommand(
                command = tarCmd,
                workingDir = envConfig.ubuntuRootDir,
                baseEnv = envConfig.buildHostProotEnvironmentMap()
            ) { line ->
                if (line.isNotBlank()) appendLog("[tar] $line")
            }
            archiveFile.delete()

            updateComponent(id, InstallPhase.CONFIGURING, 0.90f, "Verifying usr-merge symlinks & DNS config...")
            val hasDashOrSh = withContext(Dispatchers.IO) {
                File(envConfig.ubuntuRootDir, "usr/bin/dash").exists() ||
                    File(envConfig.ubuntuRootDir, "bin/sh").exists()
            }
            val hasGnuLinker = withContext(Dispatchers.IO) {
                File(envConfig.ubuntuRootDir, "usr/lib/aarch64-linux-gnu/ld-linux-aarch64.so.1").exists()
            }
            if (!hasDashOrSh || !hasGnuLinker) {
                val tail = tarRes.output.lineSequence().filter { it.isNotBlank() }.toList().takeLast(5).joinToString(" | ")
                throw IllegalStateException(
                    "Native tar extraction incomplete (exit ${tarRes.exitCode}, dash=$hasDashOrSh, ld-linux=$hasGnuLinker): $tail"
                )
            }

            withContext(Dispatchers.IO) {
                configureUbuntuSystemFiles()
            }

            val hasResolvedLinker = withContext(Dispatchers.IO) {
                File(envConfig.ubuntuRootDir, "lib/ld-linux-aarch64.so.1").exists() &&
                    File(envConfig.ubuntuRootDir, "bin/sh").exists()
            }
            if (!hasResolvedLinker) {
                throw IllegalStateException("Ubuntu usr-merge links missing (/bin/sh or /lib/ld-linux-aarch64.so.1)")
            }

            val probe = processRunner.runProotShell(
                script = "unset LD_LIBRARY_PATH; export PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin; grep PRETTY_NAME /etc/os-release || uname -m",
                containerWorkingDir = "/",
                asRoot = true,
                useEnvWrapper = false,
                shellBin = "/usr/bin/dash"
            ) { line -> appendLog("[ubuntu] $line") }
            if (probe.exitCode != 0) {
                throw IllegalStateException("PRoot Ubuntu verification failed (exit ${probe.exitCode}): ${probe.output.trim()}")
            }

            updateComponent(id, InstallPhase.INSTALLED, 1f, "Ubuntu 24.04 ARM64 rootfs ready", "24.04 LTS")
            appendLog("[Ubuntu Rootfs] Step 2 complete: ${probe.output.trim()}")
        } catch (t: Throwable) {
            Log.e(TAG, "installUbuntuRootfs failed", t)
            appendLog("[Ubuntu Rootfs ERROR] ${t.stackTraceToString()}")
            val msg = "Ubuntu Rootfs failed: ${t.message ?: t.javaClass.simpleName}"
            updateComponent(id, InstallPhase.FAILED, 0f, msg)
            emitError(msg)
        }
    }

    private suspend fun installDeveloperUser() {
        val id = SdkComponentId.DEVELOPER_USER
        try {
            withContext(Dispatchers.IO) {
                if (envConfig.ubuntuRootDir.exists()) {
                    configureUbuntuSystemFiles()
                }
            }
            if (!envConfig.isUbuntuRootfsInstalled()) {
                appendLog("[Developer User] Step 2 (Ubuntu 24.04 Rootfs) required first...")
                installUbuntuRootfs()
                if (!envConfig.isUbuntuRootfsInstalled()) {
                    throw IllegalStateException("Ubuntu 24.04 Rootfs must be installed first.")
                }
            }

            updateComponent(id, InstallPhase.CONFIGURING, 0.15f, "Creating non-root user 'developer' (uid 1000)...")
            withContext(Dispatchers.IO) {
                configureUbuntuSystemFiles()
            }

            val setupUserScript = """
                unset LD_LIBRARY_PATH PREFIX TERMUX_PREFIX PROOT_TMP_DIR PROOT_NO_SECCOMP
                export PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin
                export HOME=/root
                set -e
                if ! id -u developer >/dev/null 2>&1; then
                  if getent passwd 1000 >/dev/null 2>&1; then
                    OLD_USER=${'$'}(getent passwd 1000 | cut -d: -f1)
                    usermod -l developer -d /home/developer -m "${'$'}OLD_USER" 2>/dev/null || useradd -m -d /home/developer -s /bin/bash -o -u 1000 -g 1000 developer
                    if getent group 1000 >/dev/null 2>&1; then
                      OLD_GRP=${'$'}(getent group 1000 | cut -d: -f1)
                      groupmod -n developer "${'$'}OLD_GRP" 2>/dev/null || true
                    fi
                  else
                    groupadd -g 1000 developer 2>/dev/null || true
                    useradd -m -d /home/developer -s /bin/bash -u 1000 -g 1000 developer
                  fi
                fi
                if command -v usermod >/dev/null 2>&1; then
                  usermod -s /bin/bash developer 2>/dev/null || true
                fi
                mkdir -p /home/developer/projects /home/developer/android-sdk /home/developer/.pub-cache /home/developer/.android /home/developer/.gradle
                chown -R 1000:1000 /home/developer
                chmod 0755 /home/developer
                chmod 1777 /tmp /var/tmp /dev/shm 2>/dev/null || true
            """.trimIndent()

            val createRes = processRunner.runProotShell(
                script = setupUserScript,
                containerWorkingDir = "/",
                asRoot = true,
                useEnvWrapper = false,
                shellBin = "/usr/bin/dash"
            ) { line -> appendLog("[useradd] $line") }
            if (createRes.exitCode != 0) {
                throw IllegalStateException("Failed creating user developer (exit ${createRes.exitCode}): ${createRes.output.trim()}")
            }

            updateComponent(id, InstallPhase.CONFIGURING, 0.70f, "Writing /home/developer/.bashrc & environment...")
            withContext(Dispatchers.IO) {
                envConfig.writeUbuntuDeveloperProfile()
                envConfig.writeShellProfile()
            }

            processRunner.runProotCommand(
                guestCommand = listOf("/usr/bin/dash", "-c", "chown -R 1000:1000 /home/developer"),
                containerWorkingDir = "/",
                asRoot = true,
                useEnvWrapper = false
            )

            val whoamiRes = processRunner.runProotShell(
                script = "whoami && id",
                containerWorkingDir = EnvironmentConfig.CONTAINER_DEV_HOME,
                asRoot = false
            ) { line -> appendLog("[developer] $line") }

            if (whoamiRes.exitCode != 0 || !whoamiRes.output.contains("developer")) {
                throw IllegalStateException("Non-root developer verification failed (exit ${whoamiRes.exitCode}): ${whoamiRes.output.trim()}")
            }

            updateComponent(id, InstallPhase.INSTALLED, 1f, "Non-root user 'developer' ready", "uid 1000")
            appendLog("[Developer User] Step 3 complete: ${whoamiRes.output.trim()}")
        } catch (t: Throwable) {
            Log.e(TAG, "installDeveloperUser failed", t)
            appendLog("[Developer User ERROR] ${t.stackTraceToString()}")
            val msg = "Developer user setup failed: ${t.message ?: t.javaClass.simpleName}"
            updateComponent(id, InstallPhase.FAILED, 0f, msg)
            emitError(msg)
        }
    }

    private suspend fun installFlutterUbuntuSdk() {
        val id = SdkComponentId.FLUTTER_UBUNTU_SDK
        val cmdlineArchive = File(envConfig.tmpDir, "cmdline-tools-linux.zip")
        try {
            if (!envConfig.isDeveloperUserReady()) {
                appendLog("[Ubuntu Flutter SDK] Step 3 (Developer User) required first...")
                installDeveloperUser()
                if (!envConfig.isDeveloperUserReady()) {
                    throw IllegalStateException("Ubuntu rootfs & user 'developer' must be ready first.")
                }
            }

            withContext(Dispatchers.IO) {
                configureUbuntuSystemFiles()
            }

            // 1. Install native Ubuntu packages via apt inside PRoot (as root)
            updateComponent(id, InstallPhase.DOWNLOADING, 0.05f, "Running apt update inside Ubuntu 24.04...")
            appendLog("[Ubuntu APT] Installing git, curl, unzip, xz-utils, zip, libglu1-mesa, openjdk-17-jdk, adb, ca-certificates...")
            val aptScript = """
                unset LD_LIBRARY_PATH PREFIX TERMUX_PREFIX PROOT_TMP_DIR PROOT_NO_SECCOMP
                export PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin
                export HOME=/root
                export TMPDIR=/tmp
                export DEBIAN_FRONTEND=noninteractive
                set -e
                apt-get update
                apt-get install -y --no-install-recommends \
                  git curl unzip xz-utils zip libglu1-mesa openjdk-17-jdk adb ca-certificates
                apt-get install -y --no-install-recommends aapt2 >/dev/null 2>&1 || true
                update-ca-certificates >/dev/null 2>&1 || true
                apt-get clean
            """.trimIndent()
            val aptRes = processRunner.runProotShell(
                script = aptScript,
                containerWorkingDir = "/",
                asRoot = true,
                useEnvWrapper = false,
                shellBin = "/usr/bin/dash"
            ) { line ->
                appendLog("[apt] $line")
            }
            if (aptRes.exitCode != 0) {
                val tail = aptRes.output.lineSequence().filter { it.isNotBlank() }.toList().takeLast(5).joinToString(" | ")
                throw IllegalStateException("Ubuntu apt install failed (exit ${aptRes.exitCode}): $tail")
            }

            // 2. Download & unpack Android cmdline-tools into /home/developer/android-sdk/cmdline-tools/latest
            val latestDir = File(envConfig.ubuntuAndroidSdkHostDir, "cmdline-tools/latest")
            if (!File(latestDir, "bin/sdkmanager").exists()) {
                updateComponent(id, InstallPhase.DOWNLOADING, 0.35f, "Downloading Android cmdline-tools...")
                appendLog("[Android SDK] Fetching ${SdkDownloader.ANDROID_CMDLINE_TOOLS_URL}")
                downloader.downloadFile(SdkDownloader.ANDROID_CMDLINE_TOOLS_URL, cmdlineArchive) { progress, msg ->
                    updateComponent(id, InstallPhase.DOWNLOADING, 0.35f + progress * 0.15f, msg)
                }.getOrThrow()

                withContext(Dispatchers.IO) { latestDir.mkdirs() }
                updateComponent(id, InstallPhase.EXTRACTING, 0.50f, "Extracting Android cmdline-tools...")
                ArchiveExtractor.extractZip(cmdlineArchive, latestDir, stripTopLevelDir = "cmdline-tools") { progress, msg ->
                    updateComponent(id, InstallPhase.EXTRACTING, 0.50f + progress * 0.08f, msg)
                }
                cmdlineArchive.delete()
            } else {
                appendLog("[Android SDK] cmdline-tools already extracted.")
            }

            withContext(Dispatchers.IO) {
                ensureExecutablesInTree(File(latestDir, "bin"))
            }
            processRunner.runProotCommand(
                guestCommand = listOf("/usr/bin/dash", "-c", "chown -R 1000:1000 ${EnvironmentConfig.CONTAINER_ANDROID_HOME}"),
                containerWorkingDir = "/",
                asRoot = true,
                useEnvWrapper = false
            )

            // 3. Accept licenses and install Android SDK 34 components inside PRoot as developer
            updateComponent(id, InstallPhase.CONFIGURING, 0.60f, "Installing platform-tools, android-34 & build-tools;34.0.0...")
            val sdkManagerBin = "${EnvironmentConfig.CONTAINER_ANDROID_HOME}/cmdline-tools/latest/bin/sdkmanager"
            val sdkInstallScript = """
                set -e
                yes | "$sdkManagerBin" --sdk_root="${EnvironmentConfig.CONTAINER_ANDROID_HOME}" --licenses >/dev/null 2>&1 || true
                "$sdkManagerBin" --sdk_root="${EnvironmentConfig.CONTAINER_ANDROID_HOME}" \
                  "platform-tools" "platforms;android-34" "build-tools;34.0.0"
                if [ -x /usr/bin/adb ]; then
                  mkdir -p "${EnvironmentConfig.CONTAINER_ANDROID_HOME}/platform-tools"
                  ln -sf /usr/bin/adb "${EnvironmentConfig.CONTAINER_ANDROID_HOME}/platform-tools/adb"
                fi
                if [ -x /usr/bin/aapt2 ]; then
                  mkdir -p /home/developer/.gradle
                  touch /home/developer/.gradle/gradle.properties
                  grep -v '^android.aapt2FromMavenOverride=' /home/developer/.gradle/gradle.properties > /home/developer/.gradle/gradle.properties.tmp || true
                  mv /home/developer/.gradle/gradle.properties.tmp /home/developer/.gradle/gradle.properties
                  echo "android.aapt2FromMavenOverride=/usr/bin/aapt2" >> /home/developer/.gradle/gradle.properties
                fi
            """.trimIndent()
            val sdkRes = processRunner.runProotShell(
                script = sdkInstallScript,
                asRoot = false
            ) { line -> appendLog("[sdkmanager] $line") }
            if (sdkRes.exitCode != 0 || !File(envConfig.ubuntuAndroidSdkHostDir, "platforms/android-34").exists()) {
                val tail = sdkRes.output.lineSequence().filter { it.isNotBlank() }.toList().takeLast(5).joinToString(" | ")
                throw IllegalStateException("sdkmanager failed (exit ${sdkRes.exitCode}): $tail")
            }

            // 4. Clone official Flutter stable repository inside /home/developer/flutter as developer
            updateComponent(id, InstallPhase.DOWNLOADING, 0.78f, "Cloning official Flutter stable SDK...")
            val flutterScript = """
                set -e
                if [ ! -d "${EnvironmentConfig.CONTAINER_FLUTTER_ROOT}/.git" ] || [ ! -x "${EnvironmentConfig.CONTAINER_FLUTTER_ROOT}/bin/flutter" ]; then
                  rm -rf "${EnvironmentConfig.CONTAINER_FLUTTER_ROOT}"
                  git clone https://github.com/flutter/flutter.git -b stable "${EnvironmentConfig.CONTAINER_FLUTTER_ROOT}"
                fi
                git config --global --add safe.directory "${EnvironmentConfig.CONTAINER_FLUTTER_ROOT}" || true
                "${EnvironmentConfig.CONTAINER_FLUTTER_ROOT}/bin/flutter" config --no-analytics --android-sdk "${EnvironmentConfig.CONTAINER_ANDROID_HOME}"
            """.trimIndent()
            var cloneRes = processRunner.runProotShell(
                script = flutterScript,
                asRoot = false
            ) { line -> appendLog("[flutter] $line") }

            if (cloneRes.exitCode != 0) {
                appendLog("[Flutter SDK] Full clone failed; retrying shallow stable clone...")
                val shallowScript = """
                    set -e
                    rm -rf "${EnvironmentConfig.CONTAINER_FLUTTER_ROOT}"
                    git clone --depth 1 -b stable https://github.com/flutter/flutter.git "${EnvironmentConfig.CONTAINER_FLUTTER_ROOT}"
                    git config --global --add safe.directory "${EnvironmentConfig.CONTAINER_FLUTTER_ROOT}" || true
                    "${EnvironmentConfig.CONTAINER_FLUTTER_ROOT}/bin/flutter" config --no-analytics --android-sdk "${EnvironmentConfig.CONTAINER_ANDROID_HOME}"
                """.trimIndent()
                cloneRes = processRunner.runProotShell(
                    script = shallowScript,
                    asRoot = false
                ) { line -> appendLog("[flutter] $line") }
            }
            if (cloneRes.exitCode != 0 || !File(envConfig.ubuntuFlutterHostDir, "bin/flutter").exists()) {
                val tail = cloneRes.output.lineSequence().filter { it.isNotBlank() }.toList().takeLast(5).joinToString(" | ")
                throw IllegalStateException("Flutter clone/config failed (exit ${cloneRes.exitCode}): $tail")
            }

            // 5. Run flutter --version inside PRoot (and auto-repair Dart cache if upstream zip fails)
            updateComponent(id, InstallPhase.CONFIGURING, 0.92f, "Warming Dart SDK cache & verifying flutter --version...")
            withContext(Dispatchers.IO) {
                envConfig.writeUbuntuDeveloperProfile()
                envConfig.writeShellProfile()
            }

            var verRes = processRunner.runProotCommand(
                guestCommand = listOf("${EnvironmentConfig.CONTAINER_FLUTTER_ROOT}/bin/flutter", "--version"),
                asRoot = false
            ) { line -> appendLog("[flutter] $line") }

            if (verRes.exitCode != 0 && (dartCacheManager.isCorruptZipErrorOutput(verRes.output) || envConfig.resolveDartBinary() == null)) {
                appendLog("[Flutter SDK] Repairing ARM64 Dart SDK cache...")
                dartCacheManager.ensureValidDartCache(forceRepair = true) { line -> appendLog(line) }
                processRunner.runProotCommand(
                    guestCommand = listOf("/usr/bin/dash", "-c", "chown -R 1000:1000 ${EnvironmentConfig.CONTAINER_FLUTTER_ROOT}"),
                    containerWorkingDir = "/",
                    asRoot = true,
                    useEnvWrapper = false
                )
                verRes = processRunner.runProotCommand(
                    guestCommand = listOf("${EnvironmentConfig.CONTAINER_FLUTTER_ROOT}/bin/flutter", "--version"),
                    asRoot = false
                ) { line -> appendLog("[flutter] $line") }
            }

            if (verRes.exitCode != 0) {
                appendLog("[Flutter SDK] Note: flutter --version exited ${verRes.exitCode}; doctor will report details.")
            }

            val versionSummary = verRes.output.lineSequence()
                .firstOrNull { it.contains("Flutter", ignoreCase = true) }
                ?.trim()
                ?: "stable"
            updateComponent(id, InstallPhase.INSTALLED, 1f, "Ubuntu ARM64 Flutter & Android SDK ready", versionSummary)
            appendLog("[Flutter SDK] Step 4 complete.")
        } catch (t: Throwable) {
            Log.e(TAG, "installFlutterUbuntuSdk failed", t)
            appendLog("[Ubuntu Flutter SDK ERROR] ${t.stackTraceToString()}")
            val msg = "Ubuntu Flutter SDK failed: ${t.message ?: t.javaClass.simpleName}"
            updateComponent(id, InstallPhase.FAILED, 0f, msg)
            emitError(msg)
        }
    }

    suspend fun runFlutterDoctorVerification() {
        _state.update { it.copy(isVerifyingDoctor = true) }
        appendLog("=== Running Ubuntu PRoot (developer) Diagnostics & flutter doctor ===")
        try {
            withContext(Dispatchers.IO) {
                envConfig.writeShellProfile()
                if (envConfig.isUbuntuRootfsInstalled()) {
                    configureUbuntuSystemFiles()
                }
            }
            val checks = mutableListOf<DoctorCheckResult>()

            val bootstrapOk = envConfig.isBootstrapInstalled()
            val prootVer = if (bootstrapOk) {
                processRunner.runCommand(
                    command = listOf(envConfig.resolveProotBinary()!!.absolutePath, "--version"),
                    baseEnv = envConfig.buildHostProotEnvironmentMap()
                ) { line -> appendLog("[proot] $line") }
            } else null

            checks += DoctorCheckResult(
                label = "Termux Bootstrap & PRoot",
                passed = bootstrapOk && prootVer?.exitCode == 0,
                detail = if (bootstrapOk && prootVer?.exitCode == 0) {
                    prootVer.output.lineSequence().firstOrNull { it.isNotBlank() }?.trim() ?: "proot ready"
                } else {
                    "proot or tar missing in ${envConfig.prefixDir.absolutePath}/bin"
                }
            )

            val devReady = envConfig.isDeveloperUserReady()
            val whoamiRes = if (devReady) {
                processRunner.runProotCommand(
                    guestCommand = listOf("/bin/bash", "-lc", "whoami && grep PRETTY_NAME /etc/os-release"),
                    asRoot = false
                ) { line -> appendLog("[ubuntu] $line") }
            } else null

            val ubuntuPassed = devReady && whoamiRes?.exitCode == 0 && whoamiRes.output.contains("developer")
            checks += DoctorCheckResult(
                label = "Ubuntu 24.04 & User 'developer'",
                passed = ubuntuPassed,
                detail = when {
                    ubuntuPassed -> whoamiRes?.output?.lineSequence()?.filter { it.isNotBlank() }?.joinToString(" • ") ?: "developer @ Ubuntu 24.04"
                    !envConfig.isUbuntuRootfsInstalled() -> "Ubuntu 24.04 rootfs not installed"
                    !devReady -> "User 'developer' not created yet"
                    else -> "PRoot developer check failed (exit ${whoamiRes?.exitCode})"
                }
            )

            val toolsReady = envConfig.isUbuntuToolsAndAndroidSdkInstalled()
            val javaAndAdbRes = if (devReady) {
                processRunner.runProotShell(
                    script = "java -version 2>&1 | head -n 1 && adb version 2>&1 | head -n 1 && git --version",
                    asRoot = false
                ) { line -> appendLog("[tools] $line") }
            } else null

            checks += DoctorCheckResult(
                label = "OpenJDK 17, Git, ADB & Android SDK 34",
                passed = toolsReady && javaAndAdbRes?.exitCode == 0,
                detail = if (toolsReady && javaAndAdbRes?.exitCode == 0) {
                    javaAndAdbRes.output.lineSequence().filter { it.isNotBlank() }.joinToString(" | ")
                } else {
                    "Install 'Ubuntu Tools, Android SDK & Flutter' in Setup"
                }
            )

            val flutterReady = envConfig.isFlutterUbuntuInstalled()
            if (flutterReady) {
                processRunner.ensureFlutterGitRepository { line -> appendLog(line) }
                var versionRes = terminalSessionManager?.executeProotCommand(
                    displayCommand = "flutter --version",
                    guestCommand = listOf("${EnvironmentConfig.CONTAINER_FLUTTER_ROOT}/bin/flutter", "--version")
                ) { line -> appendLog("[flutter] $line") }
                    ?: processRunner.runProotCommand(
                        guestCommand = listOf("${EnvironmentConfig.CONTAINER_FLUTTER_ROOT}/bin/flutter", "--version")
                    ) { line -> appendLog("[flutter] $line") }

                if (versionRes.exitCode != 0 && dartCacheManager.isCorruptZipErrorOutput(versionRes.output)) {
                    appendLog("[Doctor] Repairing corrupted Dart SDK cache...")
                    dartCacheManager.ensureValidDartCache(forceRepair = true) { line -> appendLog(line) }
                    processRunner.runProotCommand(
                        guestCommand = listOf("/usr/bin/dash", "-c", "chown -R 1000:1000 ${EnvironmentConfig.CONTAINER_FLUTTER_ROOT}"),
                        containerWorkingDir = "/",
                        asRoot = true,
                        useEnvWrapper = false
                    )
                    versionRes = terminalSessionManager?.executeProotCommand(
                        displayCommand = "flutter --version",
                        guestCommand = listOf("${EnvironmentConfig.CONTAINER_FLUTTER_ROOT}/bin/flutter", "--version")
                    ) { line -> appendLog("[flutter] $line") }
                        ?: processRunner.runProotCommand(
                            guestCommand = listOf("${EnvironmentConfig.CONTAINER_FLUTTER_ROOT}/bin/flutter", "--version")
                        ) { line -> appendLog("[flutter] $line") }
                }

                val doctorRes = terminalSessionManager?.executeProotCommand(
                    displayCommand = "flutter doctor -v",
                    guestCommand = listOf("${EnvironmentConfig.CONTAINER_FLUTTER_ROOT}/bin/flutter", "doctor", "-v")
                ) { line -> appendLog("[doctor] $line") }
                    ?: processRunner.runProotCommand(
                        guestCommand = listOf("${EnvironmentConfig.CONTAINER_FLUTTER_ROOT}/bin/flutter", "doctor", "-v")
                    ) { line -> appendLog("[doctor] $line") }

                val passed = versionRes.exitCode == 0
                val summary = versionRes.output.lineSequence()
                    .firstOrNull { it.contains("Flutter", ignoreCase = true) }
                    ?.trim()
                checks += DoctorCheckResult(
                    label = "Flutter SDK (Ubuntu PRoot)",
                    passed = passed,
                    detail = if (passed) {
                        summary ?: "flutter --version passed (doctor exit ${doctorRes.exitCode})"
                    } else {
                        "flutter --version failed (exit ${versionRes.exitCode})"
                    }
                )
            } else {
                checks += DoctorCheckResult(
                    label = "Flutter SDK (Ubuntu PRoot)",
                    passed = false,
                    detail = "Flutter SDK not cloned into /home/developer/flutter"
                )
            }

            _state.update { it.copy(doctorChecks = checks, allCoreReady = checks.all { c -> c.passed }) }
        } catch (t: Throwable) {
            Log.e(TAG, "runFlutterDoctorVerification failed", t)
            appendLog("[Doctor ERROR] ${t.stackTraceToString()}")
            emitError("flutter doctor verification failed: ${t.message ?: t.javaClass.simpleName}")
        } finally {
            _state.update { it.copy(isVerifyingDoctor = false) }
        }
    }

    private suspend fun ensureProotToolsInstalled(
        onProgress: (Float, String) -> Unit
    ) {
        val prootBin = envConfig.resolveProotBinary()
        val tarBin = envConfig.resolveTarBinary()
        if (prootBin != null && tarBin != null) {
            makeExecutable(prootBin)
            makeExecutable(tarBin)
            val probe = processRunner.runCommand(
                command = listOf(prootBin.absolutePath, "--version"),
                baseEnv = envConfig.buildHostProotEnvironmentMap()
            )
            val tarProbe = processRunner.runCommand(
                command = listOf(tarBin.absolutePath, "--version"),
                baseEnv = envConfig.buildHostProotEnvironmentMap()
            )
            if (probe.exitCode == 0 && tarProbe.exitCode == 0) {
                appendLog("[PRoot] Verified existing proot & tar.")
                return
            }
        }

        appendLog("[PRoot] Installing proot, tar, gzip & xz-utils from Termux main repository...")
        val res = aptInstaller.installPackages(
            packageNames = listOf("proot", "tar", "xz-utils", "gzip"),
            useGlibcRepo = false,
            forceReinstallDeps = false,
            onLog = { line -> appendLog(line) },
            onProgress = onProgress
        )
        if (res.isFailure) {
            throw res.exceptionOrNull() ?: IllegalStateException("Failed to install proot, tar, gzip & xz-utils")
        }

        withContext(Dispatchers.IO) {
            patchTermuxPrefixAndShebangs(File(envConfig.prefixDir, "bin"))
            patchTermuxPrefixAndShebangs(File(envConfig.prefixDir, "libexec"))
            ensureExecutablesInTree(File(envConfig.prefixDir, "bin"))
        }

        val installedProot = envConfig.resolveProotBinary()
            ?: throw IllegalStateException("proot missing after Termux package installation")
        var probe = processRunner.runCommand(
            command = listOf(installedProot.absolutePath, "--version"),
            baseEnv = envConfig.buildHostProotEnvironmentMap()
        ) { line -> appendLog("[proot] $line") }

        if (probe.exitCode != 0) {
            appendLog("[PRoot] proot --version exited ${probe.exitCode}; forcing full dependency reinstall...")
            aptInstaller.installPackages(
                packageNames = listOf("proot", "tar", "xz-utils", "gzip"),
                useGlibcRepo = false,
                forceReinstallDeps = true,
                onLog = { line -> appendLog(line) },
                onProgress = onProgress
            ).getOrThrow()
            withContext(Dispatchers.IO) {
                ensureExecutablesInTree(File(envConfig.prefixDir, "bin"))
            }
            probe = processRunner.runCommand(
                command = listOf(installedProot.absolutePath, "--version"),
                baseEnv = envConfig.buildHostProotEnvironmentMap()
            ) { line -> appendLog("[proot] $line") }
            if (probe.exitCode != 0) {
                throw IllegalStateException("proot --version failed (exit ${probe.exitCode}): ${probe.output.trim()}")
            }
        }
    }

    private fun configureUbuntuSystemFiles() {
        envConfig.ensureContainerSupportDirectories()
        val root = envConfig.ubuntuRootDir

        // Ensure usr-merge symlinks (/bin -> usr/bin, /lib -> usr/lib, /sbin -> usr/sbin) exist
        listOf("bin" to "usr/bin", "lib" to "usr/lib", "sbin" to "usr/sbin").forEach { (linkName, targetRel) ->
            val linkFile = File(root, linkName)
            val targetDir = File(root, targetRel)
            if (targetDir.exists()) {
                val stat = try {
                    Os.lstat(linkFile.absolutePath)
                } catch (_: Throwable) {
                    null
                }
                if (stat == null) {
                    try {
                        Os.symlink(targetRel, linkFile.absolutePath)
                    } catch (_: Throwable) {
                    }
                } else if (android.system.OsConstants.S_ISDIR(stat.st_mode) && linkFile.listFiles().isNullOrEmpty()) {
                    try {
                        linkFile.delete()
                        Os.symlink(targetRel, linkFile.absolutePath)
                    } catch (_: Throwable) {
                    }
                }
            }
        }

        // Ensure dynamic linker /lib/ld-linux-aarch64.so.1 resolves cleanly
        val usrLib = File(root, "usr/lib")
        val gnuLinker = File(usrLib, "aarch64-linux-gnu/ld-linux-aarch64.so.1")
        val topUsrLinker = File(usrLib, "ld-linux-aarch64.so.1")
        if (gnuLinker.exists()) {
            makeExecutable(gnuLinker)
            val linkerExists = try {
                Os.lstat(topUsrLinker.absolutePath)
                true
            } catch (_: Throwable) {
                false
            }
            if (!linkerExists) {
                try {
                    Os.symlink("aarch64-linux-gnu/ld-linux-aarch64.so.1", topUsrLinker.absolutePath)
                } catch (_: Throwable) {
                }
            }
        }

        // Ensure usr/bin/sh symlink points to dash (Ubuntu 24.04 uses dash for /bin/sh)
        val usrBinDir = File(root, "usr/bin")
        val dashBin = File(usrBinDir, "dash")
        val usrBinSh = File(usrBinDir, "sh")
        if (dashBin.exists()) {
            makeExecutable(dashBin)
            try {
                Os.remove(usrBinSh.absolutePath)
            } catch (_: Throwable) {
                if (usrBinSh.exists()) usrBinSh.delete()
            }
            try {
                Os.symlink("dash", usrBinSh.absolutePath)
            } catch (_: Throwable) {
                try {
                    dashBin.copyTo(usrBinSh, overwrite = true)
                    makeExecutable(usrBinSh)
                } catch (_: Throwable) {
                }
            }
        }

        // Ensure essential base executables inside ubuntu-fs/usr/bin have +x permissions
        listOf("sh", "bash", "dash", "env", "chmod", "chown", "mkdir", "id", "useradd", "usermod", "groupadd").forEach { tool ->
            val f = File(root, "usr/bin/$tool")
            if (f.exists()) makeExecutable(f)
        }

        val etcDir = File(root, "etc").apply { mkdirs() }

        // Remove dangling /etc/resolv.conf symlink if present before writing real DNS servers
        val resolvConf = File(etcDir, "resolv.conf")
        try {
            Os.remove(resolvConf.absolutePath)
        } catch (_: Throwable) {
            if (resolvConf.exists()) resolvConf.delete()
        }
        resolvConf.writeText(
            """
            nameserver 8.8.8.8
            nameserver 1.1.1.1
            """.trimIndent() + "\n"
        )

        val hostsFile = File(etcDir, "hosts")
        try {
            Os.remove(hostsFile.absolutePath)
        } catch (_: Throwable) {
        }
        hostsFile.writeText(
            """
            127.0.0.1 localhost
            ::1 localhost ip6-localhost ip6-loopback
            """.trimIndent() + "\n"
        )

        val aptConfDir = File(etcDir, "apt/apt.conf.d").apply { mkdirs() }
        File(aptConfDir, "99flutterstudio").writeText(
            """
            APT::Sandbox::User "root";
            Acquire::Retries "3";
            """.trimIndent() + "\n"
        )

        listOf(
            envConfig.ubuntuTmpDir,
            envConfig.ubuntuDevShmDir,
            File(root, "var/tmp")
        ).forEach { dir ->
            dir.mkdirs()
            try {
                Os.chmod(dir.absolutePath, 0b111_111_111)
            } catch (_: Throwable) {
            }
        }
    }

    private suspend fun ensureHostAarch64Adb(
        onProgress: (Float, String) -> Unit
    ) {
        val prefixAdb = File(envConfig.prefixDir, "bin/adb")
        if (prefixAdb.exists()) {
            makeExecutable(prefixAdb)
            val probe = processRunner.runCommand(listOf(prefixAdb.absolutePath, "version"))
            if (probe.exitCode == 0) {
                appendLog("[ADB] Verified host ARM64 adb: ${prefixAdb.absolutePath}")
                return
            }
        }

        onProgress(0.1f, "Resolving host ARM64 ADB fallback...")
        val toolsUrl = downloader.resolveAarch64AndroidToolsUrl().getOrNull() ?: return
        val lower = toolsUrl.lowercase()
        val ext = when {
            lower.endsWith(".tar.xz") -> ".tar.xz"
            lower.endsWith(".tar.gz") -> ".tar.gz"
            else -> ".zip"
        }
        val archive = File(envConfig.tmpDir, "android-tools-arm64$ext")
        val staging = File(envConfig.tmpDir, "android-tools-arm64-unpack")
        withContext(Dispatchers.IO) {
            staging.deleteRecursively()
            staging.mkdirs()
            archive.parentFile?.mkdirs()
        }

        val dlRes = downloader.downloadFile(toolsUrl, archive) { p, msg ->
            onProgress(0.1f + p * 0.6f, msg)
        }
        if (dlRes.isFailure) return

        onProgress(0.75f, "Extracting host ARM64 adb...")
        when {
            ext == ".zip" -> ArchiveExtractor.extractZip(archive, staging) { _, _ -> }
            ext == ".tar.xz" -> ArchiveExtractor.extractTarArchive(archive, staging, isXz = true) { _, _ -> }
            else -> ArchiveExtractor.extractTarArchive(archive, staging, isXz = false) { _, _ -> }
        }

        withContext(Dispatchers.IO) {
            val binDir = File(envConfig.prefixDir, "bin").apply { mkdirs() }
            staging.walkTopDown()
                .filter { it.isFile && (it.name == "adb" || it.name == "aapt2") }
                .forEach { binary ->
                    val dest = File(binDir, binary.name)
                    binary.copyTo(dest, overwrite = true)
                    makeExecutable(dest)
                }
            archive.delete()
            staging.deleteRecursively()
        }
        onProgress(1f, "Host ARM64 adb ready")
    }

    private fun patchTermuxPrefixAndShebangs(rootDir: File) {
        if (!rootDir.exists() || !rootDir.isDirectory) return
        val prefixPath = envConfig.prefixDir.absolutePath
        val homePath = envConfig.homeDir.absolutePath
        val envBinPath = "$prefixPath/bin/env"
        val shBinPath = if (File(prefixPath, "bin/sh").exists()) "$prefixPath/bin/sh" else "/system/bin/sh"
        val bashBinPath = if (File(prefixPath, "bin/bash").exists()) "$prefixPath/bin/bash" else shBinPath

        rootDir.walkTopDown()
            .filter { it.isFile && it.length() in 1L..(512L * 1024L) }
            .forEach { file ->
                try {
                    val head = ByteArray(minOf(file.length().toInt(), 512))
                    file.inputStream().use { it.read(head) }
                    val isElf = head.size >= 4 &&
                        head[0] == 0x7f.toByte() &&
                        head[1] == 'E'.code.toByte() &&
                        head[2] == 'L'.code.toByte() &&
                        head[3] == 'F'.code.toByte()
                    if (isElf || head.any { it == 0.toByte() }) return@forEach

                    val original = file.readText()
                    var patched = original
                        .replace("/data/data/com.termux/files/usr", prefixPath)
                        .replace("/data/data/com.termux/files/home", homePath)

                    if (patched.startsWith("#!/usr/bin/env ")) {
                        patched = patched.replaceFirst("#!/usr/bin/env ", "#!$envBinPath ")
                    } else if (patched.startsWith("#!/bin/bash")) {
                        patched = patched.replaceFirst("#!/bin/bash", "#!$bashBinPath")
                    } else if (patched.startsWith("#!/bin/sh")) {
                        patched = patched.replaceFirst("#!/bin/sh", "#!$shBinPath")
                    }

                    if (patched != original) {
                        file.writeText(patched)
                        if (original.startsWith("#!")) {
                            makeExecutable(file)
                        }
                    }
                } catch (_: Throwable) {
                }
            }
    }

    private fun ensureExecutablesInTree(dir: File) {
        if (!dir.exists() || !dir.isDirectory) return
        dir.walkTopDown().forEach { file ->
            if (file.isFile) {
                makeExecutable(file)
            }
        }
    }

    private fun makeExecutable(file: File) {
        try {
            Os.chmod(file.absolutePath, 0b111_101_101)
        } catch (_: Throwable) {
            file.setExecutable(true, false)
        }
    }

    private fun updateComponent(
        id: SdkComponentId,
        phase: InstallPhase,
        progress: Float,
        detail: String,
        versionLabel: String? = null
    ) {
        _state.update { current ->
            val map = current.components.toMutableMap()
            val prev = map[id] ?: SdkComponentState(id)
            map[id] = prev.copy(
                phase = phase,
                progress = progress.coerceIn(0f, 1f),
                statusDetail = detail,
                versionLabel = versionLabel ?: prev.versionLabel
            )
            current.copy(components = map)
        }
    }

    private fun emitError(message: String) {
        _state.update { it.copy(errorMessage = message) }
    }

    private fun appendLog(line: String) {
        _state.update { current ->
            val next = (current.logs + line).takeLast(300)
            current.copy(logs = next)
        }
    }

    companion object {
        private const val TAG = "SdkManagerRepository"
    }
}
