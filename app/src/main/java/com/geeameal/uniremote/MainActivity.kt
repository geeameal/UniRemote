package com.geeameal.uniremote

import android.content.Intent
import android.content.ClipData
import android.content.ClipboardManager
import kotlinx.coroutines.CancellationException
import android.hardware.ConsumerIrManager
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private lateinit var updates: UpdateRepository
    private var gate by mutableStateOf<Gate>(Gate.Checking)
    private var irAvailable by mutableStateOf(false)
    private var monitor: Job? = null
    private var scanner: Job? = null
    private var scanGeneration = 0
    private lateinit var discovery: DeviceDiscovery
    private lateinit var remoteController: AndroidTvController
    private var scanResult by mutableStateOf<ScanResult?>(null)
    private var scanning by mutableStateOf(false)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        updates = UpdateRepository(this)
        discovery = DeviceDiscovery(this)
        remoteController = AndroidTvController(this, lifecycleScope)
        irAvailable = getSystemService(ConsumerIrManager::class.java)?.hasIrEmitter() == true
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(
                primary = Color(0xFF91C5FF), onPrimary = Color(0xFF06243D),
                background = Color(0xFF111827), surface = Color(0xFF192536),
                onSurface = Color(0xFFEEF3F9)
            )) {
                Surface(Modifier.fillMaxSize()) {
                    UniRemoteScreen(gate, irAvailable, scanResult, scanning, remoteController, ::refresh, ::scanDevices)
                }
            }
        }
    }
    override fun onStart() {
        super.onStart()
        refresh()
    }
    override fun onStop() {
        remoteController.stop()
        monitor?.cancel()
        scanGeneration++
        scanner?.cancel()
        scanning = false
        scanResult = null
        super.onStop()
    }
    private fun scanDevices() {
        if (gate !is Gate.Ready || scanning) return
        scanner?.cancel()
        val generation = ++scanGeneration
        scanning = true
        scanResult = null
        scanner = lifecycleScope.launch {
            try {
                val result = discovery.scan()
                if (generation == scanGeneration) scanResult = result
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                if (generation == scanGeneration) scanResult = ScanResult(emptyList(), listOf("Scan failed. Check Wi-Fi and try again."))
            } finally {
                if (generation == scanGeneration) scanning = false
            }
        }
    }
    private fun refresh() {
        monitor?.cancel()
        monitor = lifecycleScope.launch {
            // On every resume, refresh the verified policy before enabling controls.
            gate = Gate.Checking
            remoteController.stop()
            while (isActive) {
                gate = updates.check()
                if (gate is Gate.Ready && scanResult == null && !scanning) scanDevices()
                if (gate !is Gate.Ready) {
                    remoteController.stop()
                    scanGeneration++
                    scanner?.cancel()
                    scanning = false
                    scanResult = null
                }
                delay(5 * 60 * 1000L)
            }
        }
    }
}

