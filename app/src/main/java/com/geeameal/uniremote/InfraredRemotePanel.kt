package com.geeameal.uniremote

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

@Composable
internal fun InfraredRemotePanel(hasIr: Boolean, store: InfraredRemoteStore) {
    val context = LocalContext.current
    val sender = remember(context) { InfraredTransmitter(context) }
    val scope = rememberCoroutineScope()
    var selectedId by remember { mutableStateOf<String?>(null) }
    var adding by remember { mutableStateOf(false) }
    var profileId by remember { mutableStateOf(IrProfiles.all.first().id) }
    var name by remember { mutableStateOf("Devant TV") }
    var busy by remember { mutableStateOf(false) }
    var testSent by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    var rename by remember { mutableStateOf(false) }
    var remove by remember { mutableStateOf(false) }
    var draftName by remember { mutableStateOf("") }
    val selected = store.remotes.firstOrNull { it.id == selectedId }
    val profile = if (selected != null) IrProfiles.find(selected.profileId) else IrProfiles.find(profileId)

    fun send(profile: IrProfile, key: IrKey, testing: Boolean) {
        val code = profile.codes[key] ?: return
        if (busy || !hasIr) return
        busy = true
        message = "Sending ${key.label}…"
        scope.launch {
            try {
                val error = sender.send(code)
                message = if (error != null) error else if (testing)
                    "${key.label} signal sent. Did the TV respond?" else "${key.label} signal sent."
                if (testing && error == null) testSent = true
            } finally { busy = false }
        }
    }

    if (rename && selected != null) {
        AlertDialog(onDismissRequest = { rename = false }, title = { Text("Rename IR remote") },
            text = { OutlinedTextField(draftName, { draftName = it.take(DeviceNaming.MAX_LENGTH) },
                singleLine = true, label = { Text("Device name") }) },
            confirmButton = { TextButton(enabled = DeviceNaming.normalize(draftName).isNotEmpty(), onClick = {
                store.rename(selected.id, draftName)
                rename = false
            }) { Text("Save") } },
            dismissButton = { TextButton(onClick = { rename = false }) { Text("Cancel") } })
    }
    if (remove && selected != null) {
        AlertDialog(onDismissRequest = { remove = false }, title = { Text("Remove saved remote?") },
            text = { Text("Remove ${selected.name} from this phone? You can add it again.") },
            confirmButton = { TextButton(onClick = {
                store.remove(selected.id); selectedId = null; remove = false; message = ""
            }) { Text("Remove") } },
            dismissButton = { TextButton(onClick = { remove = false }) { Text("Cancel") } })
    }

    ElevatedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Infrared", style = MaterialTheme.typography.titleLarge)
            Text(if (hasIr) "IR blaster detected • works without Wi-Fi" else "No compatible IR emitter detected",
                style = MaterialTheme.typography.bodySmall,
                color = if (hasIr) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error)
            if (!hasIr) {
                Text("Use Wi-Fi discovery for network remotes.", style = MaterialTheme.typography.bodySmall)
            } else if (adding && profile != null) {
                Text("Add TV remote", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text("Choose a candidate, point the top of your phone at the TV and test one button. Keep the TV awake to test volume.", style = MaterialTheme.typography.bodySmall)
                IrProfiles.all.forEach { candidate ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(selected = profile.id == candidate.id, enabled = !busy, onClick = {
                            profileId = candidate.id
                            testSent = false
                            message = ""
                        })
                        Column(Modifier.weight(1f)) {
                            Text(candidate.label)
                            Text(candidate.description, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
                Button(onClick = { send(profile, IrKey.VOL_UP, true) }, enabled = !busy,
                    modifier = Modifier.fillMaxWidth()) { Text("Test volume +") }
                OutlinedButton(onClick = { send(profile, IrKey.POWER, true) }, enabled = !busy,
                    modifier = Modifier.fillMaxWidth()) { Text("Test power") }
                if (message.isNotBlank()) Text(message, style = MaterialTheme.typography.bodySmall)
                if (testSent) {
                    OutlinedTextField(value = name, onValueChange = { name = it.take(DeviceNaming.MAX_LENGTH) },
                        singleLine = true, label = { Text("Device name") }, modifier = Modifier.fillMaxWidth())
                    Button(enabled = !busy && DeviceNaming.normalize(name).isNotEmpty(), onClick = {
                        store.add(name, profile)?.let {
                            selectedId = it.id
                            adding = false
                            message = ""
                        }
                    }, modifier = Modifier.fillMaxWidth()) { Text("TV responded – save remote") }
                    TextButton(enabled = !busy, onClick = {
                        testSent = false; message = "No response confirmed. Try another profile or move closer."
                    }) { Text("No response") }
                }
                OutlinedButton(enabled = !busy, onClick = { adding = false; testSent = false; message = "" },
                    modifier = Modifier.fillMaxWidth()) { Text("Cancel") }
            } else if (selected != null && profile != null) {
                Text(selected.name, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                Text(profile.label, style = MaterialTheme.typography.bodySmall)
                Text("Point the top of the phone at your TV. IR has no feedback from the appliance.", style = MaterialTheme.typography.bodySmall)
                IrKeypad(profile, busy) { send(profile, it, false) }
                if (message.isNotBlank()) Text(message, style = MaterialTheme.typography.bodySmall)
                Text("Extra buttons may differ between TV models.", style = MaterialTheme.typography.bodySmall)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(enabled = !busy, onClick = { draftName = selected.name; rename = true },
                        modifier = Modifier.weight(1f)) { Text("Rename") }
                    OutlinedButton(enabled = !busy, onClick = { remove = true },
                        modifier = Modifier.weight(1f)) { Text("Remove") }
                }
                OutlinedButton(enabled = !busy, onClick = { selectedId = null; message = "" }, modifier = Modifier.fillMaxWidth()) {
                    Text("Change remote")
                }
            } else {
                store.remotes.forEach { remote ->
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.weight(1f)) {
                            Text(remote.name, fontWeight = FontWeight.SemiBold)
                            Text(IrProfiles.find(remote.profileId)?.label ?: "IR TV", style = MaterialTheme.typography.bodySmall)
                        }
                        TextButton(onClick = { selectedId = remote.id; message = "" }) { Text("Open") }
                    }
                }
                Button(enabled = store.remotes.size < 100, onClick = {
                    adding = true; selectedId = null; profileId = IrProfiles.all.first().id
                    name = "TV"; testSent = false; message = ""
                }, modifier = Modifier.fillMaxWidth()) { Text("Add IR TV remote") }
                Text("Air-conditioner profiles will be added separately.", style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
private fun IrKeypad(profile: IrProfile, busy: Boolean, send: (IrKey) -> Unit) {
    @Composable fun Key(key: IrKey, modifier: Modifier = Modifier) {
        if (profile.codes.containsKey(key)) {
            FilledTonalButton(onClick = { send(key) }, enabled = !busy, modifier = modifier,
                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 10.dp)) { Text(key.label) }
        } else Spacer(modifier)
    }
    @Composable fun KeyRow(vararg keys: IrKey) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            keys.forEach { Key(it, Modifier.weight(1f)) }
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        KeyRow(IrKey.POWER, IrKey.MUTE, IrKey.INPUT)
        KeyRow(IrKey.VOL_DOWN, IrKey.VOL_UP)
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Key(IrKey.UP, Modifier.width(84.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Key(IrKey.LEFT, Modifier.width(78.dp))
                Button(enabled = !busy, onClick = { send(IrKey.OK) }, modifier = Modifier.width(78.dp)) { Text("OK") }
                Key(IrKey.RIGHT, Modifier.width(78.dp))
            }
            Key(IrKey.DOWN, Modifier.width(84.dp))
        }
        KeyRow(IrKey.BACK, IrKey.HOME, IrKey.MENU)
        KeyRow(IrKey.CH_DOWN, IrKey.CH_UP)
        if (profile.codes.containsKey(IrKey.PLAY_PAUSE)) Key(IrKey.PLAY_PAUSE, Modifier.fillMaxWidth())
        var numbers by remember { mutableStateOf(false) }
        if (profile.codes.containsKey(IrKey.ZERO)) {
            OutlinedButton(onClick = { numbers = !numbers }, modifier = Modifier.fillMaxWidth()) {
                Text(if (numbers) "Hide number pad" else "Number pad")
            }
            if (numbers) {
                KeyRow(IrKey.ONE, IrKey.TWO, IrKey.THREE)
                KeyRow(IrKey.FOUR, IrKey.FIVE, IrKey.SIX)
                KeyRow(IrKey.SEVEN, IrKey.EIGHT, IrKey.NINE)
                Key(IrKey.ZERO, Modifier.fillMaxWidth())
            }
        }
        KeyRow(IrKey.YOUTUBE, IrKey.NETFLIX)
    }
}
