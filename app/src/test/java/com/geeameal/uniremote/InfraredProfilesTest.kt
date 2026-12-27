package com.geeameal.uniremote

import org.junit.Assert.*
import org.junit.Test

class InfraredProfilesTest {
    private fun bytes(pattern: IntArray): List<Int> {
        assertEquals(67, pattern.size)
        assertEquals(9000, pattern[0])
        assertEquals(4500, pattern[1])
        assertEquals(560, pattern.last())
        val bits = (0 until 32).map { i ->
            assertEquals(560, pattern[2 + i * 2])
            val space = pattern[3 + i * 2]
            assertTrue(space == 560 || space == 1690)
            if (space == 1690) 1 else 0
        }
        return (0 until 4).map { byte ->
            (0 until 8).sumOf { bit -> bits[byte * 8 + bit] shl bit }
        }
    }

    @Test fun devantPowerFrameUsesCapturedWireOrder() {
        val profile = IrProfiles.find("devant-necx")!!
        val code = profile.codes.getValue(IrKey.POWER)
        assertEquals(38_000, code.carrierHz)
        assertEquals(listOf(0x00, 0xbf, 0x0d, 0xf2), bytes(code.pattern()))
    }

    @Test fun allButtonsProduceOneBoundedValidFrame() {
        IrProfiles.all.forEach { profile ->
            assertTrue(profile.codes.containsKey(IrKey.POWER))
            assertTrue(profile.codes.containsKey(IrKey.VOL_UP))
            profile.codes.values.forEach { code ->
                val pattern = code.pattern()
                assertTrue(pattern.all { it > 0 })
                assertTrue(pattern.sum() in 50_000..100_000)
                assertEquals(listOf(code.addressLow, code.addressHigh, code.command, code.command xor 0xff), bytes(pattern))
            }
        }
    }

    @Test fun profilesKeepPlaybackCodesSeparate() {
        assertEquals(0x89, IrProfiles.find("devant-necx")!!.codes.getValue(IrKey.PLAY_PAUSE).command)
        assertEquals(0xca, IrProfiles.find("hisense-32a4hau")!!.codes.getValue(IrKey.PLAY_PAUSE).command)
        assertNull(IrProfiles.find("missing"))
    }
}