@Composable
private fun UniRemoteScreen(gate: Gate, hasIr: Boolean, result: ScanResult?, scanning: Boolean,
    remoteController: AndroidTvController, retry: () -> Unit, scan: () -> Unit) {
    val remoteState by remoteController.ui.collectAsState()
    val context = LocalContext.current
    fun open(url: String) {
        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
            .onFailure { android.widget.Toast.makeText(context, "No app available to open this link", android.widget.Toast.LENGTH_LONG).show() }
    }
    Column(Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text("UniRemote", style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold)
        Text("Wi-Fi & infrared remote", color = MaterialTheme.colorScheme.primary)
        when (gate) {
            Gate.Checking -> {
                LinearProgressIndicator(Modifier.fillMaxWidth())
                Text("Checking release policy…")
            }
            is Gate.Unverified -> {
                ElevatedCard(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text("Release verification required", style = MaterialTheme.typography.titleLarge)
                        Text(gate.note)
                        Button(onClick = retry, modifier = Modifier.fillMaxWidth()) { Text("Retry") }
                    }
                }
            }
            is Gate.Required -> {
                ElevatedCard(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text("Update required", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                        Text("Installed: ${BuildConfig.VERSION_NAME}")
                        Text("Required: ${gate.policy.versionName}")
                        Text("Install the latest official release to continue.")
                        Button(onClick = { open(gate.policy.releaseUrl) }, modifier = Modifier.fillMaxWidth()) { Text("Download update") }
                        OutlinedButton(onClick = retry, modifier = Modifier.fillMaxWidth()) { Text("Check again") }
                    }
                }
            }
            is Gate.Ready -> {
                Text(gate.note, style = MaterialTheme.typography.bodySmall)
                TvRemotePanel(remoteState, remoteController)
                ElevatedCard(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text("Nearby devices", style = MaterialTheme.typography.titleLarge)
                            Text(if (result == null) "" else "${result.devices.size} found", color = MaterialTheme.colorScheme.primary)
                        }
                        Button(onClick = scan, enabled = !scanning, modifier = Modifier.fillMaxWidth()) {
                            Text(if (scanning) "Scanning Wi-Fi…" else "Scan again")
                        }
                        if (scanning) {
                            LinearProgressIndicator(Modifier.fillMaxWidth())
                            Text("Searching for mDNS and SSDP services. Usually takes several seconds.")
                        } else if (result != null) {
                            if (result.devices.isEmpty()) Text("No compatible advertisements found. Turn on your TVs and check that both phone and TVs are on the same network.")
                            result.notices.forEach { Text(it, style = MaterialTheme.typography.bodySmall, color = Color(0xFFFFCF8F)) }
                            result.devices.forEach { device ->
                                HorizontalDivider()
                                Text(device.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                                Text(device.address, style = MaterialTheme.typography.bodySmall)
                                Text(device.protocols.joinToString(" · ") { it.label }, color = MaterialTheme.colorScheme.primary)
                                Text(device.evidence.joinToString("\n"), style = MaterialTheme.typography.bodySmall)
                                if (device.descriptorLocations.isNotEmpty()) {
                                    Text("Advertised descriptor URLs are included in the scan report.",
                                        style = MaterialTheme.typography.bodySmall)
                                }
                                if (remoteController.eligible(device)) {
                                    Button(onClick = { remoteController.connect(device) }, enabled = remoteState is TvRemoteState.Idle,
                                        modifier = Modifier.fillMaxWidth()) {
                                        Text(if (remoteController.isSaved(device)) "Connect saved Android TV"
                                            else if (TvProtocol.ANDROID_REMOTE in device.protocols) "Pair Android TV"
                                            else "Try Android TV pairing")
                                    }
                                    if (TvProtocol.ANDROID_REMOTE !in device.protocols)
                                        Text("Cast discovered; Android TV remote support is unverified.", style = MaterialTheme.typography.bodySmall)
                                } else Text("Remote-control protocol not supported yet.", style = MaterialTheme.typography.bodySmall)
                            }
                            OutlinedButton(onClick = {
                                val report = buildString {
                                    appendLine("UniRemote ${BuildConfig.VERSION_NAME} • ${result.devices.size} devices")
                                    result.devices.forEach { d ->
                                        appendLine("${d.name} | ${d.address} | ${d.protocols.joinToString { it.label }}")
                                        appendLine(d.evidence.joinToString(" | "))
                                        if (d.ports.isNotEmpty()) appendLine("Advertised ports: ${d.ports.sorted().joinToString()}")
                                        d.descriptorLocations.sorted().forEach { appendLine("SSDP LOCATION: $it") }
                                    }
                                    result.notices.forEach { appendLine(it) }
                                }
                                val clipboard = context.getSystemService(ClipboardManager::class.java)
                                clipboard?.setPrimaryClip(ClipData.newPlainText("UniRemote scan report", report))
                                android.widget.Toast.makeText(context, "Scan report copied", android.widget.Toast.LENGTH_SHORT).show()
                            }, modifier = Modifier.fillMaxWidth()) { Text("Copy scan report") }
                            Text("A discovered service is not proof that remote controls are supported. Scan details stay on your phone unless you copy and share them.", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
                ElevatedCard(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Infrared", style = MaterialTheme.typography.titleLarge)
                        Text(if (hasIr) "IR blaster detected" else "No compatible IR emitter detected",
                            color = if (hasIr) Color(0xFF8CE2B1) else Color(0xFFFFCF8F))
                        Text("TV and air conditioner command profiles are not yet installed.")
                    }
                }
                OutlinedButton(onClick = retry, modifier = Modifier.fillMaxWidth()) { Text("Check for updates") }
            }
        }
        HorizontalDivider()
        Text("Version ${BuildConfig.VERSION_NAME}", style = MaterialTheme.typography.bodySmall)
        Text("By Jay Amiel Ajoc", fontWeight = FontWeight.Medium)
        TextButton(onClick = { open("mailto:fb@geeameal.com") }, contentPadding = PaddingValues(0.dp)) {
            Text("fb@geeameal.com")
        }
    }
}
