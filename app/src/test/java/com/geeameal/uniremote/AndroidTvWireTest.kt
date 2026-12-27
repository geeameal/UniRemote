package com.geeameal.uniremote

import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.math.BigInteger
import java.security.MessageDigest

class AndroidTvWireTest {
    @Test fun keyFrameUsesRemoteKeyInjectAndShortDirection() {
        val bytes = TvWire.key(24)
        assertArrayEquals(byteArrayOf(0x52, 4, 8, 24, 16, 3), bytes)
        val sink = ByteArrayOutputStream()
        TvWire.send(sink, bytes)
        assertEquals(6, sink.toByteArray()[0].toInt())
        val decoded = TvWire.receive(ByteArrayInputStream(sink.toByteArray())).nested(10)
        assertEquals(24, decoded.int(1))
        assertEquals(3, decoded.int(2))
    }
    @Test fun pairingRequestProtocolAndEncoding() {
        val msg = TvWire.parse(TvWire.pairingRequest())
        assertEquals(2, msg.int(1))
        assertEquals(200, msg.int(2))
        assertEquals("atvremote", String(msg.nested(10).blobs.getValue(1)))
        val options = TvWire.parse(TvWire.options()).nested(20)
        assertEquals(1, options.int(3))
        assertEquals(3, options.nested(1).int(1))
        assertEquals(6, options.nested(1).int(2))
    }
    @Test fun pinSecretUsesUnsignedRsaIntegersAndCodeSuffix() {
        val cMod = BigInteger("80", 16)
        val cExp = BigInteger("10001", 16)
        val sMod = BigInteger("ff", 16)
        val sExp = BigInteger("03", 16)
        val hash = MessageDigest.getInstance("SHA-256").digest(byteArrayOf(0x80.toByte(), 1,0,1,0xff.toByte(),3,0xAB.toByte(),0xCD.toByte()))
        val code = "%02XABCD".format(hash[0].toInt() and 255)
        assertArrayEquals(hash, TvWire.pinSecret(cMod,cExp,sMod,sExp,code))
        val wrong = "%02XABCD".format((hash[0].toInt() xor 1) and 255)
        assertTrue(runCatching { TvWire.pinSecret(cMod,cExp,sMod,sExp,wrong) }.isFailure)
    }
    @Test fun rejectOversizeFramesAndBadPairingStatus() {
        assertTrue(runCatching { TvWire.receive(ByteArrayInputStream(TvWire.varint(65537))) }.isFailure)
        val rejected = TvWire.parse(TvWire.message(TvWire.num(2,402),TvWire.bytes(41,byteArrayOf())))
        assertTrue(runCatching { TvWire.checkPairing(rejected,41) }.isFailure)
        val ack = TvWire.parse(TvWire.pairing(41,byteArrayOf()))
        TvWire.checkPairing(ack,41)
    }
}
