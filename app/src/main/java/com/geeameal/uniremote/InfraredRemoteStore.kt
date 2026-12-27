package com.geeameal.uniremote

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

internal data class SavedIrRemote(
    val id: String, val name: String, val profileId: String,
    val modelLabel: String = "", val settings: AcSettings = AcSettings()
)

internal class InfraredRemoteStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("infrared_remotes", Context.MODE_PRIVATE)
    var remotes by mutableStateOf(read())
        private set

    private fun read(): List<SavedIrRemote> = runCatching {
        val records = JSONArray(prefs.getString("records", "[]"))
        (0 until minOf(records.length(), 100)).mapNotNull { i ->
            val row = records.optJSONObject(i) ?: return@mapNotNull null
            val id = row.optString("id")
            val name = DeviceNaming.normalize(row.optString("name"))
            val profile = row.optString("profile")
            val settings = AcSettings(
                row.optInt("temperature", 21).coerceIn(16, 30),
                AcMode.entries.firstOrNull { it.name == row.optString("mode") } ?: AcMode.COOL,
                AcFan.entries.firstOrNull { it.name == row.optString("fan") } ?: AcFan.AUTO,
                row.optBoolean("vertical"), row.optBoolean("horizontal")
            )
            if (id.isBlank() || name.isBlank() || !IrCatalog.supported(profile)) null
            else SavedIrRemote(id, name, profile, row.optString("model"), settings)
        }.distinctBy { it.id }
    }.getOrDefault(emptyList())

    private fun write(next: List<SavedIrRemote>) {
        val records = JSONArray()
        next.forEach { remote ->
            val fields = JSONObject().put("id", remote.id).put("name", remote.name)
                .put("profile", remote.profileId).put("model", remote.modelLabel)
            if (remote.profileId == SamsungAc.PROFILE_ID) fields
                .put("temperature", remote.settings.temperature).put("mode", remote.settings.mode.name)
                .put("fan", remote.settings.fan.name).put("vertical", remote.settings.vertical)
                .put("horizontal", remote.settings.horizontal)
            records.put(fields)
        }
        prefs.edit().putString("records", records.toString()).apply()
        remotes = next
    }

    fun add(name: String, entry: IrCatalogEntry, settings: AcSettings = AcSettings()): SavedIrRemote? {
        val normalized = DeviceNaming.normalize(name)
        if (normalized.isEmpty() || remotes.size >= 100 || !IrCatalog.supported(entry.profileId)) return null
        val remote = SavedIrRemote(UUID.randomUUID().toString(), normalized, entry.profileId, entry.model, settings)
        write(remotes + remote)
        return remote
    }

    fun rename(id: String, name: String) {
        val normalized = DeviceNaming.normalize(name)
        if (normalized.isBlank()) return
        write(remotes.map { if (it.id == id) it.copy(name = normalized) else it })
    }

    fun saveAcSettings(id: String, settings: AcSettings) = write(remotes.map {
        if (it.id == id && it.profileId == SamsungAc.PROFILE_ID) it.copy(settings = settings) else it
    })

    fun remove(id: String) = write(remotes.filterNot { it.id == id })
}
