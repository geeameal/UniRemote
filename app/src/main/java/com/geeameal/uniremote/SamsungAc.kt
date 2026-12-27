package com.geeameal.uniremote

/** A/C settings are a requested state, not a reading from the appliance. */
internal enum class AcMode(val label: String, val wire: Int) { AUTO("Auto", 0), COOL("Cool", 1), DRY("Dry", 2), FAN("Fan", 3) }
internal enum class AcFan(val label: String, val wire: Int) { AUTO("Auto", 0), LOW("Low", 2), MEDIUM("Medium", 4), HIGH("High", 5) }

internal data class AcSettings(
    val temperature: Int = 21,
    val mode: AcMode = AcMode.COOL,
    val fan: AcFan = AcFan.AUTO,
    val vertical: Boolean = false,
    val horizontal: Boolean = false
) {
    init { require(temperature in 16..30) }
}

/**
 * Samsung A/C 112/168-bit state protocol, implemented from published wire-format
 * facts and checked against captured frames. See IR-SOURCES.md.
 */
internal object SamsungAc {
    const val PROFILE_ID = "samsung-ac-standard"
    const val FREQUENCY = 38_000

    private fun checksumPart(data: IntArray, offset: Int): Int {
        val payload = intArrayOf(data[offset], data[offset + 1] and 0x0f,
            data[offset + 2] and 0xf0, data[offset + 3], data[offset + 4],
            data[offset + 5], data[offset + 6])
        return 255 - payload.sumOf { Integer.bitCount(it) }
    }

    private fun finish(data: IntArray): IntArray {
        for (offset in data.indices step 7) {
            val sum = checksumPart(data, offset)
            data[offset + 1] = (data[offset + 1] and 0x0f) or ((sum and 0x0f) shl 4)
            data[offset + 2] = (data[offset + 2] and 0xf0) or (sum ushr 4)
        }
        return data
    }

    fun valid(data: IntArray): Boolean {
        if (data.size != 14 && data.size != 21 || data.any { it !in 0..255 }) return false
        return (data.indices step 7).all { i ->
            val expected = ((data[i + 2] and 0x0f) shl 4) or (data[i + 1] ushr 4)
            checksumPart(data, i) == expected
        }
    }

    /** ON settings frame. Explicit power changes use the extended 3-section form. */
    fun onState(settings: AcSettings, extended: Boolean): IntArray {
        val airflow = when {
            settings.vertical && settings.horizontal -> 4
            settings.vertical -> 2
            settings.horizontal -> 3
            else -> 7
        }
        val speed = when (settings.mode) {
            AcMode.AUTO -> 6
            AcMode.DRY -> 0
            else -> settings.fan.wire
        }
        val first = intArrayOf(2, 2, 0, 0, 0, 0, 0xf0)
        val climate = intArrayOf(1, 2, 0x80 or (airflow shl 4), 0x71,
            (settings.temperature - 16) shl 4, 1 or (speed shl 1) or (settings.mode.wire shl 4), 0xf0)
        val middle = intArrayOf(1, 2, 0, 0, 0, 0, 0)
        return finish(if (extended) first + middle + climate else first + climate)
    }

    /** Known captured Samsung extended OFF frame (does not toggle power). */
    fun offState(): IntArray = finish(
        intArrayOf(0x02, 0x02, 0x00, 0, 0, 0, 0xc0,
            0x01, 0x02, 0x00, 0, 0, 0, 0,
            0x01, 0x02, 0xf0, 0x71, 0x80, 0x11, 0xc0)
    )

    /** One finite 38 kHz signal. Every section carries seven bytes, LSB first. */
    fun pattern(data: IntArray): IntArray {
        require(valid(data))
        val pulses = ArrayList<Int>(2 + 116 * (data.size / 7))
        pulses.add(690)
        pulses.add(17844)
        for (group in data.asList().chunked(7)) {
            pulses.add(3086)
            pulses.add(8864)
            group.forEach { byte ->
                repeat(8) { bit ->
                    pulses.add(586)
                    pulses.add(if ((byte ushr bit) and 1 == 1) 1432 else 436)
                }
            }
            pulses.add(586)
            pulses.add(2886)
        }
        // Only one frame is sent; leave the documented idle gap at the end.
        pulses[pulses.lastIndex] = 100_000
        return pulses.toIntArray()
    }
}

internal enum class IrAppliance(val label: String) { TV("TV"), AC("Air conditioner") }

internal data class IrCatalogEntry(val profileId: String, val appliance: IrAppliance, val brand: String, val model: String)

internal object IrCatalog {
    val entries = listOf(
        IrCatalogEntry("devant-necx", IrAppliance.TV, "Devant", "Compatible / model unknown"),
        IrCatalogEntry("hisense-32a4hau", IrAppliance.TV, "Hisense", "32A4HAU / compatible"),
        IrCatalogEntry(SamsungAc.PROFILE_ID, IrAppliance.AC, "Samsung", "Standard Samsung AC / model unknown"),
        IrCatalogEntry(SamsungAc.PROFILE_ID, IrAppliance.AC, "Samsung", "AR12TXEAAWKNEU"),
        IrCatalogEntry(SamsungAc.PROFILE_ID, IrAppliance.AC, "Samsung", "AR12NXCXAWKXEU"),
        IrCatalogEntry(SamsungAc.PROFILE_ID, IrAppliance.AC, "Samsung", "DB93-14195A remote"),
        IrCatalogEntry(SamsungAc.PROFILE_ID, IrAppliance.AC, "Samsung", "DB96-24901C remote")
    )
    fun supported(id: String) = id == SamsungAc.PROFILE_ID || IrProfiles.find(id) != null
    fun label(id: String) = if (id == SamsungAc.PROFILE_ID) "Samsung air conditioner" else IrProfiles.find(id)?.label ?: "IR device"
}
