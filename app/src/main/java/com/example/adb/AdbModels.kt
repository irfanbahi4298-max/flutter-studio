package com.example.adb

data class AdbDevice(
    val serial: String,
    val state: String,
    val model: String = "",
    val isWireless: Boolean = serial.contains(":")
) {
    val isOnline: Boolean get() = state == "device"
    val displayLabel: String
        get() = if (model.isNotBlank()) "$model ($serial)" else serial
}

data class DiscoveredAdbEndpoint(
    val serviceName: String,
    val host: String,
    val port: Int,
    val isPairingService: Boolean
) {
    val address: String get() = "$host:$port"
}

data class AdbUiState(
    val devices: List<AdbDevice> = emptyList(),
    val selectedDeviceSerial: String? = null,
    val discoveredEndpoints: List<DiscoveredAdbEndpoint> = emptyList(),
    val isDiscovering: Boolean = false,
    val isBusy: Boolean = false,
    val lastMessage: String? = null,
    val adbAvailable: Boolean = false
)
