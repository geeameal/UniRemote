package com.geeameal.uniremote

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

internal data class SavedIrRemote(val id: String, val name: String, val profileId: String)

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
            if (id.isBlank() || name.isBlank() || IrProfiles.find(profile) == null) null
            else SavedIrRemote(id, name, profile)
        }.distinctBy { it.id }
    }.getOrDefault(emptyList())

    private fun write(next: List<SavedIrRemote>) {
        val records = JSONArray()
        next.forEach { records.put(JSONObject().put("id", it.id).put("name", it.name).put("profile", it.profileId)) }
        prefs.edit().putString("records", records.toString()).apply()
        remotes = next
    }

    fun add(name: String, profile: IrProfile): SavedIrRemote? {
        val normalized = DeviceNaming.normalize(name)
        if (normalized.isEmpty() || remotes.size >= 100 || IrProfiles.find(profile.id) == null) return null
        val remote = SavedIrRemote(UUID.randomUUID().toString(), normalized, profile.id)
        write(remotes + remote)
        return remote
    }

    fun rename(id: String, name: String) {
        val normalized = DeviceNaming.normalize(name)
        if (normalized.isBlank()) return
        write(remotes.map { if (it.id == id) it.copy(name = normalized) else it })
    }

    fun remove(id: String) = write(remotes.filterNot { it.id == id })
}
