package com.geeameal.uniremote

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class PreviewUpdatePolicyTest {
    private fun release(code: Int, version: String, draft: Boolean = false,
        prerelease: Boolean = true, validUrl: Boolean = true): JSONObject {
        val tag = "dev-v$version-b$code"
        val url = "https://github.com/geeameal/UniRemote/releases/download/$tag"
        fun asset(name: String, size: Long) = JSONObject()
            .put("name", name).put("size", size).put("state", "uploaded")
            .put("browser_download_url", if (validUrl) "$url/$name" else "https://example.com/$name")
        return JSONObject().put("tag_name", tag).put("draft", draft).put("prerelease", prerelease)
            .put("assets", JSONArray().put(asset("UniRemote-dev.apk", 123456)).put(asset("preview-update.json", 100)))
    }
    @Test fun selectsLatestDevelopmentCodeOnly() {
        val json = JSONArray().put(release(9, "0.1.8")).put(release(8, "0.1.7"))
            .put(release(11, "0.2.0", draft = true)).put(release(12, "0.2.1", prerelease = false))
            .put(release(13, "0.2.2", validUrl = false))
        assertEquals(9, PreviewUpdatePolicy.newest(json.toString(), 7)?.versionCode)
        assertNull(PreviewUpdatePolicy.newest(json.toString(), 9))
    }
    @Test fun validatesChannelVersionAndDigest() {
        val candidate = PreviewUpdatePolicy.newest(JSONArray().put(release(8, "0.1.7")).toString(), 7)!!
        val manifest = JSONObject().put("schema", 1).put("applicationId", "com.geeameal.uniremote.dev")
            .put("channel", "development").put("versionCode", 8).put("versionName", "0.1.7")
            .put("sizeBytes", 123456).put("sha256", "a".repeat(64))
        assertEquals("a".repeat(64), PreviewUpdatePolicy.manifest(manifest.toString(), candidate).sha256)
        assertThrows(Exception::class.java) { PreviewUpdatePolicy.manifest(manifest.put("versionCode", 6).toString(), candidate) }
        assertThrows(Exception::class.java) { PreviewUpdatePolicy.manifest(manifest.put("versionCode", 8).put("channel", "github").toString(), candidate) }
    }
}
