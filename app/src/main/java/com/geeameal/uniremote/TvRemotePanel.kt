package com.geeameal.uniremote

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp

@Composable
internal fun TvRemotePanel(state: TvRemoteState, controller: AndroidTvController, names: ApplianceNames) {
    if (state is TvRemoteState.Idle) return
    val context = LocalContext.current
    var pin by remember(state) { mutableStateOf("") }
    val device = when (state) {
        is TvRemoteState.Connecting -> state.device
        is TvRemoteState.EnterPin -> state.device
        is TvRemoteState.Connected -> state.device
        is TvRemoteState.Failed -> state.device
        TvRemoteState.Idle -> return
    }
    ElevatedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(names.display(device), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Text(device.address, style = MaterialTheme.typography.bodySmall)
            when (state) {
                is TvRemoteState.Connecting -> {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                    Text(state.stage)
                }
                is TvRemoteState.EnterPin -> {
                    Text("Look at the TV for a six-character pairing code.")
                    OutlinedTextField(pin, onValueChange = { pin = it.filter { c -> c in "0123456789ABCDEFabcdef" }.take(6).uppercase() },
                        label = { Text("TV pairing code") }, singleLine = true,
                        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters),
                        modifier = Modifier.fillMaxWidth())
                    Button(onClick = { controller.submitPin(pin) }, enabled = pin.length == 6,
                        modifier = Modifier.fillMaxWidth()) { Text("Verify and pair") }
                    Text("The code is verified locally and is not saved.", style = MaterialTheme.typography.bodySmall)
                }
                is TvRemoteState.Connected -> {
                    Text("Secure remote connected", color = MaterialTheme.colorScheme.primary)
                    if (state.note.isNotEmpty()) Text(state.note, color = MaterialTheme.colorScheme.error)
                    fun press(key: TvKey) {
                        if (!controller.send(key)) android.widget.Toast.makeText(context, "Key not available or connection busy", android.widget.Toast.LENGTH_SHORT).show()
                    }
                    @Composable fun Key(key: TvKey, modifier: Modifier = Modifier, enabled: Boolean = true) {
                        FilledTonalButton(onClick = { press(key) }, modifier = modifier, enabled = enabled,
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 10.dp)) { Text(key.label) }
                    }
                    val power = state.features and 32 != 0
                    val volume = state.features and 64 != 0
                    Row(Modifier.fillMaxWidth()) {
                        Key(TvKey.POWER, Modifier.weight(1f), power)
                        Spacer(Modifier.width(8.dp))
                        Key(TvKey.MUTE, Modifier.weight(1f), volume)
                    }
                    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Key(TvKey.UP, Modifier.width(92.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Key(TvKey.LEFT, Modifier.width(80.dp))
                            Button(onClick = { press(TvKey.OK) }, modifier = Modifier.width(80.dp)) { Text("OK") }
                            Key(TvKey.RIGHT, Modifier.width(80.dp))
                        }
                        Key(TvKey.DOWN, Modifier.width(92.dp))
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Key(TvKey.BACK, Modifier.weight(1f)); Key(TvKey.HOME, Modifier.weight(1f)); Key(TvKey.MENU, Modifier.weight(1f))
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Key(TvKey.VOLUME_DOWN, Modifier.weight(1f), volume)
                        Key(TvKey.PLAY_PAUSE, Modifier.weight(1.3f))
                        Key(TvKey.VOLUME_UP, Modifier.weight(1f), volume)
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Key(TvKey.CHANNEL_DOWN, Modifier.weight(1f)); Key(TvKey.CHANNEL_UP, Modifier.weight(1f))
                    }
                    Text("Power-on from deep standby and some keys depend on TV support.", style = MaterialTheme.typography.bodySmall)
                }
                is TvRemoteState.Failed -> {
                    Text(state.note)
                    if (state.diagnostic.isNotEmpty()) {
                        Text(state.diagnostic, style = MaterialTheme.typography.bodySmall)
                        OutlinedButton(onClick = {
                            context.getSystemService(android.content.ClipboardManager::class.java)?.setPrimaryClip(
                                android.content.ClipData.newPlainText("UniRemote connection diagnostic",
                                    "UniRemote ${BuildConfig.VERSION_NAME}\\n${state.device.name}\\n${state.diagnostic}"))
                            android.widget.Toast.makeText(context, "Diagnostic copied", android.widget.Toast.LENGTH_SHORT).show()
                        }, modifier = Modifier.fillMaxWidth()) { Text("Copy connection diagnostic") }
                    }
                    Button(onClick = { controller.connect(device) }, modifier = Modifier.fillMaxWidth()) { Text("Retry connection") }
                    if (controller.isSaved(device)) OutlinedButton(onClick = { controller.forget(device) },
                        modifier = Modifier.fillMaxWidth()) { Text("Forget pairing") }
                }
                TvRemoteState.Idle -> Unit
            }
            OutlinedButton(onClick = { controller.stop() }, modifier = Modifier.fillMaxWidth()) {
                Text(if (state is TvRemoteState.Connected) "Disconnect" else "Back to devices")
            }
        }
    }
}
