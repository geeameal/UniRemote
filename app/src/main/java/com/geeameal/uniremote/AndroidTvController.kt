package com.geeameal.uniremote

import android.content.Context
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.Closeable
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import javax.net.ssl.SSLException

sealed interface TvRemoteState {
    data object Idle : TvRemoteState
    data class Connecting(val device: DeviceObservation, val stage: String) : TvRemoteState
    data class EnterPin(val device: DeviceObservation) : TvRemoteState
    data class Connected(val device: DeviceObservation, val features: Int, val note: String = "") : TvRemoteState
    data class Failed(val device: DeviceObservation, val note: String, val diagnostic: String = "") : TvRemoteState
}

class AndroidTvController(context: Context, private val scope: CoroutineScope) {
    private val app = context.applicationContext
    private val saved = app.getSharedPreferences("android_tv_pairings", Context.MODE_PRIVATE)
    private val state = MutableStateFlow<TvRemoteState>(TvRemoteState.Idle)
    val ui = state.asStateFlow()
    private val generation = AtomicInteger(0)
    private val active = AtomicReference<Closeable?>(null)
    private var job: Job? = null
    private var pendingPin: CompletableDeferred<String>? = null
    private var commands: Channel<TvKey>? = null

    fun eligible(device: DeviceObservation) =
        device.protocols.contains(TvProtocol.ANDROID_REMOTE) || device.protocols.contains(TvProtocol.GOOGLE_CAST)
    fun isSaved(device: DeviceObservation) = saved.getString(device.address, null) != null
    fun forget(device: DeviceObservation) {
        stop()
        saved.edit().remove(device.address).remove("tls-v2:${device.address}").apply()
    }

    fun connect(device: DeviceObservation) {
        if (!eligible(device)) return
        stop()
        val token = generation.incrementAndGet()
        val pinInput = CompletableDeferred<String>()
        val queue = Channel<TvKey>(16)
        pendingPin = pinInput
        commands = queue
        state.value = TvRemoteState.Connecting(device, "Connecting to TV…")
        fun publish(value: TvRemoteState) {
            synchronized(active) {
                if (generation.get() == token) state.value = value
            }
        }
        fun install(value: Closeable) {
            val previous = synchronized(active) {
                if (generation.get() != token) {
                    value.close()
                    throw CancellationException("Connection replaced")
                }
                active.getAndSet(value)
            }
            previous?.close()
        }
        job = scope.launch(Dispatchers.IO) {
            var owned: Closeable? = null
            var stage = "Client identity"
            try {
                var serverPin = saved.getString(device.address, null)
                // Existing pairings retain their original identity. New pairings use
                // the TLS-capable key alias; no paired TV is silently given a new key.
                val legacyIdentity = serverPin != null && !saved.getBoolean("tls-v2:${device.address}", false)
                val identity = TvIdentity.load(legacy = legacyIdentity)
                if (serverPin == null) {
                    stage = "Pairing TLS (6467)"
                    val pairing = AndroidTvPairing(TvTls.open(app, device.address, identity, null, true), identity)
                    owned = pairing
                    install(pairing)
                    stage = "Pairing protocol negotiation"
                    pairing.begin()
                    stage = "Waiting for TV code"
                    publish(TvRemoteState.EnterPin(device))
                    val code = withTimeout(90_000L) { pinInput.await() }
                    publish(TvRemoteState.Connecting(device, "Verifying TV pairing code…"))
                    stage = "Pairing code verification"
                    serverPin = pairing.complete(code)
                    // Persist only AFTER the TV acknowledges the visually confirmed secret.
                    ensureActive()
                    if (generation.get() != token) throw CancellationException("Connection replaced")
                    check(saved.edit().putString(device.address, serverPin)
                        .putBoolean("tls-v2:${device.address}", true).commit()) { "Could not save verified TV identity" }
                    active.compareAndSet(pairing, null)
                    pairing.close()
                    owned = null
                }
                val verifiedPin = checkNotNull(serverPin)
                publish(TvRemoteState.Connecting(device, "Opening authenticated remote session…"))
                stage = "Remote TLS (6466)"
                val remote = AndroidTvRemote(TvTls.open(app, device.address, identity, verifiedPin, false))
                owned = remote
                install(remote)
                stage = "Remote protocol negotiation or session"
                coroutineScope {
                    val writer = launch(Dispatchers.IO) {
                        for (key in queue) remote.key(key)
                    }
                    try {
                        remote.run(onReady = { features -> publish(TvRemoteState.Connected(device, features)) },
                            onError = {
                                val current = state.value as? TvRemoteState.Connected
                                if (current != null) publish(current.copy(note = "The TV rejected a command."))
                            })
                    } finally {
                        remote.close()
                        writer.cancel()
                    }
                }
                publish(TvRemoteState.Failed(device, "The TV disconnected. Reconnect to continue."))
            } catch (_: TimeoutCancellationException) {
                publish(TvRemoteState.Failed(device, "Pairing code expired. Try pairing again.", "Stage: $stage\nReason: pairing timeout"))
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                val note = when (e) {
                    is ConnectException -> "The TV's Android remote service did not accept a connection. Google Cast alone does not guarantee remote support."
                    is SocketTimeoutException -> "The TV did not reply in time. Keep it awake, check Wi-Fi and retry."
                    is SSLException -> "The TV's secure connection could not be verified. If it was paired before, forget the pairing and try again."
                    is IllegalArgumentException -> e.message ?: "Pairing or protocol verification failed."
                    else -> "Connection ended or pairing could not be completed. Try again."
                }
                publish(TvRemoteState.Failed(device, note, connectionDiagnostic(stage, e)))
            } finally {
                owned?.let {
                    active.compareAndSet(it, null)
                    it.close()
                }
                queue.close()
                pinInput.cancel()
            }
        }
    }

