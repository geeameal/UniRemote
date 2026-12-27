package com.geeameal.uniremote

import android.content.ClipData
import android.content.ClipboardManager
import android.widget.Toast
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import kotlinx.coroutines.CancellationException

internal fun deviceReport(device: DeviceObservation, probe: String? = null): String = buildString {
    appendLine("${device.name} | ${device.address} | ${device.protocols.joinToString { it.label }}")
    appendLine(device.evidence.joinToString(" | "))
    if (device.ports.isNotEmpty()) appendLine("Advertised ports: ${device.ports.sorted().joinToString()}")
    device.descriptorLocations.sorted().forEach { appendLine("SSDP LOCATION: $it") }
    if (!probe.isNullOrBlank()) appendLine(probe)
}

@Composable
internal fun DevicePicker(
    result: ScanResult?, scanning: Boolean, remoteState: TvRemoteState,
    controller: AndroidTvController, names: ApplianceNames, scan: () -> Unit
) {
    val context = LocalContext.current
    var selectedAddress by remember { mutableStateOf<String?>(null) }
    val selected = result?.devices?.firstOrNull { it.address == selectedAddress }
    var renameTarget by remember { mutableStateOf<DeviceObservation?>(null) }
    renameTarget?.let { device ->
        RenameApplianceDialog(device, names, { renameTarget = null })
    }
    fun copyReport(label: String, body: String) {
        context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText(label, body))
        Toast.makeText(context, "$label copied", Toast.LENGTH_SHORT).show()
    }
    ElevatedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (selected != null) {
                key(selected.address) {
                    var probe by remember { mutableStateOf<String?>(null) }
                    var probing by remember { mutableStateOf(false) }
                    val scope = rememberCoroutineScope()
                    Text("Selected TV", style = MaterialTheme.typography.titleMedium)
                    Text(names.display(selected), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                    Text(selected.address, style = MaterialTheme.typography.bodySmall)
                    if (names.alias(selected) != null && selected.name != selected.address)
                        Text("Detected as: ${selected.name}", style = MaterialTheme.typography.bodySmall)
                    TextButton(onClick = { renameTarget = selected }, contentPadding = PaddingValues(0.dp)) { Text("Rename device") }
                    Text(selected.protocols.joinToString(" · ") { it.label }, color = MaterialTheme.colorScheme.primary)
                    OutlinedButton(modifier = Modifier.fillMaxWidth(), onClick = {
                        controller.stop()
                        selectedAddress = null
                    }) { Text("Change TV") }

                    if (controller.eligible(selected)) {
                        Button(onClick = { controller.connect(selected) }, enabled = remoteState is TvRemoteState.Idle && !probing,
                            modifier = Modifier.fillMaxWidth()) {
                            Text(if (controller.isSaved(selected)) "Connect saved Android TV"
                                else if (TvProtocol.ANDROID_REMOTE in selected.protocols) "Pair Android TV"
                                else "Try Android TV pairing")
                        }
                        if (TvProtocol.ANDROID_REMOTE !in selected.protocols)
                            Text("Cast discovery alone does not establish Android remote support.", style = MaterialTheme.typography.bodySmall)
                    } else {
                        Text("Wi-Fi remote controls for this TV are not implemented yet.", style = MaterialTheme.typography.bodySmall)
                    }

                    if (TvProtocol.VIDAA_HINT in selected.protocols || TvProtocol.DIAL in selected.protocols || TvProtocol.UPNP_RENDERER in selected.protocols) {
                        OutlinedButton(modifier = Modifier.fillMaxWidth(),
                            enabled = !probing && remoteState is TvRemoteState.Idle,
                            onClick = {
                                probing = true
                                scope.launch {
                                    try { probe = probeVidaaService(context, selected.address) }
                                    catch (e: CancellationException) { throw e }
                                    finally { probing = false }
                                }
                            }) { Text(if (probing) "Checking VIDAA service…" else "Check VIDAA / Devant Wi-Fi") }
                        if (probing) LinearProgressIndicator(Modifier.fillMaxWidth())
                        probe?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                    }

                    if (selected.descriptorLocations.isNotEmpty()) {
                        Text("Advertised service URLs", style = MaterialTheme.typography.titleSmall)
                        selected.descriptorLocations.sorted().forEach { Text(it, style = MaterialTheme.typography.bodySmall) }
                    }
                    OutlinedButton(modifier = Modifier.fillMaxWidth(), onClick = {
                        copyReport("TV report", "UniRemote ${BuildConfig.VERSION_NAME}\n" + deviceReport(selected, probe))
                    }) { Text("Copy selected TV report") }
                }
            } else {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("Choose your TV", style = MaterialTheme.typography.titleLarge)
                    Text(if (result == null) "" else "${result.devices.size} found", color = MaterialTheme.colorScheme.primary)
                }
                Button(onClick = { controller.stop(); selectedAddress = null; scan() },
                    enabled = !scanning, modifier = Modifier.fillMaxWidth()) {
                    Text(if (scanning) "Scanning Wi-Fi…" else "Scan again")
                }
                if (scanning) {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                    Text("Searching local Wi-Fi services.")
                } else if (result != null) {
                    if (result.devices.isEmpty()) Text("No TV advertisements found. Turn on your TVs and check Wi-Fi.")
                    result.notices.forEach { Text(it, style = MaterialTheme.typography.bodySmall, color = Color(0xFFFFCF8F)) }
                    result.devices.forEach { device ->
                        HorizontalDivider()
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text(names.display(device), Modifier.weight(1f),
                                style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                            TextButton(onClick = { renameTarget = device }) { Text("Rename") }
                        }
                        Text(device.address, style = MaterialTheme.typography.bodySmall)
                        if (names.alias(device) != null && device.name != device.address)
                            Text("Detected as: ${device.name}", style = MaterialTheme.typography.bodySmall)
                        Text(device.protocols.joinToString(" · ") { it.label }, style = MaterialTheme.typography.bodySmall)
                        Button(onClick = { controller.stop(); selectedAddress = device.address },
                            modifier = Modifier.fillMaxWidth()) { Text("Select this TV") }
                    }
                }
            }
            if (result != null && result.devices.isNotEmpty()) {
                OutlinedButton(modifier = Modifier.fillMaxWidth(), onClick = {
                    copyReport("Scan report", buildString {
                        appendLine("UniRemote ${BuildConfig.VERSION_NAME} • ${result.devices.size} devices")
                        result.devices.forEach { append(deviceReport(it)) }
                        result.notices.forEach { appendLine(it) }
                    })
                }) { Text("Copy scan report") }
            }
        }
    }
}

