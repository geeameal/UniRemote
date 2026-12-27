package com.geeameal.uniremote

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.URL
import javax.net.ssl.HttpsURLConnection

sealed interface Gate {
    data object Checking : Gate
    data class Ready(val note: String) : Gate
    data class Required(val policy: UpdatePolicy) : Gate
    data class Unverified(val note: String) : Gate
}

class UpdateRepository(context: Context) {
    private val prefs = context.getSharedPreferences("verified_update_policy", Context.MODE_PRIVATE)
    private val endpoint = "https://github.com/geeameal/UniRemote/releases/latest/download/update-github.json"

    private fun cached(): UpdatePolicy? = prefs.getString("envelope", null)?.let {
        runCatching { SignedPolicy.parse(it, BuildConfig.UPDATE_KEY) }.getOrNull()
    }

    suspend fun check(): Gate = withContext(Dispatchers.IO) {
        if (BuildConfig.DEBUG) {
            return@withContext Gate.Ready("Development preview • production update enforcement is disabled")
        }
        val previous = cached()
        val current = try {
            val raw = fetch()
            val candidate = SignedPolicy.parse(raw, BuildConfig.UPDATE_KEY)
            check(SignedPolicy.accept(candidate, previous)) { "Historical update manifest rejected" }
            check(prefs.edit().putString("envelope", raw).commit()) { "Could not persist update policy" }
            candidate
        } catch (e: Exception) {
            if (previous == null) {
                return@withContext Gate.Unverified("Connect to the internet and retry. A verified release policy is required on first use.")
            }
            return@withContext if (previous.requiresUpdate(BuildConfig.VERSION_CODE)) Gate.Required(previous)
                else Gate.Ready("Offline • last verified release policy in use")
        }
        if (current.requiresUpdate(BuildConfig.VERSION_CODE)) Gate.Required(current)
        else Gate.Ready("Release policy verified")
    }

    private fun fetch(): String {
        val conn = URL(endpoint).openConnection() as HttpsURLConnection
        conn.connectTimeout = 5000
        conn.readTimeout = 5000
        conn.useCaches = false
        conn.setRequestProperty("Cache-Control", "no-cache")
        try {
            check(conn.responseCode == 200) { "Release policy unavailable" }
            return conn.inputStream.use { stream ->
                val buffer = ByteArray(4096)
                val out = java.io.ByteArrayOutputStream()
                while (true) {
                    val n = stream.read(buffer)
                    if (n < 0) break
                    check(out.size() + n <= 32_768) { "Manifest too large" }
                    out.write(buffer, 0, n)
                }
                out.toString("UTF-8")
            }
        } finally {
            conn.disconnect()
        }
    }
}
