package com.geeameal.uniremote

import org.junit.Assert.*
import org.junit.Test
import org.json.JSONObject
import java.security.KeyPairGenerator
import java.security.Signature
import java.util.Base64

class UpdatePolicyTest {
    private val key = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
    private val publicKey = Base64.getEncoder().encodeToString(key.public.encoded)
    private val payload = JSONObject().apply {
        put("schema", 1); put("applicationId", "com.geeameal.uniremote"); put("channel", "github")
        put("versionCode", 2); put("versionName", "0.2.0"); put("sha256", "a".repeat(64))
    }
    private fun envelope(): JSONObject {
        val bytes = payload.toString().toByteArray()
        val signature = Signature.getInstance("SHA256withRSA").run {
            initSign(key.private); update(bytes); sign()
        }
        return JSONObject().put("payload", Base64.getEncoder().encodeToString(bytes))
            .put("signature", Base64.getEncoder().encodeToString(signature))
    }
    @Test fun validManifestRequiresUpdate() {
        val policy = SignedPolicy.parse(envelope().toString(), publicKey)
        assertTrue(policy.requiresUpdate(1))
        assertFalse(policy.requiresUpdate(2))
        assertFalse(policy.requiresUpdate(3))
        assertEquals("https://github.com/geeameal/UniRemote/releases/tag/v0.2.0", policy.releaseUrl)
    }
    @Test fun tamperedManifestRejected() {
        val altered = envelope()
        payload.put("versionCode", 99)
        altered.put("payload", Base64.getEncoder().encodeToString(payload.toString().toByteArray()))
        assertTrue(runCatching { SignedPolicy.parse(altered.toString(), publicKey) }.isFailure)
    }
    @Test fun wrongChannelRejected() {
        payload.put("channel", "play")
        assertTrue(runCatching { SignedPolicy.parse(envelope().toString(), publicKey) }.isFailure)
    }
    @Test fun rollbackRejected() {
        val current = UpdatePolicy(3, "0.3.0", "a".repeat(64))
        assertFalse(SignedPolicy.accept(UpdatePolicy(2, "0.2.0", "a".repeat(64)), current))
        assertFalse(SignedPolicy.accept(current.copy(sha256 = "b".repeat(64)), current))
        assertTrue(SignedPolicy.accept(current, current))
        assertTrue(SignedPolicy.accept(UpdatePolicy(4, "0.4.0", "a".repeat(64)), current))
    }
}