    fun submitPin(code: String): Boolean {
        if (state.value !is TvRemoteState.EnterPin || !code.matches(Regex("[0-9A-Fa-f]{6}"))) return false
        return pendingPin?.complete(code) == true
    }
    fun send(key: TvKey): Boolean {
        val connected = state.value as? TvRemoteState.Connected ?: return false
        val f = connected.features
        if (f and 2 == 0) return false
        if (key == TvKey.POWER && f and 32 == 0) return false
        if (key in setOf(TvKey.VOLUME_UP, TvKey.VOLUME_DOWN, TvKey.MUTE) && f and 64 == 0) return false
        return commands?.trySend(key)?.isSuccess == true
    }
    fun stop() {
        val old = synchronized(active) {
            generation.incrementAndGet()
            state.value = TvRemoteState.Idle
            active.getAndSet(null)
        }
        job?.cancel()
        job = null
        pendingPin?.cancel()
        pendingPin = null
        commands?.close()
        commands = null
        old?.close()
    }
}


// Safe, opt-in diagnostic. Never expose arbitrary peer text, a PIN, a private key,
// certificates, tokens, or a full stack trace. Only classify known error patterns.
internal fun connectionDiagnostic(stage: String, error: Throwable): String {
    val causes = generateSequence(error) { it.cause }.take(6).toList()
    val text = causes.joinToString(" ") { it.message.orEmpty() }.uppercase(java.util.Locale.ROOT)
    val known = listOf(
        "TV CERTIFICATE KEY TOO SMALL" to "TV RSA certificate below minimum key size",
        "TV CERTIFICATE IS NOT RSA" to "Unsupported TV certificate key type",
        "TV CERTIFICATE MISSING" to "TV did not present a certificate",
        "TV IDENTITY CHANGED" to "Saved TV certificate mismatch",
        "CERTIFICATE_EXPIRED" to "Certificate expired",
        "CERTIFICATE EXPIRED" to "Certificate expired",
        "CERTIFICATE_UNKNOWN" to "Peer reported unknown certificate",
        "BAD_CERTIFICATE" to "Peer rejected certificate",
        "UNKNOWN_CA" to "Peer reported unknown certificate issuer",
        "CERTIFICATE_REQUIRED" to "Peer requires a client certificate",
        "HANDSHAKE_FAILURE" to "TLS handshake failure",
        "WRONG_VERSION_NUMBER" to "Unexpected TLS protocol response",
        "PROTOCOL_VERSION" to "TLS protocol version rejected",
        "NO_SHARED_CIPHER" to "No shared TLS cipher",
        "KEYSTORE" to "Android Keystore operation failed",
        "CONNECTION RESET" to "Peer reset connection",
        "CONNECTION REFUSED" to "Remote service refused connection",
        "CLOSED BY PEER" to "Peer closed connection",
        "TIMED OUT" to "Connection or reply timed out"
    )
    val reason = known.firstOrNull { text.contains(it.first) }?.second
        ?: when {
            causes.any { it is java.security.cert.CertificateExpiredException } -> "Certificate expired"
            causes.any { it is java.security.cert.CertificateNotYetValidException } -> "Certificate not yet valid"
            causes.any { it is java.security.cert.CertificateException } -> "Certificate validation failed"
            causes.any { it is java.security.SignatureException } -> "Client cryptographic signature failed"
            causes.any { it is javax.net.ssl.SSLHandshakeException } -> "TLS handshake failed (unspecified alert)"
            causes.any { it is javax.net.ssl.SSLException } -> "TLS protocol failure"
            else -> "Other connection or protocol error"
        }
    val types = causes.joinToString(" → ") { it.javaClass.simpleName.take(60) }
    val attempts = if (error is TvTlsCompatibilityException)
        "\nTLS attempts: default (1.2/1.3), then TLS 1.2 only" else ""
    return "Stage: $stage\nReason: $reason\nError types: $types$attempts"
}
