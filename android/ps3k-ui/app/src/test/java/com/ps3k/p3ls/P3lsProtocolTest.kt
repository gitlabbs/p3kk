package com.ps3k.p3ls

import java.io.ByteArrayInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.*
import org.junit.Test

class P3lsProtocolTest {
    @Test fun serverInfoIsFifteenPlusFourBytesWithVersion34() {
        val p = P3lsProtocol.serverInfo()
        assertEquals(19, p.size)
        val b = ByteBuffer.wrap(p).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(3, b.get().toInt())
        assertEquals(0, b.short.toInt())
        assertEquals(19, b.int)
        assertEquals(0L, b.long)
        assertEquals(34, b.int)
    }

    @Test fun packetRoundTrip() {
        val raw = P3lsProtocol.encode(P3lsProtocol.PacketType.Request, 28, 0x1122334455L, byteArrayOf(1, 2, 3))
        val pk = P3lsProtocol.read(ByteArrayInputStream(raw))!!
        assertEquals(0, pk.type); assertEquals(28, pk.command); assertEquals(0x1122334455L, pk.id)
        assertArrayEquals(byteArrayOf(1, 2, 3), pk.body)
    }

    @Test fun cleanEndGivesNullAndBadSizeThrows() {
        assertNull(P3lsProtocol.read(ByteArrayInputStream(ByteArray(0))))
        val bad = ByteBuffer.allocate(15).order(ByteOrder.LITTLE_ENDIAN).put(0).putShort(0).putInt(3).putLong(0).array()
        try { P3lsProtocol.read(ByteArrayInputStream(bad)); fail() } catch (_: java.io.IOException) {}
        val huge = ByteBuffer.allocate(15).order(ByteOrder.LITTLE_ENDIAN).put(0).putShort(0).putInt(Int.MAX_VALUE).putLong(0).array()
        try { P3lsProtocol.read(ByteArrayInputStream(huge)); fail() } catch (_: java.io.IOException) {}
    }

    @Test fun shortBodyThrowsEof() {
        val raw = P3lsProtocol.encode(P3lsProtocol.PacketType.Request, 0, 1, byteArrayOf(1, 2, 3, 4)).copyOf(17)
        try { P3lsProtocol.read(ByteArrayInputStream(raw)); fail() } catch (_: java.io.EOFException) {}
    }

    @Test fun loginParsing() {
        val body = "name\u0000pw\u0000tok\u0000".toByteArray()
        assertEquals(Triple("name", "pw", "tok"), P3lsProtocol.parseLogin(body))
        assertNull(P3lsProtocol.parseLogin("name\u0000pw\u0000".toByteArray()))
        assertNull(P3lsProtocol.parseLogin("a\u0000b\u0000c".toByteArray()))
    }

    @Test fun loginReplyLayoutMatchesTheClientsReader() {
        val body = P3lsProtocol.loginOk("Player", 7L)
        // Reader order in rpcn_client.cpp login(): u8 error, string, string, s64, four u32 counts.
        var i = 0
        assertEquals(0, body[i++].toInt())
        fun str(): String { val s = i; while (body[i] != 0.toByte()) i++; val r = String(body, s, i - s); i++; return r }
        assertEquals("Player", str())
        assertTrue(str().isNotEmpty())
        val b = ByteBuffer.wrap(body, i, body.size - i).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(7L, b.long)
        repeat(4) { assertEquals(0, b.int) }
        assertEquals(0, b.remaining())
    }
}