@Composable
private fun RenameApplianceDialog(device: DeviceObservation, names: ApplianceNames, dismiss: () -> Unit) {
    var value by remember(device.address) { mutableStateOf(names.alias(device) ?: DeviceNaming.defaultName(device).take(DeviceNaming.MAX_LENGTH)) }
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text("Rename device") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Enter a name such as Living room TV or Bedroom TV.")
                OutlinedTextField(value = value,
                    onValueChange = { value = it.filterNot { c -> c.isISOControl() }.take(DeviceNaming.MAX_LENGTH) },
                    label = { Text("Device name") },
                    singleLine = true, modifier = Modifier.fillMaxWidth())
                Text("Address: ${device.address}", style = MaterialTheme.typography.bodySmall)
                if (device.identityKeys.isEmpty()) Text("This device did not advertise a stable ID. Its name is saved for the current IP address and may need resetting if the address is reassigned.", style = MaterialTheme.typography.bodySmall)
                else Text("Saved on this phone. The name does not change the TV's own settings.", style = MaterialTheme.typography.bodySmall)
                if (names.alias(device) != null) TextButton(onClick = { names.rename(device, ""); dismiss() }) {
                    Text("Restore detected name")
                }
            }
        },
        confirmButton = {
            Button(enabled = DeviceNaming.normalize(value).isNotEmpty(), onClick = { names.rename(device, value); dismiss() }) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = dismiss) { Text("Cancel") } }
    )
}
