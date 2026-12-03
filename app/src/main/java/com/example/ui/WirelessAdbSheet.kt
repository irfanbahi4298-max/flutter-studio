package com.example.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.WifiFind
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.adb.AdbUiState
import com.example.ui.theme.AccentAmber
import com.example.ui.theme.AccentMintSuccess

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WirelessAdbSheet(
    adbState: AdbUiState,
    onPair: (ipPort: String, code: String) -> Unit,
    onConnect: (ipPort: String) -> Unit,
    onDisconnect: (serial: String) -> Unit,
    onSelectDevice: (serial: String) -> Unit,
    onRefresh: () -> Unit,
    onDismiss: () -> Unit
) {
    var pairIpPort by remember { mutableStateOf("") }
    var pairCode by remember { mutableStateOf("") }
    var connectIpPort by remember { mutableStateOf("") }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(
                        text = "Devices & Wireless ADB",
                        style = MaterialTheme.typography.headlineMedium
                    )
                    Text(
                        text = if (adbState.adbAvailable) "ADB daemon ready" else "Install Linux Bootstrap for adb",
                        style = MaterialTheme.typography.bodySmall,
                        color = if (adbState.adbAvailable) AccentMintSuccess else AccentAmber
                    )
                }
                IconButton(onClick = onRefresh, enabled = !adbState.isBusy) {
                    if (adbState.isBusy) {
                        CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                    } else {
                        Icon(Icons.Default.Refresh, contentDescription = "Refresh ADB devices")
                    }
                }
            }

            if (!adbState.lastMessage.isNullOrBlank()) {
                Spacer(Modifier.height(8.dp))
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    shape = MaterialTheme.shapes.small,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = adbState.lastMessage,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(10.dp)
                    )
                }
            }

            Spacer(Modifier.height(14.dp))
            Text("Connected Devices", style = MaterialTheme.typography.titleSmall)
            Spacer(Modifier.height(6.dp))

            if (adbState.devices.isEmpty()) {
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "No devices attached. Pair or connect via Wireless Debugging below.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(12.dp)
                    )
                }
            } else {
                adbState.devices.forEach { device ->
                    val isSelected = device.serial == adbState.selectedDeviceSerial
                    Card(
                        colors = CardDefaults.cardColors(
                            containerColor = if (isSelected) MaterialTheme.colorScheme.primaryContainer
                            else MaterialTheme.colorScheme.surfaceVariant
                        ),
                        border = if (isSelected) BorderStroke(1.dp, MaterialTheme.colorScheme.primary) else null,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp)
                            .clickable { onSelectDevice(device.serial) }
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Default.PhoneAndroid,
                                contentDescription = null,
                                tint = if (device.isOnline) AccentMintSuccess else AccentAmber
                            )
                            Spacer(Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(device.displayLabel, style = MaterialTheme.typography.titleSmall)
                                Text(
                                    text = "State: ${device.state}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            if (isSelected) {
                                Icon(
                                    imageVector = Icons.Default.CheckCircle,
                                    contentDescription = "Selected target device",
                                    tint = MaterialTheme.colorScheme.primary
                                )
                            }
                            if (device.isWireless) {
                                IconButton(onClick = { onDisconnect(device.serial) }) {
                                    Icon(Icons.Default.Close, contentDescription = "Disconnect ${device.serial}")
                                }
                            }
                        }
                    }
                }
            }

            if (adbState.discoveredEndpoints.isNotEmpty()) {
                Spacer(Modifier.height(14.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        Icons.Default.WifiFind,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text("Discovered via mDNS", style = MaterialTheme.typography.titleSmall)
                }
                Spacer(Modifier.height(6.dp))
                adbState.discoveredEndpoints.forEach { endpoint ->
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        shape = MaterialTheme.shapes.small,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 3.dp)
                            .clickable {
                                if (endpoint.isPairingService) {
                                    pairIpPort = endpoint.address
                                } else {
                                    connectIpPort = endpoint.address
                                }
                            }
                    ) {
                        Row(
                            modifier = Modifier.padding(10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column {
                                Text(endpoint.address, style = MaterialTheme.typography.bodySmall)
                                Text(
                                    text = if (endpoint.isPairingService) "Pairing endpoint (tap to fill)" else "Connect endpoint (tap to fill)",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                            if (!endpoint.isPairingService) {
                                OutlinedButton(onClick = { onConnect(endpoint.address) }) {
                                    Text("Connect")
                                }
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.height(16.dp))
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Spacer(Modifier.height(12.dp))

            Text("Pair New Device (Android 11+ Wireless Debugging)", style = MaterialTheme.typography.titleSmall)
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = pairIpPort,
                    onValueChange = { pairIpPort = it },
                    label = { Text("IP:Port") },
                    placeholder = { Text("192.168.1.10:37123") },
                    singleLine = true,
                    modifier = Modifier
                        .weight(1.4f)
                        .testTag("adb_pair_ip_input")
                )
                OutlinedTextField(
                    value = pairCode,
                    onValueChange = { pairCode = it },
                    label = { Text("6-digit code") },
                    placeholder = { Text("123456") },
                    singleLine = true,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("adb_pair_code_input")
                )
            }
            Spacer(Modifier.height(8.dp))
            Button(
                onClick = { onPair(pairIpPort, pairCode) },
                enabled = pairIpPort.isNotBlank() && pairCode.isNotBlank() && !adbState.isBusy,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("adb_pair_button")
            ) {
                Text("Pair Device")
            }

            Spacer(Modifier.height(16.dp))
            Text("Connect Device", style = MaterialTheme.typography.titleSmall)
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = connectIpPort,
                    onValueChange = { connectIpPort = it },
                    label = { Text("Device IP:Port") },
                    placeholder = { Text("192.168.1.10:5555") },
                    singleLine = true,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("adb_connect_ip_input")
                )
                Button(
                    onClick = { onConnect(connectIpPort) },
                    enabled = connectIpPort.isNotBlank() && !adbState.isBusy,
                    modifier = Modifier.testTag("adb_connect_button")
                ) {
                    Icon(Icons.Default.Link, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Connect")
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}
