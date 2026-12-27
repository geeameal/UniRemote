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
    var appliance by remember { mutableStateOf<IrAppliance?>(null) }
    var brand by remember { mutableStateOf<String?>(null) }
    var entry by remember { mutableStateOf<IrCatalogEntry?>(null) }
    var name by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var testSent by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    var rename by remember { mutableStateOf(false) }
    var remove by remember { mutableStateOf(false) }
    var draftName by remember { mutableStateOf("") }
    var acDraft by remember { mutableStateOf(AcSettings()) }
    val selected = store.remotes.firstOrNull { it.id == selectedId }

    fun transmit(frequency: Int, pattern: IntArray, label: String, testing: Boolean, afterSend: () -> Unit = {}) {
        if (busy || !hasIr) return
        busy = true
        message = "Sending ${label}…"
        scope.launch {
            try {
                val error = sender.sendPattern(frequency, pattern)
                message = if (error != null) error else if (testing)
                    "${label} signal sent. Did the appliance respond?" else "${label} signal sent. Check the appliance."
                if (error == null) {
                    if (testing) testSent = true
                    afterSend()
                }
            } finally { busy = false }
        }
    }

    fun sendTv(profile: IrProfile, key: IrKey, testing: Boolean) {
        val code = profile.codes[key] ?: return
        transmit(code.carrierHz, code.pattern(), key.label, testing)
    }

    fun sendAc(settings: AcSettings, extended: Boolean, off: Boolean, testing: Boolean, remoteId: String? = null) {
        val data = if (off) SamsungAc.offState() else SamsungAc.onState(settings, extended)
        val label = if (off) "Power off" else if (extended) "Power on" else "${settings.temperature}°C ${settings.mode.label}"
        transmit(SamsungAc.FREQUENCY, SamsungAc.pattern(data), label, testing) {
            if (remoteId != null && !off) store.saveAcSettings(remoteId, settings)
        }
    }

    fun resetTest() { testSent = false; message = "" }
    fun backFromModel() { entry = null; resetTest() }
    fun startAdd() {
        selectedId = null
        adding = true
        appliance = null
        brand = null
        entry = null
        name = ""
        acDraft = AcSettings()
        resetTest()
    }
    if (rename && selected != null) {
        AlertDialog(onDismissRequest = { rename = false }, title = { Text("Rename IR remote") },
            text = { OutlinedTextField(draftName, { draftName = it.take(DeviceNaming.MAX_LENGTH) },
                singleLine = true, label = { Text("Device name") }) },
            confirmButton = { TextButton(enabled = DeviceNaming.normalize(draftName).isNotEmpty(), onClick = {
                store.rename(selected.id, draftName); rename = false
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
            } else if (adding) {
                val chosenType = appliance
                val chosenBrand = brand
                val chosenEntry = entry
                when {
                    chosenType == null -> {
                        Text("Choose appliance", style = MaterialTheme.typography.titleMedium)
                        IrAppliance.entries.forEach { type ->
                            Button(onClick = { appliance = type }, modifier = Modifier.fillMaxWidth()) { Text(type.label) }
                        }
                    }
                    chosenBrand == null -> {
                        Text("${chosenType.label} • Choose brand", style = MaterialTheme.typography.titleMedium)
                        IrCatalog.entries.filter { it.appliance == chosenType }.map { it.brand }.distinct().forEach { option ->
                            Button(onClick = { brand = option }, modifier = Modifier.fillMaxWidth()) { Text(option) }
                        }
                        OutlinedButton(onClick = { appliance = null }, modifier = Modifier.fillMaxWidth()) { Text("Back") }
                    }
                    chosenEntry == null -> {
                        Text("${chosenBrand} • Choose model or profile", style = MaterialTheme.typography.titleMedium)
                        Text("Use the compatible or model-unknown option if your exact model is not listed.", style = MaterialTheme.typography.bodySmall)
                        IrCatalog.entries.filter { it.appliance == chosenType && it.brand == chosenBrand }.forEach { option ->
                            OutlinedButton(onClick = {
                                entry = option
                                name = "${option.brand} ${option.appliance.label}"
                                acDraft = AcSettings()
                                resetTest()
                            }, modifier = Modifier.fillMaxWidth()) { Text(option.model) }
                        }
                        OutlinedButton(onClick = { brand = null; resetTest() }, modifier = Modifier.fillMaxWidth()) { Text("Back") }
                    }
                    else -> {
                        Text("${chosenEntry.brand} • ${chosenEntry.model}", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        Text("Point the top of your phone at the appliance.", style = MaterialTheme.typography.bodySmall)
                        if (chosenEntry.appliance == IrAppliance.AC) {
                            Text("With the AC already on, test a different temperature. This sends Cool + Auto fan + swing off; it does not cycle power.", style = MaterialTheme.typography.bodySmall)
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                                OutlinedButton(enabled = !busy && acDraft.temperature > 16, onClick = {
                                    acDraft = acDraft.copy(temperature = acDraft.temperature - 1); resetTest()
                                }) { Text("−") }
                                Text("${acDraft.temperature}°C", style = MaterialTheme.typography.headlineSmall)
                                OutlinedButton(enabled = !busy && acDraft.temperature < 30, onClick = {
                                    acDraft = acDraft.copy(temperature = acDraft.temperature + 1); resetTest()
                                }) { Text("+") }
                            }
                            Button(enabled = !busy, onClick = { sendAc(acDraft, false, false, true) }, modifier = Modifier.fillMaxWidth()) {
                                Text("Test ${acDraft.temperature}°C")
                            }
                        } else {
                            val tv = IrProfiles.find(chosenEntry.profileId)
                            if (tv != null) {
                                Button(onClick = { sendTv(tv, IrKey.VOL_UP, true) }, enabled = !busy,
                                    modifier = Modifier.fillMaxWidth()) { Text("Test volume +") }
                                OutlinedButton(onClick = { sendTv(tv, IrKey.POWER, true) }, enabled = !busy,
                                    modifier = Modifier.fillMaxWidth()) { Text("Test power") }
                            }
                        }
                        if (message.isNotBlank()) Text(message, style = MaterialTheme.typography.bodySmall)
                        if (testSent) {
                            OutlinedTextField(value = name, onValueChange = { name = it.take(DeviceNaming.MAX_LENGTH) },
                                singleLine = true, label = { Text("Device name") }, modifier = Modifier.fillMaxWidth())
                            Button(enabled = !busy && DeviceNaming.normalize(name).isNotEmpty(), onClick = {
                                store.add(name, chosenEntry, acDraft)?.let {
                                    selectedId = it.id; adding = false; resetTest()
                                }
                            }, modifier = Modifier.fillMaxWidth()) { Text("Appliance responded – save remote") }
                            TextButton(enabled = !busy, onClick = {
                                testSent = false; message = "No response confirmed. Check aim, distance, or profile."
                            }) { Text("No response") }
                        }
                        OutlinedButton(enabled = !busy, onClick = { backFromModel() }, modifier = Modifier.fillMaxWidth()) { Text("Change model") }
                    }
                }
                OutlinedButton(enabled = !busy, onClick = { adding = false; resetTest() },
                    modifier = Modifier.fillMaxWidth()) { Text("Cancel") }
            } else if (selected != null) {
                Text(selected.name, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                Text(IrCatalog.label(selected.profileId), style = MaterialTheme.typography.bodySmall)
                if (selected.profileId == SamsungAc.PROFILE_ID) {
                    SamsungAcPanel(selected, busy, { settings, extended, off ->
                        sendAc(settings, extended, off, false, selected.id)
                    })
                } else {
                    IrProfiles.find(selected.profileId)?.let { tv ->
                        Text("Point the top of the phone toward the TV.", style = MaterialTheme.typography.bodySmall)
                        IrKeypad(tv, busy) { sendTv(tv, it, false) }
                        Text("Extra buttons may differ between TV models.", style = MaterialTheme.typography.bodySmall)
                    }
                }
                if (message.isNotBlank()) Text(message, style = MaterialTheme.typography.bodySmall)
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
                            Text(IrCatalog.label(remote.profileId), style = MaterialTheme.typography.bodySmall)
                        }
                        TextButton(onClick = { selectedId = remote.id; message = "" }) { Text("Open") }
                    }
                }
                Button(enabled = store.remotes.size < 100, onClick = { startAdd() }, modifier = Modifier.fillMaxWidth()) {
                    Text("Add appliance")
                }
            }
        }
    }
}

