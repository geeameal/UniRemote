package com.geeameal.uniremote

/** Standard NEC 38 kHz, 32-bit LSB-first transmission. */
internal data class IrCode(val addressLow: Int, val addressHigh: Int, val command: Int) {
    init { require(listOf(addressLow, addressHigh, command).all { it in 0..255 }) }
    val carrierHz = 38_000

    fun pattern(): IntArray {
        val bytes = intArrayOf(addressLow, addressHigh, command, command xor 0xff)
        val durations = ArrayList<Int>(67)
        durations += 9000
        durations += 4500
        bytes.forEach { value ->
            for (bit in 0 until 8) {
                durations += 560
                durations += if (value and (1 shl bit) != 0) 1690 else 560
            }
        }
        durations += 560
        return durations.toIntArray()
    }
}

internal enum class IrKey(val label: String) {
    POWER("Power"), MUTE("Mute"), VOL_UP("Vol +"), VOL_DOWN("Vol −"),
    CH_UP("CH +"), CH_DOWN("CH −"), UP("↑"), DOWN("↓"), LEFT("←"), RIGHT("→"), OK("OK"),
    BACK("Back"), HOME("Home"), MENU("Menu"), INPUT("Input"), PLAY_PAUSE("Play/Pause"),
    YOUTUBE("YouTube"), NETFLIX("Netflix"),
    ZERO("0"), ONE("1"), TWO("2"), THREE("3"), FOUR("4"), FIVE("5"),
    SIX("6"), SEVEN("7"), EIGHT("8"), NINE("9")
}

internal data class IrProfile(
    val id: String,
    val label: String,
    val description: String,
    val codes: Map<IrKey, IrCode>
)

/**
 * Captured command data provided under CC0 1.0 by Flipper-IRDB contributors.
 * See IR-SOURCES.md for exact source files and scope. These are candidate profiles;
 * a shared IR address does not certify compatibility with any particular model.
 */
internal object IrProfiles {
    private fun necExt(vararg commands: Pair<IrKey, Int>) =
        commands.associate { (key, value) -> key to IrCode(0x00, 0xbf, value) }

    private val devant = necExt(
        IrKey.POWER to 0x0d, IrKey.MUTE to 0x0e,
        IrKey.VOL_UP to 0x44, IrKey.VOL_DOWN to 0x43,
        IrKey.UP to 0x16, IrKey.DOWN to 0x17, IrKey.LEFT to 0x19,
        IrKey.RIGHT to 0x18, IrKey.OK to 0x15, IrKey.BACK to 0x48,
        IrKey.PLAY_PAUSE to 0x89, IrKey.YOUTUBE to 0xaa, IrKey.NETFLIX to 0x2d
    )

    // Core Devant signals plus additional buttons from the matching-address
    // Hisense 32A4HAU capture. Keep the Devant-specific Play/Pause code.
    private val extended = devant + necExt(
        IrKey.INPUT to 0x12, IrKey.CH_UP to 0x4a, IrKey.CH_DOWN to 0x4b,
        IrKey.HOME to 0x20, IrKey.MENU to 0x14,
        IrKey.ZERO to 0x00, IrKey.ONE to 0x01, IrKey.TWO to 0x02, IrKey.THREE to 0x03,
        IrKey.FOUR to 0x04, IrKey.FIVE to 0x05, IrKey.SIX to 0x06, IrKey.SEVEN to 0x07,
        IrKey.EIGHT to 0x08, IrKey.NINE to 0x09
    )

    val all = listOf(
        IrProfile("devant-necx", "Devant / Hisense", "Devant capture + extra Hisense candidate buttons", extended),
        IrProfile("hisense-32a4hau", "Hisense 32A4HAU", "Alternate playback code; same NEC extended address",
            extended + necExt(IrKey.PLAY_PAUSE to 0xca))
    )

    fun find(id: String): IrProfile? = all.firstOrNull { it.id == id }
}
