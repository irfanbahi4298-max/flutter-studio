package com.example.sdk

enum class SdkComponentId(
    val title: String,
    val description: String,
    val estimatedSize: String
) {
    BOOTSTRAP(
        title = "Termux Bootstrap & PRoot",
        description = "Termux aarch64 runtime, proot, tar, xz-utils & host ADB",
        estimatedSize = "~45 MB"
    ),
    UBUNTU_ROOTFS(
        title = "Ubuntu 24.04 Rootfs (ARM64)",
        description = "Official Ubuntu 24.04 base container extracted to ubuntu-fs",
        estimatedSize = "~35 MB"
    ),
    DEVELOPER_USER(
        title = "Non-Root User (developer)",
        description = "Create non-root developer user, DNS & container profile",
        estimatedSize = "< 1 MB"
    ),
    FLUTTER_UBUNTU_SDK(
        title = "Ubuntu Tools, Android SDK & Flutter",
        description = "apt git/OpenJDK 17/libglu1-mesa, Android SDK 34 & Flutter stable",
        estimatedSize = "~650 MB"
    )
}

enum class InstallPhase {
    NOT_INSTALLED,
    DOWNLOADING,
    EXTRACTING,
    CONFIGURING,
    INSTALLED,
    FAILED
}

data class SdkComponentState(
    val id: SdkComponentId,
    val phase: InstallPhase = InstallPhase.NOT_INSTALLED,
    val progress: Float = 0f,
    val statusDetail: String = "Not installed",
    val versionLabel: String? = null
)

data class DoctorCheckResult(
    val label: String,
    val passed: Boolean,
    val detail: String
)

data class SdkManagerState(
    val components: Map<SdkComponentId, SdkComponentState> = SdkComponentId.entries.associateWith {
        SdkComponentState(it)
    },
    val isInstallingAll: Boolean = false,
    val isVerifyingDoctor: Boolean = false,
    val doctorChecks: List<DoctorCheckResult> = emptyList(),
    val logs: List<String> = emptyList(),
    val errorMessage: String? = null,
    val allCoreReady: Boolean = false
)
