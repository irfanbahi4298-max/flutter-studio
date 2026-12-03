package com.example.adb

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.system.Os
import android.util.Log
import com.example.core.CommandResult
import com.example.core.EnvironmentConfig
import com.example.core.ProcessRunner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import java.io.File

class AdbRepository(
    context: Context,
    private val envConfig: EnvironmentConfig,
    private val processRunner: ProcessRunner
) {
    private val nsdManager = context.getSystemService(Context.NSD_SERVICE) as? NsdManager
    private val _state = MutableStateFlow(AdbUiState())
    val state: StateFlow<AdbUiState> = _state.asStateFlow()

    private var connectListener: NsdManager.DiscoveryListener? = null
    private var pairingListener: NsdManager.DiscoveryListener? = null

    fun refreshAvailability() {
        _state.update { it.copy(adbAvailable = envConfig.resolveAdbBinary() != null) }
    }

    private suspend fun executeAdb(vararg args: String): CommandResult? {
        val ubuntuAdb = envConfig.resolveUbuntuAdbHostBinary()
        if (envConfig.isProotEnvironmentReady() && ubuntuAdb != null) {
            try {
                envConfig.ubuntuHomeHostDir.resolve(".android").mkdirs()
            } catch (_: Throwable) {
            }
            val guestBin = envConfig.toContainerPath(ubuntuAdb)
            return processRunner.runProotCommand(
                guestCommand = listOf(guestBin) + args.toList(),
                asRoot = !envConfig.isDeveloperUserReady()
            )
        }

        val hostAdb = prepareHostAdbBinary() ?: return null
        return processRunner.runCommand(listOf(hostAdb.absolutePath) + args.toList())
    }

    private fun prepareHostAdbBinary(): File? {
        val adb = envConfig.resolveAdbBinary() ?: return null
        try {
            File(envConfig.homeDir, ".android").mkdirs()
            try {
                Os.chmod(adb.absolutePath, 0b111_101_101)
            } catch (_: Throwable) {
                adb.setExecutable(true, false)
            }
        } catch (t: Throwable) {
            Log.w(TAG, "Failed preparing adb binary", t)
        }
        return adb
    }

    suspend fun refreshDevices() = withContext(Dispatchers.IO) {
        if (envConfig.resolveAdbBinary() == null) {
            _state.update {
                it.copy(
                    adbAvailable = false,
                    isBusy = false,
                    lastMessage = "adb binary not installed yet. Complete Setup Wizard first."
                )
            }
            return@withContext
        }
        _state.update { it.copy(isBusy = true, adbAvailable = true) }
        try {
            val result = executeAdb("devices", "-l")
            if (result == null) {
                _state.update { it.copy(adbAvailable = false, isBusy = false) }
                return@withContext
            }
            val parsed = parseAdbDevicesOutput(result.output)
            _state.update { current ->
                val stillSelected = parsed.firstOrNull { it.serial == current.selectedDeviceSerial }?.serial
                val autoSelected = stillSelected ?: parsed.firstOrNull { it.isOnline }?.serial
                current.copy(
                    devices = parsed,
                    selectedDeviceSerial = autoSelected,
                    isBusy = false
                )
            }
        } catch (t: Throwable) {
            Log.e(TAG, "refreshDevices failed", t)
            _state.update {
                it.copy(
                    isBusy = false,
                    lastMessage = "ADB devices failed: ${t.message ?: t.javaClass.simpleName}"
                )
            }
        }
    }

    suspend fun pairDevice(ipPort: String, pairingCode: String): String = withContext(Dispatchers.IO) {
        if (envConfig.resolveAdbBinary() == null) {
            return@withContext "adb binary not installed. Please complete Setup Wizard first."
        }
        val target = ipPort.trim()
        val code = pairingCode.trim()
        if (target.isEmpty() || code.isEmpty()) {
            return@withContext "Enter both IP:Port and 6-digit pairing code."
        }
        _state.update { it.copy(isBusy = true, lastMessage = "Pairing with $target...") }
        return@withContext try {
            val result = executeAdb("pair", target, code)
                ?: return@withContext "adb binary not available"
            val msg = result.output.trim().ifEmpty { "adb pair exited with ${result.exitCode}" }
            _state.update { it.copy(isBusy = false, lastMessage = msg) }
            refreshDevices()
            msg
        } catch (t: Throwable) {
            Log.e(TAG, "pairDevice failed", t)
            val msg = "adb pair failed: ${t.message ?: t.javaClass.simpleName}"
            _state.update { it.copy(isBusy = false, lastMessage = msg) }
            msg
        }
    }

    suspend fun connectDevice(ipPort: String): String = withContext(Dispatchers.IO) {
        if (envConfig.resolveAdbBinary() == null) {
            return@withContext "adb binary not installed. Please complete Setup Wizard first."
        }
        val target = ipPort.trim()
        if (target.isEmpty()) return@withContext "Enter target IP:Port."
        _state.update { it.copy(isBusy = true, lastMessage = "Connecting to $target...") }
        return@withContext try {
            val result = executeAdb("connect", target)
                ?: return@withContext "adb binary not available"
            val msg = result.output.trim().ifEmpty { "adb connect exited with ${result.exitCode}" }
            _state.update { it.copy(isBusy = false, lastMessage = msg) }
            refreshDevices()
            msg
        } catch (t: Throwable) {
            Log.e(TAG, "connectDevice failed", t)
            val msg = "adb connect failed: ${t.message ?: t.javaClass.simpleName}"
            _state.update { it.copy(isBusy = false, lastMessage = msg) }
            msg
        }
    }

    suspend fun disconnectDevice(serial: String): String = withContext(Dispatchers.IO) {
        if (envConfig.resolveAdbBinary() == null) return@withContext "adb unavailable"
        _state.update { it.copy(isBusy = true) }
        return@withContext try {
            val result = executeAdb("disconnect", serial) ?: return@withContext "adb unavailable"
            val msg = result.output.trim().ifEmpty { "Disconnected $serial" }
            _state.update { it.copy(isBusy = false, lastMessage = msg) }
            refreshDevices()
            msg
        } catch (t: Throwable) {
            Log.e(TAG, "disconnectDevice failed", t)
            val msg = "adb disconnect failed: ${t.message ?: t.javaClass.simpleName}"
            _state.update { it.copy(isBusy = false, lastMessage = msg) }
            msg
        }
    }

    fun selectDevice(serial: String) {
        _state.update { it.copy(selectedDeviceSerial = serial) }
    }

    fun startMdnsDiscovery() {
        val manager = nsdManager ?: return
        stopMdnsDiscovery()
        _state.update { it.copy(isDiscovering = true, discoveredEndpoints = emptyList()) }

        connectListener = createDiscoveryListener(SERVICE_TYPE_CONNECT, isPairing = false)
        pairingListener = createDiscoveryListener(SERVICE_TYPE_PAIRING, isPairing = true)

        try {
            manager.discoverServices(SERVICE_TYPE_CONNECT, NsdManager.PROTOCOL_DNS_SD, connectListener)
            manager.discoverServices(SERVICE_TYPE_PAIRING, NsdManager.PROTOCOL_DNS_SD, pairingListener)
        } catch (e: Exception) {
            _state.update {
                it.copy(
                    isDiscovering = false,
                    lastMessage = "mDNS discovery unavailable: ${e.message}"
                )
            }
        }
    }

    fun stopMdnsDiscovery() {
        val manager = nsdManager ?: return
        connectListener?.let {
            try {
                manager.stopServiceDiscovery(it)
            } catch (_: Exception) {
            }
        }
        pairingListener?.let {
            try {
                manager.stopServiceDiscovery(it)
            } catch (_: Exception) {
            }
        }
        connectListener = null
        pairingListener = null
        _state.update { it.copy(isDiscovering = false) }
    }

    private fun createDiscoveryListener(
        serviceType: String,
        isPairing: Boolean
    ): NsdManager.DiscoveryListener {
        return object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(regType: String) {}

            override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                nsdManager?.resolveService(serviceInfo, object : NsdManager.ResolveListener {
                    override fun onResolveFailed(info: NsdServiceInfo, errorCode: Int) {}

                    override fun onServiceResolved(info: NsdServiceInfo) {
                        val host = info.host?.hostAddress ?: return
                        val port = info.port
                        if (port <= 0) return
                        val endpoint = DiscoveredAdbEndpoint(
                            serviceName = info.serviceName,
                            host = host,
                            port = port,
                            isPairingService = isPairing
                        )
                        _state.update { current ->
                            val deduped = current.discoveredEndpoints
                                .filterNot { it.host == host && it.port == port } + endpoint
                            current.copy(discoveredEndpoints = deduped)
                        }
                    }
                })
            }

            override fun onServiceLost(serviceInfo: NsdServiceInfo) {
                _state.update { current ->
                    current.copy(
                        discoveredEndpoints = current.discoveredEndpoints.filterNot {
                            it.serviceName == serviceInfo.serviceName && it.isPairingService == isPairing
                        }
                    )
                }
            }

            override fun onDiscoveryStopped(serviceType: String) {}

            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                _state.update { it.copy(isDiscovering = false) }
            }

            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {}
        }
    }

    private fun parseAdbDevicesOutput(output: String): List<AdbDevice> {
        return output.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("List of devices") && !it.startsWith("*") }
            .mapNotNull { line ->
                val tokens = line.split(Regex("\\s+"))
                if (tokens.size < 2) return@mapNotNull null
                val serial = tokens[0]
                val state = tokens[1]
                val modelToken = tokens.firstOrNull { it.startsWith("model:") }
                val model = modelToken?.removePrefix("model:")?.replace('_', ' ') ?: ""
                AdbDevice(
                    serial = serial,
                    state = state,
                    model = model
                )
            }
            .toList()
    }

    companion object {
        private const val TAG = "AdbRepository"
        private const val SERVICE_TYPE_CONNECT = "_adb-tls-connect._tcp."
        private const val SERVICE_TYPE_PAIRING = "_adb-tls-pairing._tcp."
    }
}
