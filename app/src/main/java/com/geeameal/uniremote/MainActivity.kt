package com.geeameal.uniremote

import android.content.Intent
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
    private lateinit var applianceNames: ApplianceNames
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        updates = UpdateRepository(this)
        discovery = DeviceDiscovery(this)
        applianceNames = ApplianceNames(this)
        remoteController = AndroidTvController(this, lifecycleScope)
        irAvailable = getSystemService(ConsumerIrManager::class.java)?.hasIrEmitter() == true
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(
                primary = Color(0xFF91C5FF), onPrimary = Color(0xFF06243D),
                background = Color(0xFF111827), surface = Color(0xFF192536),
                onSurface = Color(0xFFEEF3F9)
            )) {
                Surface(Modifier.fillMaxSize()) {
                    UniRemoteScreen(gate, irAvailable, scanResult, scanning, remoteController, applianceNames, ::refresh, ::scanDevices)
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
            // Keep the preview UI alive when returning from Android's install-permission
            // settings, so its verified download remains available for user confirmation.
            if (!BuildConfig.DEBUG || gate !is Gate.Ready) gate = Gate.Checking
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
    remoteController: AndroidTvController, applianceNames: ApplianceNames, retry: () -> Unit, scan: () -> Unit) {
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
                DevicePicker(result, scanning, remoteState, remoteController, applianceNames, scan)
                TvRemotePanel(remoteState, remoteController, applianceNames)
                if (BuildConfig.DEBUG) PreviewUpdatePanel()
                ElevatedCard(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Infrared", style = MaterialTheme.typography.titleLarge)
                        Text(if (hasIr) "IR blaster detected" else "No compatible IR emitter detected",
                            color = if (hasIr) Color(0xFF8CE2B1) else Color(0xFFFFCF8F))
                        Text("TV and air conditioner command profiles are not yet installed.")
                    }
                }
                if (!BuildConfig.DEBUG) OutlinedButton(onClick = retry, modifier = Modifier.fillMaxWidth()) { Text("Check for updates") }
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