@Composable
private fun SamsungAcPanel(remote: SavedIrRemote, busy: Boolean, send: (AcSettings, Boolean, Boolean) -> Unit) {
    var settings by remember(remote.id) { mutableStateOf(remote.settings) }
    Text("Requested settings", style = MaterialTheme.typography.titleMedium)
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
        FilledTonalButton(enabled = !busy && settings.temperature > 16,
            onClick = { settings = settings.copy(temperature = settings.temperature - 1) }) { Text("−") }
        Text("${settings.temperature}°C", style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold)
        FilledTonalButton(enabled = !busy && settings.temperature < 30,
            onClick = { settings = settings.copy(temperature = settings.temperature + 1) }) { Text("+") }
    }
    Text("Mode", style = MaterialTheme.typography.titleSmall)
    AcMode.entries.chunked(2).forEach { row ->
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            row.forEach { mode ->
                FilterChip(selected = mode == settings.mode, enabled = !busy,
                    onClick = { settings = settings.copy(mode = mode) }, label = { Text(mode.label) }, modifier = Modifier.weight(1f))
            }
        }
    }
    if (settings.mode != AcMode.AUTO && settings.mode != AcMode.DRY) {
        Text("Fan", style = MaterialTheme.typography.titleSmall)
        AcFan.entries.chunked(2).forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { fan ->
                    FilterChip(selected = fan == settings.fan, enabled = !busy,
                        onClick = { settings = settings.copy(fan = fan) }, label = { Text(fan.label) }, modifier = Modifier.weight(1f))
                }
            }
        }
    } else Text("Fan: automatic in this mode", style = MaterialTheme.typography.bodySmall)
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text("Vertical swing", Modifier.weight(1f))
        Switch(checked = settings.vertical, enabled = !busy, onCheckedChange = { settings = settings.copy(vertical = it) })
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text("Horizontal swing", Modifier.weight(1f))
        Switch(checked = settings.horizontal, enabled = !busy, onCheckedChange = { settings = settings.copy(horizontal = it) })
    }
    Button(enabled = !busy, onClick = { send(settings, false, false) }, modifier = Modifier.fillMaxWidth()) { Text("Send settings to running AC") }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(enabled = !busy, onClick = { send(settings, true, false) }, modifier = Modifier.weight(1f)) { Text("Power on") }
        OutlinedButton(enabled = !busy, onClick = { send(settings, true, true) }, modifier = Modifier.weight(1f)) { Text("Power off") }
    }
    Text("The phone cannot read the actual AC state. Avoid rapid power cycling. Timer, WindFree and other special features are not implemented yet.", style = MaterialTheme.typography.bodySmall)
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
