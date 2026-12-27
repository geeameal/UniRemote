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
    data class Failed(val device: DeviceObservation, val note: String) : TvRemoteState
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
        saved.edit().remove(device.address).apply()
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
            try {
                val identity = TvIdentity.load()
                var serverPin = saved.getString(device.address, null)
                if (serverPin == null) {
                    val pairing = AndroidTvPairing(TvTls.open(app, device.address, identity, null, true), identity)
                    owned = pairing
                    install(pairing)
                    pairing.begin()
                    publish(TvRemoteState.EnterPin(device))
                    val code = withTimeout(90_000L) { pinInput.await() }
                    publish(TvRemoteState.Connecting(device, "Verifying TV pairing code…"))
                    serverPin = pairing.complete(code)
                    // Persist only AFTER the TV acknowledges the visually confirmed secret.
                    ensureActive()
                    if (generation.get() != token) throw CancellationException("Connection replaced")
                    check(saved.edit().putString(device.address, serverPin).commit()) { "Could not save verified TV identity" }
                    active.compareAndSet(pairing, null)
                    pairing.close()
                    owned = null
                }
                val verifiedPin = checkNotNull(serverPin)
                publish(TvRemoteState.Connecting(device, "Opening authenticated remote session…"))
                val remote = AndroidTvRemote(TvTls.open(app, device.address, identity, verifiedPin, false))
                owned = remote
                install(remote)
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
                publish(TvRemoteState.Failed(device, "Pairing code expired. Try pairing again."))
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                val note = when (e) {
                    is ConnectException -> "The TV's Android remote service did not accept a connection. Google Cast alone does not guarantee remote support."
                    is SocketTimeoutException -> "The TV did not reply in time. Keep it awake, check Wi-Fi and retry."
                    is SSLException -> "The TV's secure connection could not be verified. If it was paired before, forget the pairing and try again."
                    is IllegalArgumentException -> e.message ?: "Pairing or protocol verification failed."
                    else -> "Connection ended or pairing could not be completed. Try again."
                }
                publish(TvRemoteState.Failed(device, note))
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
