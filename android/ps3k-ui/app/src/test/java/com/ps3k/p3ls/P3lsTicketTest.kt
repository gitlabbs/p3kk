package com.ps3k.p3ls

import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.*
import org.junit.Test

class P3lsTicketTest {
    // Разбор по тем же правилам, что у ticket::parse в ядре.
    private fun nodes(b: ByteArray, from: Int, to: Int): List<Triple<Int, Int, Int>> {
        val r = ArrayList<Triple<Int, Int, Int>>(); var i = from
        while (i < to) {
            val id = ((b[i].toInt() and 0xFF) shl 8) or (b[i + 1].toInt() and 0xFF)
            val len = ((b[i + 2].toInt() and 0xFF) shl 8) or (b[i + 3].toInt() and 0xFF)
            r.add(Triple(id, i + 4, len)); i += 4 + len
        }
        assertEquals(to, i); return r
    }

    @Test fun layoutMatchesWhatTheCoreExpects() {
        val t = P3lsTicket.build("player", 5, "IV0001-NPXX00000_00", 1000)
        val bb = ByteBuffer.wrap(t).order(ByteOrder.BIG_ENDIAN)
        assertEquals(0x21010000, bb.getInt(0))
        assertEquals(t.size - 8, bb.getInt(4))
        val top = nodes(t, 8, t.size)
        assertEquals(listOf(0x3000, 0x3002), top.map { it.first })
        val sub = nodes(t, top[0].second, top[0].second + top[0].third)
        assertTrue(sub.size >= 12)
        assertEquals(listOf(8, 1, 7, 7, 2, 4, 8, 4, 8, 1), sub.take(10).map { it.first })
        assertEquals(20, sub[0].third); assertEquals(0x20, sub[5].third)
        assertEquals(4, sub[6].third); assertEquals(4, sub[7].third); assertEquals(24, sub[8].third)
        assertEquals("IV0001-NPXX00000_00", String(t, sub[8].second, 19))
    }

    @Test fun handlerAnswersRequestTicket() {
        val h = P3lsHandlers()
        val reply = h.handle(P3lsProtocol.Packet(0, P3lsProtocol.Cmd.RequestTicket, 1, "SVC\u0000\u0000\u0000\u0000\u0000".toByteArray()))!!
        assertEquals(0, reply[0].toInt())
        val n = ByteBuffer.wrap(reply, 1, 4).order(ByteOrder.LITTLE_ENDIAN).int
        assertEquals(reply.size - 5, n)
    }
}
