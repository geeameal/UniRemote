package com.geeameal.uniremote

import org.json.JSONObject
import java.security.KeyFactory
import java.security.Signature
import java.security.spec.X509EncodedKeySpec
import java.util.Base64

data class UpdatePolicy(val versionCode: Int, val versionName: String, val sha256: String) {
    val releaseUrl: String get() = "https://github.com/geeameal/UniRemote/releases/tag/v$versionName"
    fun requiresUpdate(installedCode: Int) = installedCode < versionCode
}

object SignedPolicy {
    fun parse(envelope: String, publicKey: String): UpdatePolicy {
        require(envelope.length <= 32_768)
        val obj = JSONObject(envelope)
        val payload = Base64.getDecoder().decode(obj.getString("payload"))
        val sig = Base64.getDecoder().decode(obj.getString("signature"))
        val key = KeyFactory.getInstance("RSA").generatePublic(
            X509EncodedKeySpec(Base64.getDecoder().decode(publicKey))
        )
        require(Signature.getInstance("SHA256withRSA").run {
            initVerify(key)
            update(payload)
            verify(sig)
        }) { "Invalid update signature" }
        val policy = JSONObject(String(payload, Charsets.UTF_8))
        require(policy.getInt("schema") == 1)
        require(policy.getString("applicationId") == "com.geeameal.uniremote")
        require(policy.getString("channel") == "github")
        val code = policy.getInt("versionCode")
        val name = policy.getString("versionName")
        val digest = policy.getString("sha256")
        require(code > 0 && name.matches(Regex("[0-9]+\\.[0-9]+\\.[0-9]+")))
        require(digest.matches(Regex("[a-f0-9]{64}")))
        return UpdatePolicy(code, name, digest)
    }

    // Reject even correctly signed historical manifests after a newer one was accepted.
    fun accept(candidate: UpdatePolicy, cached: UpdatePolicy?): Boolean =
        cached == null || candidate.versionCode > cached.versionCode || candidate == cached
}
