package com.geeameal.uniremote

import android.content.Context
import android.hardware.ConsumerIrManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal class InfraredTransmitter(context: Context) {
    private val manager = context.applicationContext.getSystemService(ConsumerIrManager::class.java)
    private val sendLock = Mutex()
    val available: Boolean get() = runCatching { manager?.hasIrEmitter() == true }.getOrDefault(false)

    /** One finite frame, only on explicit user action. No polling or automated transmission. */
    suspend fun send(code: IrCode): String? = withContext(Dispatchers.IO) {
        try {
            sendLock.withLock {
                val emitter = manager ?: return@withLock "No infrared transmitter available."
                if (!emitter.hasIrEmitter()) return@withLock "No infrared transmitter available."
                val ranges = emitter.carrierFrequencies
                if (!ranges.isNullOrEmpty() && ranges.none { code.carrierHz in it.minFrequency..it.maxFrequency })
                    return@withLock "This phone does not report support for the required 38 kHz carrier."
                val pattern = code.pattern()
                require(pattern.all { it > 0 } && pattern.sum() < 2_000_000)
                emitter.transmit(code.carrierHz, pattern)
                null
            }
        } catch (e: CancellationException) { throw e }
        catch (_: SecurityException) { "Android denied infrared transmission." }
        catch (_: Exception) { "The phone could not transmit the infrared signal." }
    }
}
