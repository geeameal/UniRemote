package com.geeameal.uniremote

import org.json.JSONArray
import org.json.JSONObject

internal data class PreviewRelease(val versionCode: Int, val versionName: String, val tag: String, val size: Long) {
    private val base get() = "https://github.com/geeameal/UniRemote/releases/download/$tag"
    val manifestUrl get() = "$base/preview-update.json"
    val apkUrl get() = "$base/UniRemote-dev.apk"
    val releaseUrl get() = "https://github.com/geeameal/UniRemote/releases/tag/$tag"
}

internal data class PreviewUpdate(val release: PreviewRelease, val sha256: String)

internal object PreviewUpdatePolicy {
    const val MAX_APK_BYTES = 128L * 1024 * 1024
    private val tagPattern = Regex("dev-v([0-9]{1,4}\\.[0-9]{1,4}\\.[0-9]{1,4})-b([1-9][0-9]{0,8})")

    fun newest(raw: String, installedCode: Int): PreviewRelease? {
        val releases = JSONArray(raw)
        val candidates = mutableListOf<PreviewRelease>()
        for (i in 0 until releases.length()) {
            val r = releases.optJSONObject(i) ?: continue
            if (r.optBoolean("draft", true) || !r.optBoolean("prerelease", false)) continue
            val tag = r.optString("tag_name")
            val match = tagPattern.matchEntire(tag) ?: continue
            val code = match.groupValues[2].toIntOrNull() ?: continue
            if (code <= installedCode) continue
            val assets = r.optJSONArray("assets") ?: continue
            var size = 0L
            var manifest = false
            for (j in 0 until assets.length()) {
                val asset = assets.optJSONObject(j) ?: continue
                if (asset.optString("state") != "uploaded") continue
                val name = asset.optString("name")
                val expected = "https://github.com/geeameal/UniRemote/releases/download/$tag/$name"
                if (asset.optString("browser_download_url") != expected) continue
                val bytes = asset.optLong("size", 0L)
                if (name == "UniRemote-dev.apk" && bytes in 1L..MAX_APK_BYTES) size = bytes
                if (name == "preview-update.json" && bytes in 1L..16_384L) manifest = true
            }
            if (size > 0 && manifest) candidates += PreviewRelease(code, match.groupValues[1], tag, size)
        }
        return candidates.maxByOrNull { it.versionCode }
    }

    fun manifest(raw: String, release: PreviewRelease): PreviewUpdate {
        require(raw.length <= 16_384)
        val obj = JSONObject(raw)
        require(obj.getInt("schema") == 1)
        require(obj.getString("applicationId") == "com.geeameal.uniremote.dev")
        require(obj.getString("channel") == "development")
        require(obj.getInt("versionCode") == release.versionCode)
        require(obj.getString("versionName") == release.versionName)
        require(obj.getLong("sizeBytes") == release.size)
        val digest = obj.getString("sha256")
        require(digest.matches(Regex("[a-f0-9]{64}")))
        return PreviewUpdate(release, digest)
    }
}
