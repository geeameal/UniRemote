package com.geeameal.uniremote

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** Local custom names, preserved across app restarts and in-place upgrades. */
internal class ApplianceNames(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("appliance_names", Context.MODE_PRIVATE)
    private var names by mutableStateOf(prefs.all.mapNotNull { (key, value) ->
        (value as? String)?.let { key to it }
    }.toMap())

    fun display(device: DeviceObservation): String = DeviceNaming.display(device, names)
    fun alias(device: DeviceObservation): String? = DeviceNaming.alias(device, names)
    fun rename(device: DeviceObservation, value: String) {
        val updated = DeviceNaming.change(device, value, names)
        val editor = prefs.edit()
        (names.keys - updated.keys).forEach { editor.remove(it) }
        updated.forEach { (key, name) ->
            if (names[key] != name) editor.putString(key, name)
        }
        editor.apply()
        names = updated
    }
}
