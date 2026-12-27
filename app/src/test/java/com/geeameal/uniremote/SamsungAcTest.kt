package com.geeameal.uniremote

import org.junit.Assert.*
import org.junit.Test

class SamsungAcTest {
    @Test fun extendedOnMatchesPublicCaptured24DegreeCoolAutoFrame() {
        val bytes = SamsungAc.onState(AcSettings(temperature = 24), true)
        val captured = intArrayOf(0x02,0x92,0x0f,0,0,0,0xf0,0x01,0xd2,0x0f,0,0,0,0,
            0x01,0xe2,0xfe,0x71,0x80,0x11,0xf0)
        assertArrayEquals(captured, bytes)
        assertTrue(SamsungAc.valid(bytes))
    }
    @Test fun extendedOffMatchesCapturedFrame() {
        assertArrayEquals(intArrayOf(0x02,0xb2,0x0f,0,0,0,0xc0,0x01,0xd2,0x0f,0,0,0,0,
            0x01,0x02,0xff,0x71,0x80,0x11,0xc0), SamsungAc.offState())
    }
    @Test fun settingsAndChecksumEncodeAllAllowedModes() {
        for (temp in 16..30) for (mode in AcMode.entries) for (fan in AcFan.entries) {
            val data = SamsungAc.onState(AcSettings(temp, mode, fan, true, true), false)
            assertEquals(14, data.size)
            assertTrue(SamsungAc.valid(data))
            assertEquals(temp - 16, data[11] ushr 4)
            assertEquals(mode.wire, (data[12] ushr 4) and 7)
            assertEquals(4, (data[9] ushr 4) and 7)
            assertEquals(if (mode == AcMode.AUTO) 6 else if (mode == AcMode.DRY) 0 else fan.wire, (data[12] ushr 1) and 7)
            val altered = data.copyOf()
            altered[11] = altered[11] xor 0x10
            assertFalse(SamsungAc.valid(altered))
        }
    }
    @Test fun signalIsBoundedAndUsesLsbFirstWithSevenByteSections() {
        val frame = SamsungAc.onState(AcSettings(), true)
        val signal = SamsungAc.pattern(frame)
        assertEquals(350, signal.size)
        assertEquals(690, signal[0])
        assertEquals(17844, signal[1])
        for (section in 0..2) {
            val offset = 2 + section * 116
            assertEquals(3086, signal[offset]); assertEquals(8864, signal[offset + 1])
            for (byte in 0..6) {
                var decoded = 0
                for (bit in 0..7) {
                    val i = offset + 2 + 2 * (byte * 8 + bit)
                    assertEquals(586, signal[i])
                    assertTrue(signal[i + 1] == 1432 || signal[i + 1] == 436)
                    if (signal[i + 1] == 1432) decoded = decoded or (1 shl bit)
                }
                assertEquals(frame[section * 7 + byte], decoded)
            }
        }
        assertTrue(signal.all { it > 0 })
        assertTrue(signal.sum() < 2_000_000)
    }
    @Test fun existingTvProfileIdsRemainSupported() {
        assertTrue(IrCatalog.supported("devant-necx"))
        assertTrue(IrCatalog.supported("hisense-32a4hau"))
        assertTrue(IrCatalog.entries.any { it.appliance == IrAppliance.AC && it.brand == "Samsung" })
    }
}
