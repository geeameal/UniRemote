package com.geeameal.uniremote

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.io.File

private sealed interface PreviewUi {
    data object Idle : PreviewUi
    data object Checking : PreviewUi
    data object Current : PreviewUi
    data class Available(val update: PreviewUpdate) : PreviewUi
    data class Downloading(val update: PreviewUpdate, val percent: Int) : PreviewUi
    data class Downloaded(val update: PreviewUpdate, val file: File) : PreviewUi
    data class Failed(val message: String) : PreviewUi
}

@Composable
internal fun PreviewUpdatePanel() {
    val context = LocalContext.current
    val repository = remember(context) { PreviewUpdateRepository(context) }
    val scope = rememberCoroutineScope()
    var ui by remember { mutableStateOf<PreviewUi>(PreviewUi.Idle) }
    var installNote by remember { mutableStateOf("") }
    suspend fun checkNow() {
        ui = PreviewUi.Checking
        installNote = ""
        try {
            val update = repository.check()
            ui = if (update == null) PreviewUi.Current else PreviewUi.Available(update)
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { ui = PreviewUi.Failed("Could not check preview releases. Check internet access and retry.") }
    }
    fun install(download: PreviewUi.Downloaded) {
        if (!context.packageManager.canRequestPackageInstalls()) {
            installNote = "Allow UniRemote to install its updates in Android settings, then return and tap Install update."
            runCatching {
                context.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}")))
            }.onFailure { installNote = "Open Settings → Apps → Special app access → Install unknown apps, and allow UniRemote." }
            return
        }
        runCatching { repository.requestInstall(context, download.file) }
            .onSuccess { installNote = "Confirm the update in Android's installer." }
            .onFailure { installNote = "Could not open the installer. Recheck and download the update again." }
    }
    LaunchedEffect(Unit) { checkNow() }
    ElevatedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Development updates", style = MaterialTheme.typography.titleMedium)
            Text("Installed: ${BuildConfig.VERSION_NAME}", style = MaterialTheme.typography.bodySmall)
            when (val state = ui) {
                PreviewUi.Idle -> Unit
                PreviewUi.Checking -> {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                    Text("Checking signed preview releases…")
                }
                PreviewUi.Current -> Text("You're on the latest available preview.")
                is PreviewUi.Available -> {
                    Text("Update available: ${state.update.release.versionName}-dev", color = MaterialTheme.colorScheme.primary)
                    Button(modifier = Modifier.fillMaxWidth(), onClick = {
                        ui = PreviewUi.Downloading(state.update, 0)
                        scope.launch {
                            try {
                                val file = repository.download(state.update) { percent ->
                                    ui = PreviewUi.Downloading(state.update, percent)
                                }
                                val downloaded = PreviewUi.Downloaded(state.update, file)
                                ui = downloaded
                                if (context.packageManager.canRequestPackageInstalls()) install(downloaded)
                                else installNote = "APK verified. Tap Install update to allow Android's installation prompt."
                            } catch (e: CancellationException) { throw e }
                            catch (_: Exception) { ui = PreviewUi.Failed("Download or APK verification failed. Nothing was installed.") }
                        }
                    }) { Text("Download & install update") }
                }
                is PreviewUi.Downloading -> {
                    LinearProgressIndicator(progress = { state.percent / 100f }, modifier = Modifier.fillMaxWidth())
                    Text("Downloading… ${state.percent}%")
                }
                is PreviewUi.Downloaded -> {
                    Text("APK verified • ${state.update.release.versionName}-dev")
                    Button(modifier = Modifier.fillMaxWidth(), onClick = { install(state) }) { Text("Install update") }
                }
                is PreviewUi.Failed -> Text(state.message, color = MaterialTheme.colorScheme.error)
            }
            if (installNote.isNotBlank()) Text(installNote, style = MaterialTheme.typography.bodySmall)
            OutlinedButton(modifier = Modifier.fillMaxWidth(),
                enabled = ui !is PreviewUi.Checking && ui !is PreviewUi.Downloading,
                onClick = { ui = PreviewUi.Checking; scope.launch { checkNow() } }) { Text("Check for updates") }
        }
    }
}
